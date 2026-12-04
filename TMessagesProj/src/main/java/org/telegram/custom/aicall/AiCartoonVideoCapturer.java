package org.telegram.custom.aicall;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.HandlerThread;

import org.webrtc.CapturerObserver;
import org.webrtc.JavaI420Buffer;
import org.webrtc.SurfaceTextureHelper;
import org.webrtc.VideoCapturer;
import org.webrtc.VideoFrame;

import java.nio.ByteBuffer;

/**
 * Pure-Java WebRTC VideoCapturer that renders an expressive, stylized 2D
 * female cartoon avatar instead of the owner's physical camera during
 * AI-handled video calls, complete with natural blinking and real-time voice lip-sync.
 */
public final class AiCartoonVideoCapturer implements VideoCapturer {

    private static final int DEFAULT_WIDTH = 480;
    private static final int DEFAULT_HEIGHT = 640;
    private static final int TARGET_FPS = 15;

    private CapturerObserver capturerObserver;
    private HandlerThread renderThread;
    private Handler renderHandler;

    private volatile boolean running = false;
    private volatile int width = DEFAULT_WIDTH;
    private volatile int height = DEFAULT_HEIGHT;
    private volatile int frameIntervalMs = 1000 / TARGET_FPS;

    private Bitmap frameBitmap;
    private Canvas frameCanvas;
    private int[] argbPixels;
    private long startTimeMs = 0L;
    private float smoothedVoice = 0f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rectTmp = new RectF();
    private final Path pathTmp = new Path();

    private final Runnable drawRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running || renderHandler == null) {
                return;
            }
            try {
                renderAndDispatchFrame();
            } catch (Throwable ignored) {
            }
            if (running && renderHandler != null) {
                renderHandler.postDelayed(this, frameIntervalMs);
            }
        }
    };

    @Override
    public void initialize(SurfaceTextureHelper surfaceTextureHelper, Context applicationContext,
            CapturerObserver capturerObserver) {
        this.capturerObserver = capturerObserver;
    }

    @Override
    public synchronized void startCapture(int width, int height, int framerate) {
        this.width = (width > 0 && width <= 720) ? (width & ~1) : DEFAULT_WIDTH;
        this.height = (height > 0 && height <= 960) ? (height & ~1) : DEFAULT_HEIGHT;
        int fps = Math.max(8, Math.min(24, framerate > 0 ? framerate : TARGET_FPS));
        this.frameIntervalMs = Math.max(40, 1000 / fps);

        if (renderThread == null) {
            renderThread = new HandlerThread("AiCartoonAvatarThread");
            renderThread.start();
            renderHandler = new Handler(renderThread.getLooper());
        }
        startTimeMs = System.currentTimeMillis();
        running = true;
        if (capturerObserver != null) {
            capturerObserver.onCapturerStarted(true);
        }
        renderHandler.removeCallbacks(drawRunnable);
        renderHandler.post(drawRunnable);
    }

    @Override
    public synchronized void stopCapture() throws InterruptedException {
        running = false;
        if (renderHandler != null) {
            renderHandler.removeCallbacks(drawRunnable);
        }
        if (capturerObserver != null) {
            capturerObserver.onCapturerStopped();
        }
    }

    @Override
    public synchronized void changeCaptureFormat(int width, int height, int framerate) {
        this.width = (width > 0 && width <= 720) ? (width & ~1) : DEFAULT_WIDTH;
        this.height = (height > 0 && height <= 960) ? (height & ~1) : DEFAULT_HEIGHT;
        int fps = Math.max(8, Math.min(24, framerate > 0 ? framerate : TARGET_FPS));
        this.frameIntervalMs = Math.max(40, 1000 / fps);
    }

    @Override
    public synchronized void dispose() {
        running = false;
        if (renderHandler != null) {
            renderHandler.removeCallbacksAndMessages(null);
            renderHandler = null;
        }
        if (renderThread != null) {
            renderThread.quitSafely();
            renderThread = null;
        }
        if (frameBitmap != null && !frameBitmap.isRecycled()) {
            frameBitmap.recycle();
            frameBitmap = null;
        }
        frameCanvas = null;
        argbPixels = null;
    }

    @Override
    public boolean isScreencast() {
        return false;
    }

    private void ensureBuffers(int w, int h) {
        if (frameBitmap == null || frameBitmap.getWidth() != w || frameBitmap.getHeight() != h) {
            if (frameBitmap != null && !frameBitmap.isRecycled()) {
                frameBitmap.recycle();
            }
            frameBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            frameCanvas = new Canvas(frameBitmap);
            argbPixels = new int[w * h];
        }
    }

    private void renderAndDispatchFrame() {
        if (capturerObserver == null) {
            return;
        }
        int w = this.width;
        int h = this.height;
        ensureBuffers(w, h);

        float targetLevel = AiAudioBridge.getInstance().getCurrentAiVoiceLevel();
        smoothedVoice = smoothedVoice * 0.55f + targetLevel * 0.45f;
        float tSec = (System.currentTimeMillis() - startTimeMs) / 1000f;

        drawFemaleCartoonAvatar(frameCanvas, w, h, tSec, smoothedVoice);

        frameBitmap.getPixels(argbPixels, 0, w, 0, 0, w, h);
        JavaI420Buffer i420 = JavaI420Buffer.allocate(w, h);
        argbToI420(argbPixels, w, h, i420);

        VideoFrame frame = new VideoFrame(i420, 0, System.nanoTime());
        capturerObserver.onFrameCaptured(frame);
        frame.release();
    }

    private void drawFemaleCartoonAvatar(Canvas c, int w, int h, float tSec, float voiceLevel) {
        float minDim = Math.min(w, h);
        float cx = w * 0.5f;
        float cy = h * 0.48f;
        float swayY = (float) Math.sin(tSec * 1.8f) * minDim * 0.008f;

        // 1. Studio dark-blue gradient background + soft bokeh
        paint.reset();
        paint.setAntiAlias(true);
        paint.setShader(new LinearGradient(
                0f, 0f, 0f, h,
                new int[]{0xFF101929, 0xFF1B2B45, 0xFF111C2E},
                null,
                Shader.TileMode.CLAMP));
        c.drawRect(0f, 0f, w, h, paint);
        paint.setShader(null);

        paint.setColor(0x1E38BDF8);
        c.drawCircle(cx, cy - minDim * 0.04f, minDim * 0.44f, paint);
        paint.setColor(0x18A855F7);
        c.drawCircle(w * 0.18f, h * 0.22f, minDim * 0.18f, paint);
        c.drawCircle(w * 0.84f, h * 0.72f, minDim * 0.22f, paint);

        // Voice aura ring behind head
        if (voiceLevel > 0.05f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(minDim * 0.012f);
            paint.setColor(Color.argb((int) (Math.min(1f, voiceLevel * 1.2f) * 160), 56, 189, 248));
            c.drawCircle(cx, cy + swayY, minDim * (0.29f + voiceLevel * 0.04f), paint);
            paint.setStyle(Paint.Style.FILL);
        }

        // 2. Back flowing female hair silhouette
        paint.setColor(0xFF281E3B);
        rectTmp.set(cx - minDim * 0.27f, cy - minDim * 0.28f + swayY,
                cx + minDim * 0.27f, cy + minDim * 0.34f + swayY);
        c.drawRoundRect(rectTmp, minDim * 0.24f, minDim * 0.24f, paint);

        // Hair highlight strands
        paint.setColor(0xFF3E2D5C);
        rectTmp.set(cx - minDim * 0.23f, cy - minDim * 0.25f + swayY,
                cx + minDim * 0.23f, cy + minDim * 0.05f + swayY);
        c.drawOval(rectTmp, paint);

        // 3. Shoulders & Top (stylish teal-blue top)
        paint.setColor(0xFF2563EB);
        pathTmp.reset();
        pathTmp.moveTo(cx - minDim * 0.34f, h);
        pathTmp.quadTo(cx - minDim * 0.28f, cy + minDim * 0.27f + swayY, cx - minDim * 0.08f, cy + minDim * 0.24f + swayY);
        pathTmp.lineTo(cx + minDim * 0.08f, cy + minDim * 0.24f + swayY);
        pathTmp.quadTo(cx + minDim * 0.28f, cy + minDim * 0.27f + swayY, cx + minDim * 0.34f, h);
        pathTmp.close();
        c.drawPath(pathTmp, paint);

        // Collar highlight
        paint.setColor(0xFFE0F2FE);
        pathTmp.reset();
        pathTmp.moveTo(cx - minDim * 0.09f, cy + minDim * 0.245f + swayY);
        pathTmp.quadTo(cx, cy + minDim * 0.33f + swayY, cx + minDim * 0.09f, cy + minDim * 0.245f + swayY);
        pathTmp.close();
        c.drawPath(pathTmp, paint);

        // 4. Neck & Chin shadow
        paint.setColor(0xFFF3C6A5);
        rectTmp.set(cx - minDim * 0.058f, cy + minDim * 0.14f + swayY,
                cx + minDim * 0.058f, cy + minDim * 0.28f + swayY);
        c.drawRoundRect(rectTmp, minDim * 0.03f, minDim * 0.03f, paint);

        paint.setColor(0x30C27C54);
        c.drawOval(cx - minDim * 0.055f, cy + minDim * 0.17f + swayY,
                cx + minDim * 0.055f, cy + minDim * 0.22f + swayY, paint);

        // 5. Face shape (soft warm skin tone)
        paint.setColor(0xFFFFDFC4);
        rectTmp.set(cx - minDim * 0.175f, cy - minDim * 0.20f + swayY,
                cx + minDim * 0.175f, cy + minDim * 0.19f + swayY);
        c.drawOval(rectTmp, paint);

        // Ears
        paint.setColor(0xFFF6CCA9);
        c.drawOval(cx - minDim * 0.195f, cy - minDim * 0.02f + swayY,
                cx - minDim * 0.155f, cy + minDim * 0.055f + swayY, paint);
        c.drawOval(cx + minDim * 0.155f, cy - minDim * 0.02f + swayY,
                cx + minDim * 0.195f, cy + minDim * 0.055f + swayY, paint);

        // Soft cheek blush
        paint.setColor(0x55FF7A99);
        c.drawOval(cx - minDim * 0.135f, cy + minDim * 0.025f + swayY,
                cx - minDim * 0.065f, cy + minDim * 0.065f + swayY, paint);
        c.drawOval(cx + minDim * 0.065f, cy + minDim * 0.025f + swayY,
                cx + minDim * 0.135f, cy + minDim * 0.065f + swayY, paint);

        // 6. Natural blinking Eyes
        float blinkPhase = tSec % 3.6f;
        boolean blinking = blinkPhase > 3.44f;
        float eyeY = cy - minDim * 0.025f + swayY;
        float leftEyeX = cx - minDim * 0.068f;
        float rightEyeX = cx + minDim * 0.068f;
        float eyeRadius = minDim * 0.032f;

        if (blinking) {
            paint.setColor(0xFF281E3B);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(minDim * 0.008f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            c.drawLine(leftEyeX - eyeRadius, eyeY, leftEyeX + eyeRadius, eyeY, paint);
            c.drawLine(rightEyeX - eyeRadius, eyeY, rightEyeX + eyeRadius, eyeY, paint);
            paint.setStyle(Paint.Style.FILL);
        } else {
            drawExpressiveEye(c, leftEyeX, eyeY, eyeRadius);
            drawExpressiveEye(c, rightEyeX, eyeY, eyeRadius);
        }

        // Eyebrows
        paint.setColor(0xFF33244A);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(minDim * 0.008f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        float browLift = voiceLevel * minDim * 0.01f;
        c.drawArc(leftEyeX - eyeRadius * 1.1f, eyeY - eyeRadius * 1.9f - browLift,
                leftEyeX + eyeRadius * 1.1f, eyeY - eyeRadius * 0.9f - browLift, 200f, 140f, false, paint);
        c.drawArc(rightEyeX - eyeRadius * 1.1f, eyeY - eyeRadius * 1.9f - browLift,
                rightEyeX + eyeRadius * 1.1f, eyeY - eyeRadius * 0.9f - browLift, 200f, 140f, false, paint);
        paint.setStyle(Paint.Style.FILL);

        // Cute subtle nose
        paint.setColor(0x55D18E68);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(minDim * 0.005f);
        c.drawLine(cx - minDim * 0.006f, cy + minDim * 0.025f + swayY,
                cx + minDim * 0.008f, cy + minDim * 0.048f + swayY, paint);
        paint.setStyle(Paint.Style.FILL);

        // 7. Voice-reactive Animated Mouth
        float mouthY = cy + minDim * 0.105f + swayY;
        float mouthW = minDim * 0.048f;
        float openH = voiceLevel * minDim * 0.036f;
        if (openH < minDim * 0.006f) {
            paint.setColor(0xFFD95374);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(minDim * 0.008f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            c.drawArc(cx - mouthW, mouthY - minDim * 0.022f,
                    cx + mouthW, mouthY + minDim * 0.018f, 20f, 140f, false, paint);
            paint.setStyle(Paint.Style.FILL);
        } else {
            paint.setColor(0xFF9F1D45);
            rectTmp.set(cx - mouthW, mouthY - openH * 0.45f, cx + mouthW, mouthY + openH);
            c.drawOval(rectTmp, paint);

            // Soft tongue highlight when speaking
            paint.setColor(0xFFFF7597);
            c.drawOval(cx - mouthW * 0.55f, mouthY + openH * 0.15f,
                    cx + mouthW * 0.55f, mouthY + openH * 0.92f, paint);

            // Lip outline
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(minDim * 0.005f);
            paint.setColor(0xFFE05276);
            c.drawOval(rectTmp, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        // 8. Front Female Bangs & Side Locks framing the face
        paint.setColor(0xFF281E3B);
        pathTmp.reset();
        pathTmp.moveTo(cx - minDim * 0.21f, cy - minDim * 0.04f + swayY);
        pathTmp.quadTo(cx - minDim * 0.20f, cy - minDim * 0.27f + swayY, cx, cy - minDim * 0.26f + swayY);
        pathTmp.quadTo(cx + minDim * 0.20f, cy - minDim * 0.27f + swayY, cx + minDim * 0.21f, cy - minDim * 0.04f + swayY);
        pathTmp.quadTo(cx + minDim * 0.12f, cy - minDim * 0.13f + swayY, cx + minDim * 0.03f, cy - minDim * 0.09f + swayY);
        pathTmp.quadTo(cx - minDim * 0.07f, cy - minDim * 0.14f + swayY, cx - minDim * 0.21f, cy - minDim * 0.04f + swayY);
        pathTmp.close();
        c.drawPath(pathTmp, paint);

        // Soft top-right corner "AI Avatar" watermark chip
        paint.setColor(0x55000000);
        rectTmp.set(w - minDim * 0.30f, minDim * 0.045f, w - minDim * 0.045f, minDim * 0.11f);
        c.drawRoundRect(rectTmp, minDim * 0.03f, minDim * 0.03f, paint);
        paint.setColor(0xFFE2E8F0);
        paint.setTextSize(minDim * 0.034f);
        paint.setTextAlign(Paint.Align.CENTER);
        c.drawText("AI Avatar", rectTmp.centerX(), rectTmp.centerY() + minDim * 0.012f, paint);
    }

    private void drawExpressiveEye(Canvas c, float x, float y, float radius) {
        // Sclera
        paint.setColor(Color.WHITE);
        c.drawCircle(x, y, radius, paint);
        // Iris (indigo/violet)
        paint.setColor(0xFF4F46E5);
        c.drawCircle(x, y, radius * 0.72f, paint);
        // Pupil
        paint.setColor(0xFF1E1B4B);
        c.drawCircle(x, y, radius * 0.40f, paint);
        // Crisp sparkle catchlights
        paint.setColor(Color.WHITE);
        c.drawCircle(x - radius * 0.28f, y - radius * 0.28f, radius * 0.24f, paint);
        c.drawCircle(x + radius * 0.22f, y + radius * 0.24f, radius * 0.12f, paint);
    }

    private static void argbToI420(int[] argb, int width, int height, JavaI420Buffer buffer) {
        ByteBuffer yBuf = buffer.getDataY();
        ByteBuffer uBuf = buffer.getDataU();
        ByteBuffer vBuf = buffer.getDataV();
        int strideY = buffer.getStrideY();
        int strideU = buffer.getStrideU();
        int strideV = buffer.getStrideV();

        for (int j = 0; j < height; j++) {
            int rowOff = j * width;
            int yRowOff = j * strideY;
            int uvRow = (j >> 1);
            int uRowOff = uvRow * strideU;
            int vRowOff = uvRow * strideV;
            for (int i = 0; i < width; i++) {
                int p = argb[rowOff + i];
                int r = (p >> 16) & 0xFF;
                int g = (p >> 8) & 0xFF;
                int b = p & 0xFF;

                int y = ((66 * r + 129 * g + 25 * b + 128) >> 8) + 16;
                yBuf.put(yRowOff + i, (byte) clampByte(y));

                if ((j & 1) == 0 && (i & 1) == 0) {
                    int u = ((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128;
                    int v = ((112 * r - 94 * g - 18 * b + 128) >> 8) + 128;
                    int uvCol = i >> 1;
                    uBuf.put(uRowOff + uvCol, (byte) clampByte(u));
                    vBuf.put(vRowOff + uvCol, (byte) clampByte(v));
                }
            }
        }
    }

    private static int clampByte(int val) {
        if (val < 0) return 0;
        if (val > 255) return 255;
        return val;
    }
}
