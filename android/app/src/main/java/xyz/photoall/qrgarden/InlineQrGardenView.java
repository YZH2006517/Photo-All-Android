package xyz.photoall.qrgarden;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Chrome-free, transparent TextureView host for the 3D isometric QR diorama.
 * Embeds directly inside the thermal printer slot so the receipt prints first and then
 * morphs continuously in-place into a randomized 3D diorama with zero standalone page
 * and zero SurfaceView z-order/clipping glitches.
 */
public final class InlineQrGardenView extends FrameLayout implements TextureView.SurfaceTextureListener {
    private static final Random RNG = new Random();
    private static final int MAX_GL_DIM = 960;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "inline-garden-sym");
        t.setDaemon(true);
        return t;
    });

    private final Handler ui = new Handler(Looper.getMainLooper());

    private final View ambientGlow;
    private final TextureView texView;
    private final ImageView fallbackView;
    private final TextView hintView;
    private final GardenRenderer renderer;

    private HandlerThread glThread;
    private Handler glHandler;
    private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private volatile boolean glReady = false;
    private volatile boolean closed = false;
    private volatile boolean force2D = false;
    private volatile boolean runningLoop = false;
    private final AtomicBoolean framePending = new AtomicBoolean(false);

    private final int room;
    private final int tint;
    private final int season;
    private final boolean reduced;
    private GardenSymbol symbol;
    private boolean show2D = true;
    private boolean revealed = false;
    private int rev = 0;
    private float yaw = 0f;
    private float startX = 0f;
    private float startYaw = 0f;
    private boolean dragging = false;
    private long lastDrawNs = 0L;
    private long highFpsUntilNs = 0L;
    private SurfaceTexture pendingSurface = null;
    private int pendingW = 0, pendingH = 0;

    private final Choreographer.FrameCallback frameCb = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            if (!runningLoop || closed || force2D) return;
            boolean needHighFps = dragging || frameTimeNanos < highFpsUntilNs;
            if (needHighFps || frameTimeNanos - lastDrawNs >= 15_500_000L) {
                lastDrawNs = frameTimeNanos;
                requestGlFrame();
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private final Runnable drawRunnable = this::drawFrame;

    private void drawFrame() {
        framePending.set(false);
        if (!glReady || closed || eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return;
        renderer.onDrawFrame(null);
        EGL14.eglSwapBuffers(eglDisplay, eglSurface);
    }

    public InlineQrGardenView(Context context, String payload, boolean darkBackdrop) {
        super(context);
        setClipChildren(false);
        setClipToPadding(false);

        room = RNG.nextInt(13);
        tint = RNG.nextInt(7);
        season = RNG.nextInt(4);
        reduced = Settings.Global.getFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;

        final int glowColor = room == 12 ? GardenColors.LIGHT[tint] : GardenColors.AMBIENT[room];
        ambientGlow = new View(context) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            private int lw = 0, lh = 0;
            @Override protected void onDraw(Canvas c) {
                int w = getWidth(), h = getHeight();
                if (w <= 1 || h <= 1) return;
                if (w != lw || h != lh) {
                    lw = w; lh = h;
                    int alpha = darkBackdrop ? 0x36000000 : 0x52000000;
                    p.setShader(new RadialGradient(
                        w * 0.5f, h * 0.48f, Math.min(w, h) * 0.48f,
                        new int[]{alpha | (glowColor & 0xffffff), glowColor & 0xffffff},
                        null, Shader.TileMode.CLAMP
                    ));
                }
                c.drawRect(0, 0, w, h, p);
            }
        };
        addView(ambientGlow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        GardenSymbol placeholder = new GardenSymbol("PhotoAll", GardenSymbol.Strength.M);
        renderer = new GardenRenderer(context.getAssets(), new GardenRenderer.Pipe() {
            @Override public void error() {
                ui.post(() -> {
                    if (!closed) {
                        force2D = true;
                        stopLoop();
                        texView.setVisibility(GONE);
                        showFallbackQr();
                    }
                });
            }
            @Override public void freeze(int tag) {
                ui.post(() -> {
                    if (!closed && !force2D && rev == tag && show2D && revealed) stopLoop();
                });
            }
            @Override public void trace(int stage, float phase, long ns) {}
        }, placeholder);
        renderer.prepareHidden2D();

        texView = new TextureView(context);
        texView.setOpaque(false);
        texView.setSurfaceTextureListener(this);
        addView(texView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        fallbackView = new ImageView(context);
        fallbackView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        fallbackView.setVisibility(GONE);
        int pad = dp(28);
        fallbackView.setPadding(pad, pad, pad, dp(40));
        addView(fallbackView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        hintView = new TextView(context);
        hintView.setText("拖动旋转 · 轻点翻看二维码");
        hintView.setTextSize(11.5f);
        hintView.setTextColor(darkBackdrop ? 0x99ffffff : 0x991c1c1e);
        hintView.setGravity(Gravity.CENTER);
        hintView.setAlpha(0f);
        LayoutParams hlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hlp.bottomMargin = dp(4);
        addView(hintView, hlp);

        setOnTouchListener(this::handleTouch);

        // Encode QR asynchronously while the thermal printer is printing
        final String safePayload = (payload == null || payload.isEmpty()) ? "Photo All" : payload;
        WORKER.submit(() -> {
            GardenSymbol built = null;
            try {
                built = new GardenSymbol(safePayload, GardenSymbol.Strength.M);
            } catch (IllegalArgumentException tooLong) {
                try {
                    built = new GardenSymbol(safePayload, GardenSymbol.Strength.L);
                } catch (RuntimeException ignored) {}
            } catch (RuntimeException ignored) {}
            final GardenSymbol done = built;
            ui.post(() -> {
                if (closed) return;
                symbol = done;
                pushRendererState();
                if (force2D) showFallbackQr();
            });
        });
    }

    /** Called when the thermal printer finishes: fades 2D QR in on GPU, then unfolds smoothly into the 3D scene. */
    public void revealFromPrint() {
        if (closed || revealed) return;
        revealed = true;
        highFpsUntilNs = System.nanoTime() + 1_600_000_000L;
        if (force2D) {
            showFallbackQr();
            return;
        }
        if (glThread == null && pendingSurface != null) {
            startGlIfReady(pendingSurface, pendingW, pendingH);
        }
        postGl(() -> renderer.startReveal3D());
        startLoop();
        ui.postDelayed(() -> {
            if (closed) return;
            show2D = false;
            pushRendererState();
            startLoop();
            hintView.animate().alpha(1f).setDuration(380L).start();
        }, 140L);
    }

    /** Cleanly shuts down GL thread when the hosting sheet/dialog closes. */
    public void release() {
        if (closed) return;
        closed = true;
        pendingSurface = null;
        stopLoop();
        ui.removeCallbacksAndMessages(null);
        teardownGl();
    }

    private void toggleFlip() {
        if (!revealed || symbol == null || force2D) return;
        show2D = !show2D;
        highFpsUntilNs = System.nanoTime() + 1_400_000_000L;
        hintView.setText(show2D ? "轻点回到 3D 场景" : "拖动旋转 · 轻点翻看二维码");
        pushRendererState();
        startLoop();
    }

    private boolean handleTouch(View v, MotionEvent ev) {
        if (!revealed) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = ev.getX();
                startYaw = yaw;
                dragging = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = ev.getX() - startX;
                if (Math.abs(dx) > dp(8)) dragging = true;
                if (dragging && !show2D && !force2D) {
                    yaw = (startYaw + dx / Math.max(1f, getWidth()) * 3.6f) % 6.2831855f;
                    pushRendererState();
                    startLoop();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging) toggleFlip();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return true;
        }
    }

    private void showFallbackQr() {
        if (symbol == null) return;
        Bitmap bmp = Bitmap.createBitmap(symbol.colors(tint), symbol.side, symbol.side, Bitmap.Config.ARGB_8888);
        fallbackView.setImageBitmap(bmp);
        if (fallbackView.getDrawable() instanceof android.graphics.drawable.BitmapDrawable) {
            ((android.graphics.drawable.BitmapDrawable) fallbackView.getDrawable()).setFilterBitmap(false);
        }
        fallbackView.setVisibility(VISIBLE);
    }

    private void pushRendererState() {
        if (closed || force2D) return;
        final int tag = ++rev;
        final GardenSymbol sym = symbol != null ? symbol : new GardenSymbol("PhotoAll", GardenSymbol.Strength.M);
        final boolean target2D = show2D;
        final float y = yaw;
        postGl(() -> renderer.update(sym, room, season, tint, tint, target2D, y, reduced, tag, Float.NaN, Float.NaN, false));
        requestGlFrame();
    }

    private void startLoop() {
        if (closed || force2D || runningLoop) return;
        runningLoop = true;
        Choreographer.getInstance().postFrameCallback(frameCb);
    }

    private void stopLoop() {
        if (!runningLoop) return;
        runningLoop = false;
        Choreographer.getInstance().removeFrameCallback(frameCb);
    }

    private void postGl(Runnable r) {
        Handler h = glHandler;
        if (h != null && !closed) h.post(r);
    }

    private void requestGlFrame() {
        Handler h = glHandler;
        if (h != null && glReady && !closed && framePending.compareAndSet(false, true)) {
            h.post(drawRunnable);
        }
    }

    private static int[] scaledDims(int w, int h) {
        int maxSide = Math.max(w, h);
        if (maxSide <= MAX_GL_DIM || maxSide <= 0) return new int[]{Math.max(1, w), Math.max(1, h)};
        float s = (float) MAX_GL_DIM / maxSide;
        return new int[]{Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s))};
    }

    private void startGlIfReady(SurfaceTexture surface, int width, int height) {
        if (closed || glThread != null || surface == null) return;
        int[] dims = scaledDims(width, height);
        final int sw = dims[0], sh = dims[1];
        try { surface.setDefaultBufferSize(sw, sh); } catch (Throwable ignored) {}
        HandlerThread t = new HandlerThread("QRGarden-GL", Process.THREAD_PRIORITY_DISPLAY);
        t.start();
        glThread = t;
        glHandler = new Handler(t.getLooper());
        glHandler.post(() -> {
            initEgl(surface, sw, sh);
            if (glReady) {
                ui.post(() -> {
                    if (closed) return;
                    pushRendererState();
                    if (revealed) {
                        postGl(() -> renderer.startReveal3D());
                        startLoop();
                    }
                });
            }
        });
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        if (closed) return;
        pendingSurface = surface;
        pendingW = width;
        pendingH = height;
        if (revealed) {
            startGlIfReady(surface, width, height);
        } else {
            // Stagger GL pre-warm 200ms after sheet open so printer init & spring-open stay stutter-free
            ui.postDelayed(() -> {
                if (!closed && pendingSurface == surface) {
                    startGlIfReady(surface, pendingW, pendingH);
                }
            }, 200L);
        }
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
        pendingW = width;
        pendingH = height;
        int[] dims = scaledDims(width, height);
        final int sw = dims[0], sh = dims[1];
        try { surface.setDefaultBufferSize(sw, sh); } catch (Throwable ignored) {}
        postGl(() -> {
            if (!glReady) return;
            renderer.onSurfaceChanged(null, sw, sh);
            renderer.onDrawFrame(null);
            EGL14.eglSwapBuffers(eglDisplay, eglSurface);
        });
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        pendingSurface = null;
        stopLoop();
        teardownGl();
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}

    @Override protected void onDetachedFromWindow() {
        release();
        super.onDetachedFromWindow();
    }

    private void initEgl(SurfaceTexture st, int w, int h) {
        try {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] vers = new int[2];
            if (!EGL14.eglInitialize(eglDisplay, vers, 0, vers, 1)) throw new IllegalStateException("eglInitialize");
            EGLConfig cfg = chooseConfig(eglDisplay);
            eglContext = EGL14.eglCreateContext(
                eglDisplay, cfg, EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0
            );
            if (eglContext == EGL14.EGL_NO_CONTEXT) throw new IllegalStateException("eglCreateContext");
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfg, st, new int[]{EGL14.EGL_NONE}, 0);
            if (eglSurface == EGL14.EGL_NO_SURFACE) throw new IllegalStateException("eglCreateWindowSurface");
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) throw new IllegalStateException("eglMakeCurrent");
            EGL14.eglSwapInterval(eglDisplay, 0);
            renderer.onSurfaceCreated(null, null);
            renderer.onSurfaceChanged(null, Math.max(1, w), Math.max(1, h));
            glReady = true;
        } catch (Throwable e) {
            releaseEglOnThread();
            ui.post(() -> {
                force2D = true;
                texView.setVisibility(GONE);
                showFallbackQr();
            });
        }
    }

    private EGLConfig chooseConfig(EGLDisplay display) {
        int[][] attempts = new int[][]{
            {
                EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_SAMPLE_BUFFERS, 1, EGL14.EGL_SAMPLES, 2, EGL14.EGL_NONE
            },
            {
                EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_NONE
            }
        };
        EGLConfig[] got = new EGLConfig[1];
        int[] n = new int[1];
        for (int[] spec : attempts) {
            if (EGL14.eglChooseConfig(display, spec, 0, got, 0, 1, n, 0) && n[0] > 0 && got[0] != null) {
                return got[0];
            }
        }
        throw new IllegalStateException("No ES3 RGBA config");
    }

    private void teardownGl() {
        Handler h = glHandler;
        HandlerThread t = glThread;
        glHandler = null;
        glThread = null;
        if (h != null) {
            CountDownLatch latch = new CountDownLatch(1);
            h.post(() -> {
                releaseEglOnThread();
                latch.countDown();
            });
            try { latch.await(250, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        }
        if (t != null) t.quitSafely();
    }

    private void releaseEglOnThread() {
        glReady = false;
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface);
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext);
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY;
        eglContext = EGL14.EGL_NO_CONTEXT;
        eglSurface = EGL14.EGL_NO_SURFACE;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
