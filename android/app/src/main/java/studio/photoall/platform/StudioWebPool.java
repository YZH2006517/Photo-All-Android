package studio.photoall.platform;

import android.app.Activity;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Keeps one pre-initialized Chromium WebView warm in memory plus a compact RAM cache
 * for suite web bundles (index.html / glass.css / main.css / main.js), eliminating
 * cold Chromium renderer startup & APK zip decompression lag when opening Frame,
 * Grain, Prism, or LUT.
 */
public final class StudioWebPool {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "studio-prewarm");
        t.setDaemon(true);
        return t;
    });

    private static final LruCache<String, byte[]> ASSET_CACHE =
        new LruCache<String, byte[]>(5 * 1024 * 1024) {
            @Override protected int sizeOf(String key, byte[] value) { return value.length; }
        };

    private static final AtomicBoolean ASSETS_WARMED = new AtomicBoolean(false);
    private static WebView spare;

    private StudioWebPool() {}

    /** Pre-warms Chromium renderer + hot suite assets in background while idle on Home. */
    public static void warm(Context context) {
        final Context app = context.getApplicationContext();
        prewarmAssets(app);
        MAIN.post(() -> {
            if (spare != null) return;
            try {
                WebView v = createConfigured(app);
                v.loadUrl("about:blank");
                spare = v;
            } catch (Throwable ignored) {
                spare = null;
            }
        });
    }

    /** Acquires the hot WebView for [activity] in <2ms, falling back to a fresh one if needed. */
    static WebView acquire(Activity activity) {
        WebView v = spare;
        spare = null;
        if (v != null) {
            if (v.getParent() instanceof ViewGroup) {
                ((ViewGroup) v.getParent()).removeView(v);
            }
            if (v.getContext() instanceof MutableContextWrapper) {
                ((MutableContextWrapper) v.getContext()).setBaseContext(activity);
            }
            v.onResume();
            return v;
        }
        return createConfigured(activity);
    }

    /** Schedules warming the next spare WebView after a Studio screen closes. */
    static void scheduleRewarm(Context context) {
        final Context app = context.getApplicationContext();
        MAIN.postDelayed(() -> {
            if (spare != null) return;
            try {
                WebView v = createConfigured(app);
                v.loadUrl("about:blank");
                spare = v;
            } catch (Throwable ignored) {}
        }, 380L);
    }

    private static WebView createConfigured(Context base) {
        MutableContextWrapper wrap = new MutableContextWrapper(base);
        WebView v = new WebView(wrap);
        v.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings s = v.getSettings();
        s.setDomStorageEnabled(true);
        s.setJavaScriptEnabled(true);
        s.setAllowContentAccess(true);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setAllowFileAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setBlockNetworkLoads(true);
        return v;
    }

    private static void prewarmAssets(Context app) {
        if (!ASSETS_WARMED.compareAndSet(false, true)) return;
        IO.execute(() -> {
            String[] tools = { "grain", "frame", "prism", "lut" };
            String[] files = { "index.html", "glass.css", "main.css", "main.js" };
            for (String tool : tools) {
                for (String f : files) {
                    String path = "suite/" + tool + "/" + f;
                    if (ASSET_CACHE.get(path) == null) {
                        byte[] data = loadRaw(app, path);
                        if (data != null) ASSET_CACHE.put(path, data);
                    }
                }
            }
        });
    }

    static byte[] readHotAsset(Context context, String assetPath) {
        byte[] hit = ASSET_CACHE.get(assetPath);
        if (hit != null) return hit;
        byte[] data = loadRaw(context, assetPath);
        if (data != null && data.length <= 1024 * 1024) {
            ASSET_CACHE.put(assetPath, data);
        }
        return data;
    }

    private static byte[] loadRaw(Context context, String assetPath) {
        try (InputStream in = context.getAssets().open(assetPath)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(4096, in.available()));
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (IOException ignored) {
            return null;
        }
    }
}
