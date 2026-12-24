package studio.photoall.platform;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.PathInterpolator;
import android.webkit.WebView;
import android.widget.FrameLayout;

/**
 * Keep the editor inside the cutout, but carry its top edge into that space.
 * A single tiny scanline from our OWN surface follows themed and translucent
 * headers (including gradients) without moving or resizing the editor, exposing
 * files to JS, or capturing another window. Never save or send a sampled row.
 */
final class EditorInsetFrame extends FrameLayout {
    private final Activity owner;
    private final WebView editor;
    private final boolean edgeToEdge;
    private final boolean waitPreviewReveal;
    private final float density;
    private int insetL, insetT, insetR, insetB;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint seamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect band = new Rect();
    private final int[] location = new int[2];
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable settle = this::sample;
    private final Runnable initial = this::sample;
    private final Runnable assets = this::sample;
    private final Runnable revealFailsafe = this::revealEditor;
    private final int initialColor;
    private Bitmap current, spare;
    private boolean busy, ready, lightBar, revealed;
    private int generation;
    private static final int BINS = 112;
    private static final PathInterpolator REVEAL_EASE = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);

    EditorInsetFrame(Activity activity, WebView web, String tool) {
        super(activity);
        owner = activity;
        editor = web;
        density = Math.max(1f, activity.getResources().getDisplayMetrics().density);
        edgeToEdge = "frame".equals(tool) || "prism".equals(tool) || "lut".equals(tool) || "grain".equals(tool);
        waitPreviewReveal = false;
        gridPaint.setColor(0x0c121926);
        gridPaint.setStrokeWidth(Math.max(1f, density * 0.75f));
        seamPaint.setColor(0x160f172a);
        seamPaint.setStrokeWidth(Math.max(1f, density));
        // Before the first committed WebView surface, match the individual
        // start surfaces. These are never substituted for the rendered row.
        switch (tool) {
            case "grain": initialColor = 0xfff5f5f8; break;
            case "prism": initialColor = 0xfff5f5f8; break;
            case "frame": initialColor = 0xfff5f5f8; break;
            case "lut": initialColor = 0xfff5f5f8; break;
            default: initialColor = 0xff0e0f12;
        }
        lightBar = Color.luminance(initialColor) > .18f;
        Window window = owner.getWindow();
        if (edgeToEdge && Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            try {
                Insets safe = owner.getWindowManager().getCurrentWindowMetrics().getWindowInsets()
                    .getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                insetL = safe.left; insetT = safe.top; insetR = safe.right; insetB = safe.bottom;
            } catch (Throwable ignored) {}
        }
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setStatusBarContrastEnforced(false);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setNavigationBarContrastEnforced(false);
        setBackgroundColor(lightBar ? 0xfff5f5f8 : 0xff0e0f12); // Match FilmTheme starting surface identically.
        setWillNotDraw(false);
        editor.setBackgroundColor(Color.TRANSPARENT);
        // Keep the WebView transparent ONLY until Chromium commits its first real frame (~60-110ms),
        // then immediately flip visible and trigger each module's own multi-zone GPU entrance choreography.
        if (edgeToEdge) {
            editor.setAlpha(0f);
            postDelayed(revealFailsafe, 240L);
        } else {
            revealed = true;
        }
        addView(editor, new LayoutParams(-1,-1));
        setOnApplyWindowInsetsListener((v, bars) -> {
            final int l,t,r,b;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets safe = bars.getInsets(WindowInsets.Type.systemBars() |
                    WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                l=safe.left; t=safe.top; r=safe.right; b=safe.bottom;
            } else {
                Insets safe=bars.getSystemWindowInsets();
                l=safe.left; r=safe.right; b=safe.bottom;
                t=Math.max(safe.top, bars.getDisplayCutout()==null ? 0 : bars.getDisplayCutout().getSafeInsetTop());
            }
            if (edgeToEdge) {
                if (l!=insetL || t!=insetT || r!=insetR || b!=insetB) {
                    insetL=l; insetT=t; insetR=r; insetB=b;
                    pushSafeInsets();
                }
            } else if (l!=getPaddingLeft() || t!=getPaddingTop() || r!=getPaddingRight() || b!=getPaddingBottom()) {
                setPadding(l,t,r,b);
                generation++;
                refresh();
            }
            return bars;
        });
        if (!edgeToEdge) {
            editor.addOnLayoutChangeListener((v,l,t,r,b,pl,pt,pr,pb) -> {
                if(l!=pl || t!=pt || r!=pr || b!=pb) refresh();
            });
        }
    }

    String initialSafeCss() {
        if (!edgeToEdge) return "";
        float d = Math.max(1f, getResources().getDisplayMetrics().density);
        return String.format(java.util.Locale.ROOT,
            ":root{--safe-top:%.1fpx;--safe-right:%.1fpx;--safe-bottom:%.1fpx;--safe-left:%.1fpx;}",
            insetT / d, insetR / d, insetB / d, insetL / d);
    }

    private void pushSafeInsets() {
        if (!edgeToEdge || !ready || owner.isFinishing() || owner.isDestroyed()) return;
        float d = Math.max(1f, getResources().getDisplayMetrics().density);
        String js = String.format(java.util.Locale.ROOT,
            "var s=document.documentElement.style;s.setProperty('--safe-top','%.1fpx');s.setProperty('--safe-right','%.1fpx');s.setProperty('--safe-bottom','%.1fpx');s.setProperty('--safe-left','%.1fpx');",
            insetT / d, insetR / d, insetB / d, insetL / d);
        try { editor.evaluateJavascript(js, null); } catch (Throwable ignored) {}
    }

    private void revealEditor() {
        if (revealed || owner.isFinishing() || owner.isDestroyed()) return;
        revealed = true;
        removeCallbacks(revealFailsafe);
        editor.animate().cancel();
        editor.setTranslationY(0f);
        editor.setScaleX(1f);
        editor.setScaleY(1f);
        editor.setAlpha(1f);
        try {
            editor.evaluateJavascript("document.documentElement.classList.add('pa-enter');", null);
        } catch (Throwable ignored) {}
        invalidate();
    }

    private void applyIcons() {
        Window w=owner.getWindow();
        setBackgroundColor(lightBar ? 0xfff5f5f8 : 0xff171a1d);
        if (Build.VERSION.SDK_INT>=30) {
            WindowInsetsController control=w.getInsetsController();
            int flag=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (control!=null) control.setSystemBarsAppearance(lightBar ? flag : 0, flag);
        } else {
            View decor=w.getDecorView();
            int flags=decor.getSystemUiVisibility();
            decor.setSystemUiVisibility(lightBar ? flags | SYSTEM_UI_FLAG_LIGHT_STATUS_BAR :
                flags & ~SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    void previewReady() {
        if (owner.isFinishing() || owner.isDestroyed() || !isAttachedToWindow()) return;
        if (edgeToEdge) {
            try {
                editor.evaluateJavascript("document.documentElement.classList.add('pa-photo');", null);
            } catch (Throwable ignored) {}
        }
        if (edgeToEdge && !revealed) {
            editor.postVisualStateCallback(++generation, new WebView.VisualStateCallback() {
                @Override public void onComplete(long requestId) {
                    if (isAttachedToWindow() && !owner.isFinishing() && !owner.isDestroyed()) revealEditor();
                }
            });
        }
        if (getPaddingTop()==0) return;
        editor.postVisualStateCallback(++generation, new WebView.VisualStateCallback() {
            @Override public void onComplete(long requestId) {
                if (requestId == generation && isAttachedToWindow()) refresh();
            }
        });
    }

    void committed() {
        if (owner.isFinishing() || owner.isDestroyed()) return;
        ready=true;
        applyIcons();
        if (edgeToEdge) {
            pushSafeInsets();
            postDelayed(this::pushSafeInsets, 120);
            if (!revealed && !waitPreviewReveal) {
                editor.postVisualStateCallback(++generation, new WebView.VisualStateCallback() {
                    @Override public void onComplete(long requestId) {
                        if (isAttachedToWindow() && !owner.isFinishing() && !owner.isDestroyed()) revealEditor();
                    }
                });
            }
            return;
        }
        refresh();
        // Delayed image decoding (e.g. the film editor and LUT canvas).
        removeCallbacks(assets);
        if (getPaddingTop()>0) postDelayed(assets, 1100);
    }

    private void refresh() {
        removeCallbacks(initial);
        removeCallbacks(settle);
        if (!ready || !isAttachedToWindow() || getPaddingTop()==0) return;
        postDelayed(initial, 54);
        postDelayed(settle, 360);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if(hasFocus) { applyIcons(); refresh(); }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        boolean handled=super.dispatchTouchEvent(event);
        // The editor can toggle a theme or open a modal in-place. Coalesce
        // on release only: never poll in a frame loop or during a drag.
        if (event.getActionMasked()==MotionEvent.ACTION_UP) refresh();
        return handled;
    }

    private void sample() {
        if (!ready || busy || !isAttachedToWindow() || !hasWindowFocus() || owner.isFinishing()
            || owner.isDestroyed() || editor.getHeight()<3 || editor.getWidth()<1 || getPaddingTop()==0) return;
        editor.getLocationInWindow(location);
        int x=location[0], y=location[1]+1;
        Rect edge=new Rect(x,y,x+editor.getWidth(),y+1);
        int version=generation;
        if(spare==null) spare=Bitmap.createBitmap(BINS,1,Bitmap.Config.ARGB_8888);
        Bitmap next=spare;
        busy=true;
        try {
            PixelCopy.request(owner.getWindow(),edge,next,result->{
                busy=false;
                if(result!=PixelCopy.SUCCESS || !isAttachedToWindow() || !hasWindowFocus() || version!=generation) return;
                // Smooth periodic patterns (e.g. architectural grid lines) so stretching
                // the 1px scanline across the status bar never creates vertical stripes.
                int[] row=new int[BINS], tmp=new int[BINS];
                next.getPixels(row,0,BINS,0,0,BINS,1);
                for (int pass=0;pass<2;pass++) {
                    for (int i=0;i<BINS;i++) {
                        int r=0,g=0,b=0,cnt=0;
                        int lo=Math.max(0,i-7), hi=Math.min(BINS-1,i+7);
                        for (int j=lo;j<=hi;j++) {
                            int c=row[j];
                            r+=(c>>16)&255; g+=(c>>8)&255; b+=c&255; cnt++;
                        }
                        tmp[i]=Color.rgb(r/cnt,g/cnt,b/cnt);
                    }
                    System.arraycopy(tmp,0,row,0,BINS);
                }
                next.setPixels(row,0,BINS,0,0,BINS,1);
                // Contrast is determined by the two icon runs, not the hole
                // in the middle. Use hysteresis around the WCAG crossover.
                float luma=0;
                for (int i=0;i<BINS/4;i++)
                    luma+=Color.luminance(row[i])+Color.luminance(row[BINS-1-i]);
                luma/=(BINS/2);
                boolean light=luma>(lightBar ? .158f : .20f);
                if (light!=lightBar) {lightBar=light;applyIcons();}
                if(current!=null && current.sameAs(next)) return;
                spare=current;current=next;
                invalidate(0,0,getWidth(),getPaddingTop());
            },ui);
        } catch(IllegalArgumentException|IllegalStateException unavailable){
            // The first draw or a closing window can have no committed surface.
            busy=false;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (edgeToEdge && lightBar) {
            // Paint crisp architectural studio grid from Frame 0 behind the transparent WebView
            // so neither window entry nor initial JS mount ever flashes flat white.
            float step = 28f * density;
            int w = getWidth(), h = getHeight();
            for (float x = step; x < w; x += step) canvas.drawLine(x, 0f, x, h, gridPaint);
            for (float y = step; y < h; y += step) canvas.drawLine(0f, y, w, y, gridPaint);
            canvas.drawLine(0.5f, 0f, 0.5f, h, seamPaint);
            return;
        }
        if(getPaddingTop()==0) return;
        band.set(0,0,getWidth(),getPaddingTop());
        if (current!=null) canvas.drawBitmap(current,null,band,paint);
        else {paint.setColor(initialColor);canvas.drawRect(band,paint);}
    }

    @Override protected void onDetachedFromWindow() {
        generation++;
        removeCallbacks(initial);removeCallbacks(settle);removeCallbacks(assets);removeCallbacks(revealFailsafe);
        editor.animate().cancel();
        super.onDetachedFromWindow();
    }
}

