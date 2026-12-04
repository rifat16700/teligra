package org.telegram.custom.familysafety.webfilter;

/**
 * Lightweight IPv4 + UDP + DNS packet codec for local DNS filtering without external dependencies.
 */
public final class DnsPacketCodec {
    private static final int DNS_HEADER_LEN = 12;
    private static final int MAX_LABELS = 128;

    private DnsPacketCodec() {}

    public static String extractQueryDomain(byte[] dns, int offset, int length) {
        if (dns == null || offset < 0 || length < DNS_HEADER_LEN || offset + length > dns.length) {
            return "";
        }
        int pos = offset + DNS_HEADER_LEN;
        int end = offset + length;
        StringBuilder sb = new StringBuilder();
        int labels = 0;

        while (pos < end && labels < MAX_LABELS) {
            int labelLen = dns[pos++] & 0xFF;
            if (labelLen == 0) {
                break;
            }
            if ((labelLen & 0xC0) != 0) {
                // Compression pointers in Question are unusual; stop safely.
                break;
            }
            if (pos + labelLen > end) {
                return "";
            }
            if (sb.length() > 0) {
                sb.append('.');
            }
            for (int i = 0; i < labelLen; i++) {
                char c = (char) (dns[pos + i] & 0xFF);
                if (c >= 'A' && c <= 'Z') {
                    c = (char) (c + ('a' - 'A'));
                }
                sb.append(c);
            }
            pos += labelLen;
            labels++;
        }
        return sb.toString();
    }

    public static byte[] buildNxDomainResponse(byte[] query, int offset, int length) {
        if (query == null || offset < 0 || length < DNS_HEADER_LEN || offset + length > query.length) {
            return new byte[0];
        }
        int questionEnd = findQuestionEnd(query, offset, offset + length);
        int respLen = questionEnd > offset + DNS_HEADER_LEN ? (questionEnd - offset) : length;
        byte[] resp = new byte[respLen];
        System.arraycopy(query, offset, resp, 0, respLen);

        // QR=1, preserve RD bit (0x01)
        resp[2] = (byte) ((query[offset + 2] & 0x01) | 0x81);
        // RA=1 (0x80), RCODE=3 (NXDOMAIN)
        resp[3] = (byte) 0x83;
        // QDCOUNT preserved if question was trimmed cleanly; zero AN/NS/AR counts
        resp[6] = 0;
        resp[7] = 0;
        resp[8] = 0;
        resp[9] = 0;
        resp[10] = 0;
        resp[11] = 0;
        return resp;
    }

    public static byte[] buildIpv4UdpPacket(
            byte[] srcIp,
            int srcPort,
            byte[] dstIp,
            int dstPort,
            byte[] payload,
            int payloadLen) {
        if (srcIp == null || srcIp.length != 4 || dstIp == null || dstIp.length != 4
                || payload == null || payloadLen < 0 || payloadLen > payload.length) {
            return new byte[0];
        }
        int ipHeaderLen = 20;
        int udpLen = 8 + payloadLen;
        int totalLen = ipHeaderLen + udpLen;
        byte[] pkt = new byte[totalLen];

        // IPv4 header
        pkt[0] = 0x45;
        pkt[1] = 0x00;
        pkt[2] = (byte) ((totalLen >> 8) & 0xFF);
        pkt[3] = (byte) (totalLen & 0xFF);
        pkt[4] = 0x00;
        pkt[5] = 0x01;
        pkt[6] = 0x40; // Don't Fragment
        pkt[7] = 0x00;
        pkt[8] = 64;   // TTL
        pkt[9] = 17;   // UDP
        pkt[10] = 0;
        pkt[11] = 0;
        System.arraycopy(srcIp, 0, pkt, 12, 4);
        System.arraycopy(dstIp, 0, pkt, 16, 4);

        int checksum = computeIpHeaderChecksum(pkt, ipHeaderLen);
        pkt[10] = (byte) ((checksum >> 8) & 0xFF);
        pkt[11] = (byte) (checksum & 0xFF);

        // UDP header
        pkt[20] = (byte) ((srcPort >> 8) & 0xFF);
        pkt[21] = (byte) (srcPort & 0xFF);
        pkt[22] = (byte) ((dstPort >> 8) & 0xFF);
        pkt[23] = (byte) (dstPort & 0xFF);
        pkt[24] = (byte) ((udpLen >> 8) & 0xFF);
        pkt[25] = (byte) (udpLen & 0xFF);
        pkt[26] = 0; // UDP checksum 0 is valid for IPv4
        pkt[27] = 0;

        System.arraycopy(payload, 0, pkt, 28, payloadLen);
        return pkt;
    }

    private static int findQuestionEnd(byte[] dns, int offset, int end) {
        int pos = offset + DNS_HEADER_LEN;
        int labels = 0;
        while (pos < end && labels < MAX_LABELS) {
            int labelLen = dns[pos++] & 0xFF;
            if (labelLen == 0) {
                break;
            }
            if ((labelLen & 0xC0) != 0) {
                pos++;
                break;
            }
            pos += labelLen;
            labels++;
        }
        int qEnd = pos + 4; // QTYPE (2) + QCLASS (2)
        return qEnd <= end ? qEnd : end;
    }

    private static int computeIpHeaderChecksum(byte[] buf, int len) {
        int sum = 0;
        for (int i = 0; i < len; i += 2) {
            int word = ((buf[i] & 0xFF) << 8) | (buf[i + 1] & 0xFF);
            sum += word;
            while ((sum >>> 16) != 0) {
                sum = (sum & 0xFFFF) + (sum >>> 16);
            }
        }
        return (~sum) & 0xFFFF;
    }
}
