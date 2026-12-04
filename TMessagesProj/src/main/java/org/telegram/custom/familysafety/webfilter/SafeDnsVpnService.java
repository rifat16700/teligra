package org.telegram.custom.familysafety.webfilter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;

import androidx.core.app.NotificationCompat;

import org.telegram.custom.familysafety.blocker.AppMonitorService;
import org.telegram.custom.familysafety.policy.ChildPolicyStore;
import org.telegram.messenger.R;
import org.telegram.ui.LaunchActivity;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local on-device DNS-only VPN service for free website blocking via Cloudflare Family DNS (1.1.1.3)
 * and custom parent blocklists. Routes only DNS packets to virtual DNS IP 10.120.0.2.
 */
public class SafeDnsVpnService extends VpnService {
    public static final String ACTION_START = "org.telegram.custom.familysafety.webfilter.START";
    public static final String ACTION_STOP = "org.telegram.custom.familysafety.webfilter.STOP";
    public static final int NOTIF_WEB_FILTER_ID = 9616;

    private static final String VIRTUAL_CLIENT_IP = "10.120.0.1";
    private static final String VIRTUAL_DNS_IP = "10.120.0.2";
    private static final String UPSTREAM_DNS_PRIMARY = "1.1.1.3";
    private static final String UPSTREAM_DNS_FALLBACK = "1.0.0.3";
    private static final int DNS_PORT = 53;
    private static final int UPSTREAM_TIMEOUT_MS = 2500;

    private static volatile boolean running = false;

    private ParcelFileDescriptor tunFd;
    private Thread readerThread;
    private ExecutorService dnsExecutor;
    private final Object writeLock = new Object();
    private FileOutputStream tunOut;

    public static boolean isRunning() {
        return running;
    }

    public static void startFilter(Context ctx) {
        if (ctx == null) {
            return;
        }
        Intent intent = new Intent(ctx, SafeDnsVpnService.class);
        intent.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent);
        } else {
            ctx.startService(intent);
        }
    }

    public static void stopFilter(Context ctx) {
        if (ctx == null) {
            return;
        }
        running = false;
        Intent intent = new Intent(ctx, SafeDnsVpnService.class);
        intent.setAction(ACTION_STOP);
        ctx.startService(intent);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            shutdownVpn();
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundNotification();
        if (!running) {
            startVpnTunnel();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        shutdownVpn();
        super.onDestroy();
    }

    @Override
    public void onRevoke() {
        shutdownVpn();
        stopSelf();
        super.onRevoke();
    }

    private void startVpnTunnel() {
        try {
            Builder builder = new Builder()
                    .setSession("Family Safety Web Filter")
                    .setMtu(1500)
                    .addAddress(VIRTUAL_CLIENT_IP, 32)
                    .addDnsServer(VIRTUAL_DNS_IP)
                    .addRoute(VIRTUAL_DNS_IP, 32);
            try {
                builder.addDisallowedApplication(getPackageName());
            } catch (Throwable ignored) {
            }

            tunFd = builder.establish();
            if (tunFd == null) {
                running = false;
                stopSelf();
                return;
            }

            tunOut = new FileOutputStream(tunFd.getFileDescriptor());
            dnsExecutor = Executors.newFixedThreadPool(4);
            running = true;

            readerThread = new Thread(this::runPacketLoop, "SafeDnsVpnLoop");
            readerThread.start();
        } catch (Throwable ignored) {
            shutdownVpn();
        }
    }

    private void runPacketLoop() {
        FileInputStream in = new FileInputStream(tunFd.getFileDescriptor());
        byte[] buffer = new byte[4096];
        while (running) {
            try {
                int len = in.read(buffer);
                if (len < 0) {
                    break;
                }
                if (len < 28) {
                    continue;
                }
                int version = (buffer[0] >> 4) & 0x0F;
                if (version != 4) {
                    continue;
                }
                int ihl = (buffer[0] & 0x0F) * 4;
                if (ihl < 20 || len < ihl + 8) {
                    continue;
                }
                int proto = buffer[9] & 0xFF;
                if (proto != 17) {
                    continue;
                }
                int srcPort = ((buffer[ihl] & 0xFF) << 8) | (buffer[ihl + 1] & 0xFF);
                int dstPort = ((buffer[ihl + 2] & 0xFF) << 8) | (buffer[ihl + 3] & 0xFF);
                if (dstPort != DNS_PORT) {
                    continue;
                }

                byte[] srcIp = Arrays.copyOfRange(buffer, 12, 16);
                byte[] dstIp = Arrays.copyOfRange(buffer, 16, 20);
                int dnsOffset = ihl + 8;
                int dnsLen = len - dnsOffset;
                if (dnsLen < 12) {
                    continue;
                }
                byte[] dnsPayload = Arrays.copyOfRange(buffer, dnsOffset, dnsOffset + dnsLen);

                ExecutorService exec = dnsExecutor;
                if (exec != null && !exec.isShutdown()) {
                    exec.execute(() -> handleDnsPacket(srcIp, srcPort, dstIp, dstPort, dnsPayload));
                }
            } catch (Throwable ignored) {
                if (!running) {
                    break;
                }
            }
        }
    }

    private void handleDnsPacket(byte[] srcIp, int srcPort, byte[] dstIp, int dstPort, byte[] dnsQuery) {
        String domain = DnsPacketCodec.extractQueryDomain(dnsQuery, 0, dnsQuery.length);
        if (!TextUtils.isEmpty(domain)
                && WebFilterEngine.isDomainBlocked(domain, ChildPolicyStore.getInstance().getPolicy())) {
            WebFilterEngine.recordBlockedAttempt(domain);
            byte[] nxResp = DnsPacketCodec.buildNxDomainResponse(dnsQuery, 0, dnsQuery.length);
            if (nxResp.length > 0) {
                writeTunPacket(DnsPacketCodec.buildIpv4UdpPacket(dstIp, dstPort, srcIp, srcPort, nxResp, nxResp.length));
            }
            return;
        }

        byte[] upstreamResp = forwardDnsQuery(dnsQuery, UPSTREAM_DNS_PRIMARY);
        if (upstreamResp == null) {
            upstreamResp = forwardDnsQuery(dnsQuery, UPSTREAM_DNS_FALLBACK);
        }
        if (upstreamResp != null && upstreamResp.length > 0) {
            writeTunPacket(DnsPacketCodec.buildIpv4UdpPacket(
                    dstIp, dstPort, srcIp, srcPort, upstreamResp, upstreamResp.length));
        }
    }

    private byte[] forwardDnsQuery(byte[] query, String upstreamIp) {
        try (DatagramSocket socket = new DatagramSocket()) {
            if (!protect(socket)) {
                return null;
            }
            socket.setSoTimeout(UPSTREAM_TIMEOUT_MS);
            InetAddress addr = InetAddress.getByName(upstreamIp);
            DatagramPacket req = new DatagramPacket(query, query.length, addr, DNS_PORT);
            socket.send(req);

            byte[] respBuf = new byte[2048];
            DatagramPacket resp = new DatagramPacket(respBuf, respBuf.length);
            socket.receive(resp);
            return Arrays.copyOf(respBuf, resp.getLength());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void writeTunPacket(byte[] pkt) {
        if (pkt == null || pkt.length == 0 || !running) {
            return;
        }
        synchronized (writeLock) {
            try {
                if (tunOut != null) {
                    tunOut.write(pkt);
                    tunOut.flush();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void shutdownVpn() {
        running = false;
        if (dnsExecutor != null) {
            dnsExecutor.shutdownNow();
            dnsExecutor = null;
        }
        if (readerThread != null) {
            readerThread.interrupt();
            readerThread = null;
        }
        synchronized (writeLock) {
            if (tunOut != null) {
                try {
                    tunOut.close();
                } catch (Throwable ignored) {
                }
                tunOut = null;
            }
        }
        if (tunFd != null) {
            try {
                tunFd.close();
            } catch (Throwable ignored) {
            }
            tunFd = null;
        }
    }

    private void startForegroundNotification() {
        ensureGuardChannel();
        Intent openIntent = new Intent(this, LaunchActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, NOTIF_WEB_FILTER_ID, openIntent, flags);

        Notification notif = new NotificationCompat.Builder(this, AppMonitorService.CHANNEL_GUARD)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle("App IS Running")
                .setContentText("nenogram is active connection with you")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_WEB_FILTER_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_WEB_FILTER_ID, notif);
        }
    }

    private void ensureGuardChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(AppMonitorService.CHANNEL_GUARD) == null) {
            NotificationChannel ch = new NotificationChannel(
                    AppMonitorService.CHANNEL_GUARD,
                    "App IS Running",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("nenogram is active connection with you");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }
}
