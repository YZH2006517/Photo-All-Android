package org.photoall.film.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.Toast
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Native Android port of Liquid Glass UI (`https://liquidglass.onemorethink.dev`,
 * `https://github.com/bilalgursen/liquid-glass`, Copyright (c) Bilal Abdullah Gürşen, MIT License).
 *
 * Ports the exact WebGL2 optical fragment shader & light-theme tokens (`engine.ts`, `glass-card.tsx`,
 * `glass-layer.tsx`, `styles.css`) to Android 13+ AGSL [RuntimeShader]:
 * - True multi-layer SDF drop shadow (`near` + `far`, `vFade`, `outsideCol`) rendered outside view bounds
 * - Zero fake CSS stroke on light glass (edges are sculpted purely by refraction, 3-band liquid inner
 *   shading, directional specular rim light, Fresnel, warm bottom caustic, and floating drop shadow)
 * - SDF smooth polynomial droplet union `melt()` for `GlassActionButton`
 * - Exact spring physics (`PRESS`, `HOVER_X/Y`, `DROPLET_OUT/IN`, rubber-band gel `PULL`, `GLOW`, `LIGHT`)
 *
 * Cost model: frame loop runs ONLY while a spring, glow, pointer light, pull, or droplet moves.
 * Falls back cleanly on API < 33 with a one-time user notice.
 */
object OneMoreGlass {

    enum class Material {
        /** `GlassCard` (Hold): white frosted glass with radial rim bend, 9-tap frost blur, 1.5x saturation, twin floating shadow. */
        CARD,
        /** `GlassButton` / `GlassButtonGroup` (Press / Share): crystal-clear glass with edge refraction, RGB dispersion, 3-band inner meniscus, rim light, caustic, twin shadow. */
        CLEAR,
        /** `GlassActionButton` / tinted `GlassButton` (Merge / Press): rich tinted glass thinning at rim (`edgeClear`), full bevel shading, specular rim & twin shadow. */
        TINTED,
    }

    data class Spec(
        val material: Material = Material.CLEAR,
        val radiusDp: Float = 26f,
        val pill: Boolean = false,
        /** Surface color under the glass (light studio `#F5F5F7` or dark `#121315`). */
        val surfaceColor: Int = 0xfff5f5f7.toInt(),
        /** Fill/tint color (pure white for light CARD/CLEAR, obsidian `#171717` for dark tinted CTA). */
        val tintColor: Int = 0xffffffff.toInt(),
        /** Tint cover (0..1). CARD light default 0.74; CLEAR light default 0.06 (crystal clear!). */
        val tintAlpha: Float = 0.06f,
        /** Tinted glass rim thinning towards surface (engine.ts: 0.20). */
        val edgeClear: Float = 0.20f,
        /** Light glass has NO flat border (`0f`, matching glass-card.tsx); set > 0 only for dark mode cards. */
        val borderAlpha: Float = 0f,
        val borderWidthDp: Float = 0.95f,
        val outlineAlpha: Float = 0f,
        /** Interactive press swell, touch GLOW/LIGHT, directional rim lean. */
        val interactive: Boolean = true,
        /** Rubber-band gel drag pull (buttons & pills; false for large cards). */
        val pullable: Boolean = false,
        /** Separate circular right droplet that melts smoothly into the pill on press. */
        val hasDroplet: Boolean = false,
        /** Drop shadow multiplier (1.0 = exact engine.ts `0.12` strength). */
        val shadowScale: Float = 1.0f,
        /** Flush drop shadow (true for GlassCard, false for lifted buttons). */
        val shadowFlush: Boolean = false,
        /** Light theme flag (controls LIGHT white pool strength: 0.30 light vs 0.16 dark). */
        val lightTheme: Boolean = true,
    )

    // ---- Per-window high-res stage backdrop registry for leak-free optical refraction ---------

    private data class StageEntry(
        val bmp: Bitmap,
        val cardBmp: Bitmap?,
        val originX: Int,
        val originY: Int,
        val stageW: Int,
        val stageH: Int,
    )

    private val stageLock = Any()
    private val stageByRoot = WeakHashMap<View, StageEntry>()
    @Volatile
    private var legacyStage: StageEntry? = null
    private val activeViews = Collections.newSetFromMap(WeakHashMap<GlassView, Boolean>())

    /** The backdrop now refracted (optionally scoped to [host]'s window). */
    fun currentStageBackdrop(host: View? = null): Bitmap? {
        val root = host?.rootView
        synchronized(stageLock) {
            if (root != null) {
                stageByRoot[root]?.bmp?.takeIf { !it.isRecycled }?.let { return it }
            }
            return legacyStage?.bmp?.takeIf { !it.isRecycled }
        }
    }

    /**
     * Bind a crisp studio backdrop bitmap strictly to [host]'s own window (`host.rootView`).
     * Dialogs, sheets, and other Activities will NEVER accidentally refract this window's bitmap.
     */
    fun setStageBackdrop(
        host: View,
        bmp: Bitmap?,
        cardBmp: Bitmap? = null,
        originX: Int = 0,
        originY: Int = 0,
        stageW: Int = 0,
        stageH: Int = 0,
    ) {
        val root = host.rootView ?: host
        val safe = bmp?.takeIf { !it.isRecycled }
        synchronized(stageLock) {
            if (safe == null) {
                stageByRoot.remove(root)
            } else {
                stageByRoot[root] = StageEntry(
                    bmp = safe,
                    cardBmp = cardBmp?.takeIf { !it.isRecycled },
                    originX = if (stageW > 0) originX else 0,
                    originY = if (stageH > 0) originY else 0,
                    stageW = if (stageW > 0) stageW else 0,
                    stageH = if (stageH > 0) stageH else 0,
                )
            }
        }
        for (v in activeViews.toList()) {
            if (v.rootView === root) {
                v.clearBackdropShaderCache()
                v.invalidate()
            }
        }
    }

    /** Detach [host]'s window backdrop when that screen closes without disturbing other windows. */
    fun clearStageBackdrop(host: View?) {
        val root = host?.rootView ?: host ?: return
        synchronized(stageLock) {
            stageByRoot.remove(root)
        }
    }

    /**
     * Legacy global backdrop setter kept for backward compatibility.
     * Prefer [setStageBackdrop(host, bmp, ...)] so each window stays strictly isolated.
     */
    fun setStageBackdrop(
        bmp: Bitmap?,
        cardBmp: Bitmap? = null,
        originX: Int = 0,
        originY: Int = 0,
        stageW: Int = 0,
        stageH: Int = 0,
    ) {
        val safe = bmp?.takeIf { !it.isRecycled }
        synchronized(stageLock) {
            legacyStage = if (safe == null) null else StageEntry(
                bmp = safe,
                cardBmp = cardBmp?.takeIf { !it.isRecycled },
                originX = if (stageW > 0) originX else 0,
                originY = if (stageH > 0) originY else 0,
                stageW = if (stageW > 0) stageW else 0,
                stageH = if (stageH > 0) stageH else 0,
            )
        }
        for (v in activeViews.toList()) {
            v.clearBackdropShaderCache()
            v.invalidate()
        }
    }

    private fun resolveStageFor(root: View): StageEntry? {
        synchronized(stageLock) {
            stageByRoot[root]?.let { entry ->
                if (!entry.bmp.isRecycled) return entry
                stageByRoot.remove(root)
            }
            val legacy = legacyStage?.takeIf { !it.bmp.isRecycled } ?: return null
            // Never squish a full-screen legacy stage into a smaller Dialog / popup window!
            val dm = root.resources.displayMetrics
            val fullScreen = root.width >= (dm.widthPixels * 0.85f).toInt() &&
                root.height >= (dm.heightPixels * 0.85f).toInt()
            return if (fullScreen) legacy else null
        }
    }

    // ---- Exact physics constants from bilalgursen/liquid-glass engine.ts -----------------------

    private const val DESIGN_HEIGHT = 120f
    private const val PRESS_SCALE = 1.055f
    private const val CARD_PRESS_SCALE = 0.988f
    private const val HOVER_GROW = 0.045f
    private const val DROPLET_GAP = 0.24f

    // SPRINGS
    private const val PRESS_OMEGA = 16f
    private const val PRESS_ZETA = 0.60f
    private const val HOVER_X_OMEGA = 17f
    private const val HOVER_X_ZETA = 0.42f
    private const val HOVER_Y_OMEGA = 12f
    private const val HOVER_Y_ZETA = 0.34f
    private const val DROP_OUT_OMEGA = 6.2f
    private const val DROP_OUT_ZETA = 0.72f
    private const val DROP_IN_OMEGA = 19.0f
    private const val DROP_IN_ZETA = 0.74f

    // GLOW & LIGHT (engine.ts lines 373-509, tuned so quick tap finishes cleanly before transition)
    private const val GLOW_AMOUNT_LIGHT = 1.65f
    private const val GLOW_AMOUNT_DARK = 2.15f
    private const val GLOW_HOLD_SEC = 0.08f
    private const val GLOW_RISE_SPEED = 64f
    private const val GLOW_FADE_SPEED = 9.5f
    private const val GLOW_SPREAD_SPEED = 7.5f
    private const val LIGHT_STRENGTH_LIGHT = 0.30f
    private const val LIGHT_STRENGTH_DARK = 0.18f
    private const val LIGHT_RISE_OMEGA = 22f
    private const val LIGHT_RISE_ZETA = 0.78f
    private const val LIGHT_FADE_OMEGA = 11f
    private const val LIGHT_FADE_ZETA = 0.98f

    // PULL (engine.ts lines 541-577)
    private const val PULL_SMALL_UNTIL_DP = 76f
    private const val PULL_SMALL_REACH_DP = 4f
    private const val PULL_SMALL_REACH_PER_DP = 0.14f
    private const val PULL_REACH_DP = 3f
    private const val PULL_REACH_PER_DP = 0.038f
    private const val PULL_REACH_MAX_DP = 9.5f
    private const val PULL_RESISTANCE = 0.55f
    private const val PULL_FOLLOW_OMEGA = 22f
    private const val PULL_FOLLOW_ZETA = 0.96f
    private const val PULL_RELEASE_OMEGA = 15f
    private const val PULL_RELEASE_ZETA = 0.54f
    private const val PULL_STRETCH = 0.48f
    private const val PULL_SMALL_STRETCH_MAX = 0.15f
    private const val PULL_STRETCH_MAX = 0.09f

    class Spring(var x: Float = 0f, var v: Float = 0f) {
        fun step(target: Float, omega: Float, zeta: Float, dt: Float): Boolean {
            val d = x - target
            if (zeta > 0.9995f) {
                val b = v + omega * d
                val e = exp(-omega * dt)
                x = target + (d + b * dt) * e
                v = (v - omega * b * dt) * e
            } else {
                val wd = omega * sqrt(max(1e-6f, 1f - zeta * zeta))
                val b = (v + zeta * omega * d) / wd
                val e = exp(-zeta * omega * dt)
                val c = cos(wd * dt)
                val s = sin(wd * dt)
                val nx = (d * c + b * s) * e
                x = target + nx
                v = e * wd * (b * c - d * s) - zeta * omega * nx
            }
            val settled = abs(x - target) < 5e-4f * max(1f, abs(target)) && abs(v) < 0.005f
            if (settled) {
                x = target
                v = 0f
            }
            return !settled
        }
    }

    fun rubberBand(offset: Float, limit: Float, resistance: Float = PULL_RESISTANCE): Float {
        if (limit <= 0f) return 0f
        return sign(offset) * limit * (1f - 1f / ((abs(offset) * resistance) / limit + 1f))
    }

    // ---- Per-view AGSL RuntimeShader factory (API 33+) -----------------------------------------

    private var agslBroken = false
    private var notifiedFallback = false

    val supportsAgsl: Boolean get() = Build.VERSION.SDK_INT >= 33 && !agslBroken

    internal fun createShaderOrNull(context: Context): RuntimeShader? {
        if (Build.VERSION.SDK_INT < 33) {
            notifyFallbackOnce(context)
            return null
        }
        if (agslBroken) return null
        return runCatching { RuntimeShader(AGSL_LIQUID_GLASS) }
            .onFailure {
                android.util.Log.w("OneMoreGlass", "AGSL compile failed, falling back to 2D glass", it)
                agslBroken = true
                notifyFallbackOnce(context)
            }
            .getOrNull()
    }

    private fun notifyFallbackOnce(context: Context) {
        if (notifiedFallback) return
        notifiedFallback = true
        runCatching {
            Toast.makeText(context.applicationContext, "当前系统不支持实时液态玻璃着色器，已自动降级为柔光玻璃渲染", Toast.LENGTH_SHORT).show()
        }
    }

    private val fallbackBitmap: Bitmap by lazy {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(0xfff5f5f7.toInt()) }
    }
    private val darkFallbackBitmap: Bitmap by lazy {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff14161c.toInt()) }
    }
    private val fallbackShader: BitmapShader by lazy {
        BitmapShader(fallbackBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }

    /**
     * Exact AGSL port of `bilalgursen/liquid-glass` `engine.ts` FRAGMENT shader:
     * - Draws BOTH the multi-layer floating SDF drop shadow (`outsideCol`: tight `near` + soft `far`,
     *   exact `vFade` & `dim` gamma curve) outside the glass AND the optically refracted glass inside!
     * - Mode 0 (CARD): radial rim bend (`bendCurve = 12`) + 9-tap golden-spiral frost blur + 1.5x saturation + luminous white tint
     * - Mode 1 (CLEAR): strong bevel refraction (`refract = 37`) + RGB chromatic dispersion + 1.5x saturation + crystal clear body
     * - Mode 2 (TINTED): rich fill thinning smoothly toward surface at the rim (`edgeClear = 0.20`)
     * - Exact `engine.ts` lighting: `topDim` (0.30 + 0.02 base), 3-band inner meniscus (`inner = 0.10`),
     *   directional specular `rimLine` (`0.55`) + `fresnel` (`0.02`) + warm bottom `caustic` (`0.08`),
     *   press-point internal `GLOW`, and soft radial `LIGHT` pool.
     */
    private const val AGSL_LIQUID_GLASS = """
uniform shader img;
uniform float4 uBox;        // l, t, r, b of glass body in view px
uniform float4 uPad;        // padL, padT, padR, padB in view px (shadow canvas bounds)
uniform float4 uGeom;       // radius(du), bevel(du), unit(px/du), mode(0=card,1=clear,2=tinted)
uniform float4 uBody;       // hx(du), hy(du), bodyX(du), dp
uniform float4 uDrop;       // dropX(du), dropR(du), dropK(du), hasDrop(0/1)
uniform float4 uTint;       // r, g, b, tintAlpha (or edgeClear for tinted)
uniform float4 uSurface;    // sr, sg, sb, frostSigma(px)
uniform float4 uOptics;     // refract(du), dispersion, saturation, bendCurve
uniform float4 uLighting;   // rim, fresnel, inner, caustic
uniform float4 uTopAndDir;  // topRefl, lightMix, lightDirX, lightDirY
uniform float4 uShadow;     // amount, softness(du), offset(du), flush(0/1)
uniform float4 uBorder;     // borderAlpha, borderWidth(du), outlineAlpha, outlineWidth(du)
uniform float4 uGlow;       // localX(du), localY(du), radius(du), amount
uniform float4 uLight;      // localX(du), localY(du), radius(du), amount
uniform float uDarkMode;    // 0 = light studio theme, 1 = dark photo liquid glass

float3 backdrop(float2 px) {
    return float3(img.eval(px).rgb);
}

float roundRect(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

float melt(float a, float b, float k) {
    float kk = max(k, 0.001);
    float h = clamp(0.5 + 0.5 * (a - b) / kk, 0.0, 1.0);
    return mix(a, b, h) - kk * h * (1.0 - h);
}

float shape(float2 p) {
    float body = roundRect(p - float2(uBody.z, 0.0), uBody.xy, uGeom.x);
    if (uDrop.w > 0.5 && uDrop.y > 0.0) {
        float d = length(p - float2(uDrop.x, 0.0)) - uDrop.y;
        body = melt(d, body, uDrop.z);
    }
    return body;
}

float heightFromDist(float d, float bevel) {
    float t = pow(max(clamp(-d / max(bevel, 0.001), 0.0, 1.0), 0.0001), 1.0 / 1.4);
    return sqrt(max(1.0 - (1.0 - t) * (1.0 - t), 0.0));
}

float dim1(float k) { return pow(max(clamp(k, 0.0, 1.0), 0.0001), 1.0 / 2.2); }
float3 dim3(float3 k) {
    return float3(dim1(k.r), dim1(k.g), dim1(k.b));
}

float3 frosted9(float2 p, float sigmaPx) {
    if (sigmaPx < 0.4) return backdrop(p);
    float3 sum = backdrop(p) * 0.22;
    float total = 0.22;
    float r1 = sigmaPx * 1.15;
    float r2 = sigmaPx * 2.15;
    sum += backdrop(p + float2( r1,  0.0)) * 0.11;
    sum += backdrop(p + float2(-r1,  0.0)) * 0.11;
    sum += backdrop(p + float2( 0.0,  r1)) * 0.11;
    sum += backdrop(p + float2( 0.0, -r1)) * 0.11;
    float d2 = r2 * 0.7071;
    sum += backdrop(p + float2( d2,  d2)) * 0.085;
    sum += backdrop(p + float2(-d2,  d2)) * 0.085;
    sum += backdrop(p + float2( d2, -d2)) * 0.085;
    sum += backdrop(p + float2(-d2, -d2)) * 0.085;
    total += 0.44 + 0.34;
    return sum / total;
}

half4 main(float2 px) {
    float unit = max(uGeom.z, 0.01);
    float2 center = (uBox.xy + uBox.zw) * 0.5;
    float2 local = (px - center) / unit;
    float dist = shape(local);

    float ny = local.y / max(uBody.y, 1.0);
    float nx = (local.x - uBody.z) / max(uBody.x, 1.0);
    float ly = local.y;

    // 1. Multi-layer SDF drop shadow (engine.ts lines 1288-1321)
    float vFade = smoothstep(-0.1, 0.9, ny) * 0.92 + 0.08;
    float outside = mix(smoothstep(-4.0, 14.0, dist), 1.0, uShadow.w);
    float nearSh = 1.0 - smoothstep(-6.0, max(uShadow.y, 1.0), shape(local - float2(0.0, uShadow.z)));
    float farSh = 1.0 - smoothstep(-10.0, max(uShadow.y * 1.55, 1.0), shape(local - float2(0.0, uShadow.z * 1.65)));
    // Fade smoothly before padded draw rect edges so shadows never clip hard
    float bL = px.x - (uBox.x - uPad.x);
    float bT = px.y - (uBox.y - uPad.y);
    float bR = (uBox.z + uPad.z) - px.x;
    float bB = (uBox.w + uPad.w) - px.y;
    float borderPx = min(min(bL, bT), min(bR, bB));
    float edgeFade = smoothstep(0.0, 10.0 * uBody.w, borderPx);
    float sh = clamp((nearSh * 0.68 + farSh * 0.52) * uShadow.x * vFade * outside, 0.0, 0.85) * edgeFade;
    float shAlpha = 1.0 - dim1(1.0 - sh);
    half4 outsideCol = half4(0.0, 0.0, 0.0, half(shAlpha));

    float aa = 0.85 / unit;
    float mask = 1.0 - smoothstep(-aa, aa, dist);
    if (mask <= 0.001) return outsideCol;

    float bevel = max(uGeom.y, 1.0);
    float mode = uGeom.w;

    // 2. Bevel height field & surface normal — reuse 2 finite-difference SDF evals for both dir & height!
    float e = 1.25;
    float distX = shape(local + float2(e, 0.0));
    float distY = shape(local + float2(0.0, e));
    float h = heightFromDist(dist, bevel);
    float2 grad = float2(heightFromDist(distX, bevel) - h,
                         heightFromDist(distY, bevel) - h) / e;
    float3 normal = normalize(float3(-grad * 42.0, 1.0));
    float depth = clamp(1.0 - h, 0.0, 1.0);
    float edge = 1.0 - smoothstep(0.0, bevel * 0.35, -dist);
    float2 dg = float2(distX - dist, distY - dist);
    float dgl = length(dg);
    float2 dir = dgl > 0.0001 ? dg / dgl : float2(0.0, -1.0);

    // 3. Refraction / Tint body
    float3 glass;
    if (mode < 0.5) {
        if (uDarkMode > 0.5) {
            // Dark photo GlassCard: 0.0px interior alignment + narrow bevel-only optical refraction + silky pre-blurred backdrop
            float cardEdge = 1.0 - smoothstep(0.0, bevel * 0.92, -dist);
            float2 bendPx = -dir * uOptics.x * pow(max(cardEdge, 0.0001), uOptics.w) * unit;
            float split = uOptics.y * 0.35;
            float3 col;
            if (uSurface.w >= 0.4) {
                col = frosted9(px + bendPx, uSurface.w);
            } else if (cardEdge > 0.01 && split > 0.001) {
                col = float3(
                    backdrop(px + bendPx * (1.0 + split)).r,
                    backdrop(px + bendPx).g,
                    backdrop(px + bendPx * (1.0 - split)).b
                );
            } else {
                col = backdrop(px + bendPx);
            }
            float luma = dot(col, float3(0.2126, 0.7152, 0.0722));
            col = max(mix(float3(luma), col, uOptics.z), 0.0);
            glass = mix(col, uTint.rgb, uTint.a);
            // Subtle overhead glass sheen across the upper curved dome (no chalky wash)
            float topSheen = (1.0 - smoothstep(-0.98, -0.35, ny)) * uTopAndDir.x * 0.42;
            glass += float3(0.94, 0.96, 1.0) * topSheen;
        } else {
            // Mode 0 (Light): GlassCard (radial rim bend + frost blur + 1.5x saturation + crisp white tint)
            float halfMin = max(min(uBody.x, uBody.y), 1.0);
            float ratio = clamp(1.0 - abs(dist) / (halfMin * 0.72), 0.0, 1.0);
            float k = pow(max(ratio, 0.0001), uOptics.w);
            float2 cvec = local - float2(uBody.z, 0.0);
            float clen = max(length(cvec), 0.001);
            float2 bendPx = (-cvec / clen) * k * uOptics.x * unit;
            float3 col = frosted9(px + bendPx, uSurface.w);
            float luma = dot(col, float3(0.2126, 0.7152, 0.0722));
            col = max(mix(float3(luma), col, uOptics.z), 0.0);
            // Subtle lens dome highlight across card
            float top = (1.0 - smoothstep(-0.05, 0.75, ny)) * (1.0 - nx * 0.12) * uTopAndDir.x * 0.6;
            col *= dim3(1.0 - float3(1.0, 1.0, 0.72) * top);
            glass = mix(col, uTint.rgb, uTint.a);
        }
    } else if (mode < 1.5) {
        // Mode 1: Clear refractive GlassButton / Pill (bevel bend + RGB chromatic dispersion)
        float2 bendPx = -dir * uOptics.x * pow(max(edge, 0.0001), uOptics.w) * unit;
        float split = uOptics.y * 0.35;
        float3 col = float3(
            backdrop(px + bendPx * (1.0 + split)).r,
            backdrop(px + bendPx).g,
            backdrop(px + bendPx * (1.0 - split)).b
        );
        float luma = dot(col, float3(0.2126, 0.7152, 0.0722));
        col = max(mix(float3(luma), col, uOptics.z), 0.0);
        if (uDarkMode > 0.5) {
            glass = mix(col, uTint.rgb, uTint.a);
            float dome = (1.0 - smoothstep(-0.85, 0.15, ny)) * (1.0 - abs(nx) * 0.18) * uTopAndDir.x * 0.28;
            glass += float3(0.95, 0.97, 1.0) * dome;
        } else {
            // Top dome reflection (engine.ts line 1504: uTopRefl * 0.6 + uTopBase)
            float top = (1.0 - smoothstep(-0.05, 0.75, ny)) * (1.0 - nx * 0.12) * uTopAndDir.x * 0.6 + 0.02;
            col *= dim3(1.0 - float3(1.0, 1.0, 0.72) * top);
            glass = mix(col, uTint.rgb, uTint.a);
        }
    } else {
        // Mode 2: Tinted liquid glass (own color thinning towards surface at rim)
        glass = mix(uSurface.rgb, uTint.rgb, 1.0 - edge * uTint.a);
        float top = (1.0 - smoothstep(-0.05, 0.75, ny)) * (1.0 - nx * 0.12) * uTopAndDir.x * 0.6 + 0.02;
        glass *= dim3(1.0 - float3(1.0, 1.0, 0.72) * top);
    }

    // 4. Three-band liquid inner shading (engine.ts lines 1541-1552: gives real poured-glass meniscus!)
    float up = clamp(-dir.y, 0.0, 1.0);
    float right = clamp(dir.x, 0.0, 1.0);
    float left = clamp(-dir.x, 0.0, 1.0);
    float down = clamp(dir.y, 0.0, 1.0);
    float inner = uLighting.z;
    if (inner > 0.001) {
        float innerBand = smoothstep(bevel * -0.19, bevel * -0.024, dist);
        glass *= dim1(1.0 - innerBand * (up + left * 0.6 + right * 0.3 + down * 0.15) * inner * 2.2);
        float deepBand = smoothstep(bevel * -0.73, bevel * -0.13, dist);
        glass *= dim1(1.0 - deepBand * left * inner * 2.0);
        float hx = (dist + bevel * 0.45) / max(bevel * 0.26, 0.01);
        float ring = exp(-hx * hx);
        glass *= dim1(1.0 - ring * (right * 0.9 + up * 0.5 + left * 0.4 + down * 0.3) * inner * 1.5);
    }

    // 5. Directional specular rim light + Fresnel (engine.ts lines 1554-1604)
    if (uLighting.x > 0.001) {
        float fresnel = pow(max(clamp(1.0 - normal.z, 0.0, 1.0), 0.0001), uDarkMode > 0.5 ? 4.2 : 6.0);
        float rimW = max(1.15 / unit, 0.9);
        float rimLine = 1.0 - smoothstep(0.0, rimW * 1.5, abs(dist + rimW * 1.35));
        float fall = exp(-(ly / 30.0) * (ly / 30.0));
        float studioLight = right * right * fall * 0.9 + down * down * 0.2 + left * left * 0.55 + up * up * 0.32;
        float studioDark = up * up * 0.74 + left * left * 0.44 + right * right * 0.42 + down * down * 0.26 + (up * left + down * right) * 0.58;
        float studio = mix(studioLight, studioDark, uDarkMode);
        float lightCos = dot(dir, uTopAndDir.zw);
        float facing = clamp(lightCos, 0.0, 1.0);
        float away = clamp(-lightCos, 0.0, 1.0);
        float aimed = facing * facing * 0.9 + away * away * 0.55;
        float lean = uTopAndDir.y * 0.4;
        float rimDir = mix(studio, aimed, lean);
        float front = mix(mix(right, up * 0.65 + left * 0.35 + right * 0.35, uDarkMode), facing, lean);
        glass += float3(1.0) * (rimLine * rimDir * uLighting.x + fresnel * front * uLighting.y);
    }

    // 6. Press-point internal GLOW (engine.ts lines 1628-1631)
    if (uGlow.w > 0.001) {
        float2 gd = (local - uGlow.xy) / max(uGlow.z, 1.0);
        float glowAt = uGlow.w * exp(-dot(gd, gd));
        float glassL = max(dot(glass, float3(0.2126, 0.7152, 0.0722)), 0.01);
        glass *= pow(glassL, 1.0 / (1.0 + glowAt)) / glassL;
    }

    // 7. Soft pointer LIGHT pool (engine.ts lines 1635-1637)
    if (uLight.w > 0.001) {
        float white = uLight.w * max(1.0 - length(local - uLight.xy) / max(uLight.z, 0.01), 0.0);
        glass = mix(glass, float3(1.0), min(white, 1.0));
    }

    // 8. Warm bottom caustic (engine.ts line 1640)
    if (uLighting.w > 0.001) {
        glass += float3(1.0, 0.92, 0.86) * smoothstep(0.72, 0.98, depth) * down * uLighting.w;
    }

    // 9. Optional border / outline (0 on light glass, matching glass-card.tsx!)
    if (uBorder.x > 0.001 && uBorder.y > 0.0) {
        float bMask = smoothstep(-uBorder.y - aa, -uBorder.y + aa, dist);
        glass = mix(glass, float3(1.0), bMask * uBorder.x);
    }
    if (uBorder.z > 0.001 && uBorder.w > 0.0) {
        float oMask = smoothstep(-uBorder.w - aa, -uBorder.w + aa, dist);
        glass = mix(glass, float3(0.0), oMask * uBorder.z);
    }

    return mix(outsideCol, half4(half3(clamp(glass, 0.0, 1.0)), 1.0), half(mask));
}
"""

    // ---- Interactive Liquid Glass Container View -----------------------------------------------

    open class GlassView(
        context: Context,
        var spec: Spec,
    ) : FrameLayout(context) {

        private val d = resources.displayMetrics.density
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

        private val drawRect = RectF()
        private val bodyRect = RectF()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val matrix = Matrix()
        private val loc = IntArray(2)
        private var ownShader: RuntimeShader? = null
        private var shaderInitTried = false
        private var boundTintedDummy = false
        private var cachedBitmap: Bitmap? = null
        private var cachedBitmapShader: BitmapShader? = null

        private val pressSpring = Spring(0f, 0f)
        private val growXSpring = Spring(0f, 0f)
        private val growYSpring = Spring(0f, 0f)
        private val dropletSpring = Spring(if (spec.hasDroplet) 1f else 0f, 0f)
        private val pullXSpring = Spring(0f, 0f)
        private val pullYSpring = Spring(0f, 0f)
        private val lightSpring = Spring(0f, 0f)

        private var held = false
        private var dropletTarget = if (spec.hasDroplet) 1f else 0f
        private var touchDownX = 0f
        private var touchDownY = 0f
        private var lightX = 0f
        private var lightY = 0f
        private var glowX = 0f
        private var glowY = 0f
        private var glowAmt = 0f
        private var glowReach = 1f
        private var glowHoldLeft = 0f
        private var glowRising = false
        private var lightDirX = -0.7071f
        private var lightDirY = -0.7071f
        private var lightMix = 0f
        private var pullTargetX = 0f
        private var pullTargetY = 0f

        private var animating = false
        private var lastFrameNs = 0L
        private val glassNode: android.graphics.RenderNode? =
            if (Build.VERSION.SDK_INT >= 31) android.graphics.RenderNode("OneMoreGlass").apply {
                setUseCompositingLayer(true, null)
                setClipToBounds(false)
            } else null
        private var glassDirty = true
        private var cachedNodeW = -1
        private var cachedNodeH = -1
        private var cachedLocX = Int.MIN_VALUE
        private var cachedLocY = Int.MIN_VALUE

        var onDropletProgress: ((Float) -> Unit)? = null
        var dropletChild: View? = null
        var bodyChild: View? = null

        init {
            setWillNotDraw(false)
            clipChildren = false
            clipToPadding = false
            activeViews += this
        }

        /** True when the droplet is mostly merged into the pill body. */
        val isDropletMerged: Boolean get() = !spec.hasDroplet || dropletSpring.x < 0.25f

        internal fun clearBackdropShaderCache() {
            cachedBitmap = null
            cachedBitmapShader = null
            glassDirty = true
        }

        /** Updates optical material parameters (e.g. active/pressed tint) and marks the hardware RenderNode dirty. */
        /** What this glass lies on when that is not its window's backdrop (a sheet with its own ground), window-sized. */
        var ownStage: Bitmap? = null
            set(v) { if (field !== v) { field = v; clearBackdropShaderCache(); invalidate() } }

        fun updateSpec(newSpec: Spec) {
            if (spec == newSpec) return
            spec = newSpec
            glassDirty = true
            invalidate()
        }

        /** Immediately stop the Choreographer loop (e.g. right before launching an Activity). */
        fun stopAnimation() {
            if (animating) {
                Choreographer.getInstance().removeFrameCallback(frameCallback)
                animating = false
            }
        }

        fun pulse() {
            glowX = width * 0.5f
            glowY = height * 0.5f
            glowAmt = 0.25f
            glowReach = 1.25f
            glowHoldLeft = 0.07f
            glowRising = true
            // (a card does not wobble: its springs would only have it drawn anew for a second more)
            if (spec.material != Material.CARD) {
                growXSpring.v += 4.2f
                growYSpring.v += 3.4f
            }
            wake()
        }

        fun resetDroplet(animate: Boolean = true) {
            if (!spec.hasDroplet) return
            dropletTarget = 1f
            if (!animate) {
                dropletSpring.x = 1f
                dropletSpring.v = 0f
                glassDirty = true
                syncDropletChildren()
                invalidate()
            } else {
                glassDirty = true
                wake()
            }
        }

        fun mergeDroplet() {
            if (!spec.hasDroplet) return
            dropletTarget = 0f
            glassDirty = true
            wake()
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (spec.interactive && isEnabled) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        held = true
                        touchDownX = ev.x
                        touchDownY = ev.y
                        lightX = ev.x
                        lightY = ev.y
                        glowX = ev.x
                        glowY = ev.y
                        glowHoldLeft = GLOW_HOLD_SEC
                        glowRising = true
                        glowReach = 1.25f
                        updateAimDir(ev.x, ev.y)
                        pullTargetX = 0f
                        pullTargetY = 0f
                        if (spec.hasDroplet) dropletTarget = 0f
                        wake()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (held) {
                            updateAimDir(ev.x, ev.y)
                            if (spec.pullable) {
                                val dx = ev.x - touchDownX
                                val dy = ev.y - touchDownY
                                val wDp = width / d
                                val hDp = height / d
                                val longerDp = max(wDp, hDp)
                                val limitDp = if (longerDp <= PULL_SMALL_UNTIL_DP) {
                                    PULL_SMALL_REACH_DP + PULL_SMALL_REACH_PER_DP * longerDp
                                } else {
                                    min(PULL_REACH_MAX_DP, PULL_REACH_DP + PULL_REACH_PER_DP * longerDp)
                                }
                                val limitPx = limitDp * d
                                pullTargetX = rubberBand(dx, limitPx)
                                pullTargetY = rubberBand(dy * 0.55f, limitPx * 0.7f)
                            }
                            wake()
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (held) {
                            held = false
                            pullTargetX = 0f
                            pullTargetY = 0f
                            if (spec.hasDroplet) {
                                val inside = ev.x >= -touchSlop && ev.x <= width + touchSlop &&
                                    ev.y >= -touchSlop && ev.y <= height + touchSlop
                                if (!inside) dropletTarget = 1f
                            }
                            wake()
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (held) {
                            held = false
                            pullTargetX = 0f
                            pullTargetY = 0f
                            if (spec.hasDroplet) dropletTarget = 1f
                            wake()
                        }
                    }
                }
            }
            return super.dispatchTouchEvent(ev)
        }

        private fun updateAimDir(x: Float, y: Float) {
            val dx = x - width * 0.5f
            val dy = y - height * 0.5f
            val len = hypot(dx, dy)
            if (len > 2f) {
                lightDirX = dx / len
                lightDirY = dy / len
            }
        }

        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isAttachedToWindow || !animating) {
                    animating = false
                    return
                }
                val dt = if (lastFrameNs == 0L) 1f / 120f else ((frameTimeNanos - lastFrameNs) * 1e-9f).coerceIn(0.001f, 0.04f)
                lastFrameNs = frameTimeNanos

                var moving = false
                val pressTarget = if (held) 1f else 0f
                if (pressSpring.step(pressTarget, PRESS_OMEGA, PRESS_ZETA, dt)) moving = true

                val growTarget = if (held && spec.material != Material.CARD) 1f else 0f
                if (growXSpring.step(growTarget, HOVER_X_OMEGA, HOVER_X_ZETA, dt)) moving = true
                if (growYSpring.step(growTarget, HOVER_Y_OMEGA, HOVER_Y_ZETA, dt)) moving = true

                if (spec.hasDroplet) {
                    val omega = if (dropletTarget > 0.5f) DROP_OUT_OMEGA else DROP_IN_OMEGA
                    val zeta = if (dropletTarget > 0.5f) DROP_OUT_ZETA else DROP_IN_ZETA
                    if (dropletSpring.step(dropletTarget, omega, zeta, dt)) moving = true
                    syncDropletChildren()
                }

                if (spec.pullable) {
                    val pOmega = if (held) PULL_FOLLOW_OMEGA else PULL_RELEASE_OMEGA
                    val pZeta = if (held) PULL_FOLLOW_ZETA else PULL_RELEASE_ZETA
                    if (pullXSpring.step(pullTargetX, pOmega, pZeta, dt)) moving = true
                    if (pullYSpring.step(pullTargetY, pOmega, pZeta, dt)) moving = true
                }

                val lightTarget = if (held) 1f else 0f
                val lOmega = if (held) LIGHT_RISE_OMEGA else LIGHT_FADE_OMEGA
                val lZeta = if (held) LIGHT_RISE_ZETA else LIGHT_FADE_ZETA
                if (lightSpring.step(lightTarget, lOmega, lZeta, dt)) moving = true

                val mixTarget = if (held) 1f else 0f
                val mixNext = lightMix + (mixTarget - lightMix) * min(1f, dt * 10f)
                if (abs(mixNext - lightMix) > 0.002f) {
                    lightMix = mixNext
                    moving = true
                } else {
                    lightMix = mixTarget
                }

                val glowPeak = if (spec.material == Material.TINTED || !spec.lightTheme) GLOW_AMOUNT_DARK else GLOW_AMOUNT_LIGHT
                if (glowRising || glowAmt > 0.004f) {
                    if (glowRising) {
                        glowAmt += (glowPeak - glowAmt) * min(1f, dt * GLOW_RISE_SPEED)
                        if (glowAmt >= glowPeak * 0.96f) {
                            glowAmt = glowPeak
                            glowRising = false
                        }
                        moving = true
                    } else if (glowHoldLeft > 0f) {
                        glowHoldLeft -= dt
                        moving = true
                    } else {
                        glowAmt *= exp(-GLOW_FADE_SPEED * dt)
                        glowReach += (2.8f - glowReach) * min(1f, dt * GLOW_SPREAD_SPEED)
                        if (glowAmt < 0.004f) glowAmt = 0f else moving = true
                    }
                }

                applyTransforms()
                invalidate()

                if (moving) Choreographer.getInstance().postFrameCallback(this) else animating = false
            }
        }

        private fun wake() {
            if (!animating) {
                animating = true
                lastFrameNs = 0L
                Choreographer.getInstance().postFrameCallback(frameCallback)
            }
        }

        private fun applyTransforms() {
            if (!spec.interactive) return
            val p = pressSpring.x.coerceIn(-0.15f, 1.15f)
            val baseScale = if (spec.material == Material.CARD) {
                1f + (CARD_PRESS_SCALE - 1f) * p
            } else {
                1f + (PRESS_SCALE - 1f) * p
            }
            val wobX = if (spec.material == Material.CARD) 0f else growXSpring.x * HOVER_GROW * 0.55f
            val wobY = if (spec.material == Material.CARD) 0f else growYSpring.x * HOVER_GROW * 0.55f

            var sx = baseScale + wobX
            var sy = baseScale + wobY
            if (spec.pullable && width > 2 && height > 2) {
                val longerDp = max(width, height) / d
                val maxStretch = if (longerDp <= PULL_SMALL_UNTIL_DP) PULL_SMALL_STRETCH_MAX else PULL_STRETCH_MAX
                val pullStretchX = (abs(pullXSpring.x) / max(width.toFloat(), 1f) * PULL_STRETCH).coerceAtMost(maxStretch)
                val pullStretchY = (abs(pullYSpring.x) / max(height.toFloat(), 1f) * PULL_STRETCH).coerceAtMost(maxStretch)
                val netX = 1f + pullStretchX
                val netY = 1f + pullStretchY
                sx *= netX / sqrt(netY)
                sy *= netY / sqrt(netX)
                translationX = pullXSpring.x
                translationY = pullYSpring.x
            }
            scaleX = sx
            scaleY = sy
        }

        private fun syncDropletChildren() {
            if (!spec.hasDroplet || width <= 0 || height <= 0) return
            val t = dropletSpring.x.coerceIn(0f, 1.08f)
            val h = height.toFloat()
            val gap = h * DROPLET_GAP
            val bodyShift = -((h + gap) * 0.5f) * t
            bodyChild?.translationX = bodyShift
            dropletChild?.translationX = -((1f - t) * (h * 0.22f))
            onDropletProgress?.invoke(t)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            glassDirty = true
            syncDropletChildren()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            clearBackdropShaderCache()
            cachedLocX = Int.MIN_VALUE
            cachedLocY = Int.MIN_VALUE
            invalidate()
        }

        override fun onDetachedFromWindow() {
            stopAnimation()
            glassNode?.discardDisplayList()
            clearBackdropShaderCache()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 2f || h <= 2f) return
            bodyRect.set(0f, 0f, w, h)

            val rs = if (canvas.isHardwareAccelerated) {
                if (!shaderInitTried) {
                    shaderInitTried = true
                    ownShader = createShaderOrNull(context)
                }
                ownShader
            } else null
            if (rs != null) {
                val node = glassNode
                if (node != null && Build.VERSION.SDK_INT >= 31) {
                    var locMoved = false
                    var backdropChanged = false
                    if (spec.material != Material.TINTED) {
                        getLocationInWindow(loc)
                        if (loc[0] != cachedLocX || loc[1] != cachedLocY) {
                            cachedLocX = loc[0]
                            cachedLocY = loc[1]
                            locMoved = true
                        }
                        val expectedEntry = resolveStageFor(rootView)
                        val expectedBmp = ownStage?.takeIf { !it.isRecycled } ?: if (spec.material == Material.CARD && !spec.lightTheme) {
                            expectedEntry?.cardBmp?.takeIf { !it.isRecycled } ?: expectedEntry?.bmp
                        } else {
                            expectedEntry?.bmp
                        }
                        if (expectedBmp != null && cachedBitmap !== expectedBmp) {
                            backdropChanged = true
                        } else if (expectedBmp == null && cachedBitmap != null && cachedBitmap !== fallbackBitmap && cachedBitmap !== darkFallbackBitmap) {
                            backdropChanged = true
                        }
                    }
                    val needRecord = animating || glassDirty || locMoved || backdropChanged ||
                        cachedNodeW != width || cachedNodeH != height || !node.hasDisplayList()
                    if (needRecord) {
                        val padX = kotlin.math.ceil(22f * d).toInt()
                        val padT = kotlin.math.ceil(14f * d).toInt()
                        val padB = kotlin.math.ceil(34f * d).toInt()
                        node.setPosition(-padX, -padT, width + padX, height + padB)
                        val rec = node.beginRecording(width + padX * 2, height + padT + padB)
                        rec.translate(padX.toFloat(), padT.toFloat())
                        val ok = drawAgsl(rec, rs, w, h)
                        node.endRecording()
                        if (!ok) {
                            node.discardDisplayList()
                            drawFallback2D(canvas, w, h)
                            return
                        }
                        glassDirty = false
                        cachedNodeW = width
                        cachedNodeH = height
                    }
                    canvas.drawRenderNode(node)
                    return
                }
                if (drawAgsl(canvas, rs, w, h)) return
            }
            drawFallback2D(canvas, w, h)
        }

        private fun drawAgsl(canvas: Canvas, rs: RuntimeShader, w: Float, h: Float): Boolean {
            var resolvedStageEntry: StageEntry? = null
            if (spec.material == Material.TINTED) {
                // Tinted glass never samples img — skip getLocationInWindow & BitmapShader matrix work!
                if (!boundTintedDummy) {
                    rs.setInputShader("img", fallbackShader)
                    boundTintedDummy = true
                }
            } else {
                val root = rootView
                if (root.width <= 0 || root.height <= 0) return false
                getLocationInWindow(loc)

                resolvedStageEntry = resolveStageFor(root)
                val cardStage = if (spec.material == Material.CARD && !spec.lightTheme) {
                    resolvedStageEntry?.cardBmp?.takeIf { !it.isRecycled }
                } else null
                val stage = ownStage?.takeIf { !it.isRecycled } ?: cardStage ?: resolvedStageEntry?.bmp?.takeIf { !it.isRecycled }

                // Only dark-theme glass on an Activity's OWN decorView may sample Style.Ambient;
                // light-theme pills & Dialog windows NEVER steal stretched user photos from Style.Ambient!
                val ownActivityDecor = (context as? Activity)?.window?.decorView === root
                val winBg = if (!spec.lightTheme && ownActivityDecor) (context as? Activity)?.window?.decorView?.background else null
                val amb = (winBg as? Style.Ambient)?.image()?.takeIf { !it.isRecycled }
                val neutralFallback = if (spec.lightTheme) fallbackBitmap else darkFallbackBitmap
                val bmp = stage ?: amb ?: neutralFallback
                if (bmp.isRecycled) return false

                val cached = cachedBitmap
                val bs = if (cached === bmp && !cached.isRecycled && cachedBitmapShader != null) {
                    cachedBitmapShader!!
                } else {
                    BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                        filterMode = BitmapShader.FILTER_MODE_LINEAR
                    }.also {
                        cachedBitmap = bmp
                        cachedBitmapShader = it
                    }
                }
                if (stage != null && resolvedStageEntry != null) {
                    val refW = if (resolvedStageEntry.stageW > 0) resolvedStageEntry.stageW.toFloat() else root.width.toFloat()
                    val refH = if (resolvedStageEntry.stageH > 0) resolvedStageEntry.stageH.toFloat() else root.height.toFloat()
                    matrix.setScale(refW / max(1, bmp.width), refH / max(1, bmp.height))
                    matrix.postTranslate(resolvedStageEntry.originX - loc[0].toFloat(), resolvedStageEntry.originY - loc[1].toFloat())
                } else if (amb != null) {
                    matrix.set(Style.coverMatrix(bmp, root.width.toFloat(), root.height.toFloat()))
                    matrix.postTranslate(-loc[0].toFloat(), -loc[1].toFloat())
                } else {
                    matrix.reset()
                }
                bs.setLocalMatrix(matrix)
                if (bmp.isRecycled) return false
                rs.setInputShader("img", bs)
            }

            val refH = min(h, 64f * d)
            val unit = max(refH / DESIGN_HEIGHT, 0.2f)
            val hx = (w * 0.5f) / unit
            val hy = (h * 0.5f) / unit
            val radPx = if (spec.pill) min(w, h) * 0.5f else min(spec.radiusDp * d, min(w, h) * 0.5f)
            val radiusDu = radPx / unit
            val pc = pressSpring.x.coerceIn(0f, 1f)
            val dark = !spec.lightTheme
            val bevelDu = when (spec.material) {
                Material.CARD -> min(if (dark) 26f else 38f, min(hx, hy) * 0.48f)
                Material.CLEAR -> min(50f + 12f * pc, min(hx, hy) * 0.92f)
                Material.TINTED -> min(50f + 12f * pc, min(hx, hy) * 0.92f)
            }

            // Droplet geometry (GlassActionButton)
            val dropT = if (spec.hasDroplet) dropletSpring.x.coerceIn(0f, 1.06f) else 0f
            val bodyHx: Float
            val bodyXDu: Float
            val dropXDu: Float
            val dropRDu: Float
            val dropKDu: Float
            if (spec.hasDroplet && dropT > 0.002f) {
                val pullPx = h * (1f + DROPLET_GAP) * dropT
                bodyHx = max(hy, (w - pullPx) * 0.5f / unit)
                bodyXDu = -(pullPx * 0.5f) / unit
                dropXDu = (w * 0.5f - h * 0.5f) / unit
                dropRDu = (h * 0.5f) / unit
                dropKDu = (36f * (1f - dropT * 0.80f) + 6f) * (1f - (dropT - 0.86f).coerceAtLeast(0f) / 0.20f).coerceIn(0f, 1f)
            } else {
                bodyHx = hx
                bodyXDu = 0f
                dropXDu = 0f
                dropRDu = 0f
                dropKDu = 0f
            }

            val modeF = when (spec.material) {
                Material.CARD -> 0f
                Material.CLEAR -> 1f
                Material.TINTED -> 2f
            }

            val tr = Color.red(spec.tintColor) / 255f
            val tg = Color.green(spec.tintColor) / 255f
            val tb = Color.blue(spec.tintColor) / 255f
            // Keep light clear pills luminous & crisp instead of hollow/overly transparent
            val effectiveTintAlpha = when {
                spec.material == Material.CLEAR && spec.lightTheme ->
                    max(spec.tintAlpha, if (resolvedStageEntry != null) 0.24f else 0.44f)
                spec.material == Material.CLEAR && !spec.lightTheme ->
                    max(spec.tintAlpha, 0.28f)
                else -> spec.tintAlpha
            }
            val tintOrEdge = if (spec.material == Material.TINTED) spec.edgeClear else effectiveTintAlpha

            val sr = Color.red(spec.surfaceColor) / 255f
            val sg = Color.green(spec.surfaceColor) / 255f
            val sb = Color.blue(spec.surfaceColor) / 255f
            val hasPreBlurredCard = dark && spec.material == Material.CARD && resolvedStageEntry?.cardBmp?.let { !it.isRecycled } == true
            val frostSigmaPx = when {
                spec.material != Material.CARD -> 0f
                hasPreBlurredCard -> 0f
                dark -> 1.4f * d
                else -> 3.2f * d
            }

            // Exact engine.ts optics constants (light) & zero-dislocation dark optical glass
            val refractDu = when (spec.material) {
                Material.CARD -> if (dark) 12f else 32f
                Material.CLEAR -> if (dark) 22f else 34f
                Material.TINTED -> 0f
            }
            val disp = when (spec.material) {
                Material.CARD -> if (dark) 0.10f else 0.04f
                Material.CLEAR -> if (dark) 0.18f else 0.14f
                Material.TINTED -> 0f
            }
            val sat = when {
                spec.material == Material.TINTED -> 1.0f
                dark -> if (spec.material == Material.CARD) 1.08f else 1.12f
                else -> 1.14f
            }
            val bendCurve = when (spec.material) {
                Material.CARD -> if (dark) 2.2f else 12.0f
                else -> if (dark) 1.85f else 1.6f
            }

            val rimIntensity = when (spec.material) {
                Material.CARD -> if (dark) 0.56f else 0.28f
                Material.CLEAR -> if (dark) 0.72f else 0.58f
                Material.TINTED -> 0.55f
            }
            val fresnelIntensity = when (spec.material) {
                Material.CARD -> if (dark) 0.14f else 0.04f
                Material.CLEAR -> if (dark) 0.22f else 0.14f
                Material.TINTED -> 0.16f
            }
            val innerShading = when (spec.material) {
                Material.CARD -> if (dark) 0.032f else 0.052f
                Material.CLEAR -> if (dark) 0.065f else 0.105f
                Material.TINTED -> 0.10f
            }
            val caustic = when (spec.material) {
                Material.CARD -> if (dark) 0.045f else 0.04f
                Material.CLEAR -> if (dark) 0.095f else 0.085f
                Material.TINTED -> 0.08f
            }
            val topRefl = when (spec.material) {
                Material.CARD -> if (dark) 0.14f else 0.06f
                Material.CLEAR -> if (dark) 0.22f else 0.30f
                Material.TINTED -> 0.30f
            }

            // Exact engine.ts drop shadow parameters
            val shAmt = (0.12f * (0.62f + 0.38f * pc) * spec.shadowScale).coerceAtLeast(0f)
            val shSoft = 34f * (0.68f + 0.32f * pc) * (if (spec.material == Material.CARD) 1.25f else 1.0f)
            val shOffset = 20f * (0.58f + 0.42f * pc) * (if (spec.material == Material.CARD) 1.05f else 1.0f)
            val shFlush = if (spec.shadowFlush) 1f else 0f

            // Generous transparent shadow padding outside view bounds (clipped cleanly only at pad edges)
            val padX = if (shAmt > 0.001f) 22f * d else 2f * d
            val padT = if (shAmt > 0.001f) 14f * d else 2f * d
            val padB = if (shAmt > 0.001f) 34f * d else 2f * d
            drawRect.set(-padX, -padT, w + padX, h + padB)

            val glowXDu = (glowX - w * 0.5f) / unit
            val glowYDu = (glowY - h * 0.5f) / unit
            val glowRDu = max(48f, (h / unit) * glowReach * 1.15f)

            val lightXDu = (lightX - w * 0.5f) / unit
            val lightYDu = (lightY - h * 0.5f) / unit
            val lightRPx = (max(w, h) * 0.85f).coerceIn(36f * d, 180f * d)
            val lightRDu = lightRPx / unit
            val lightPeak = if (spec.lightTheme && spec.material != Material.TINTED) LIGHT_STRENGTH_LIGHT else LIGHT_STRENGTH_DARK
            val lightAmt = lightSpring.x.coerceIn(0f, 1.15f) * lightPeak

            rs.setFloatUniform("uBox", 0f, 0f, w, h)
            rs.setFloatUniform("uPad", padX, padT, padX, padB)
            rs.setFloatUniform("uGeom", min(radiusDu, min(bodyHx, hy)), bevelDu, unit, modeF)
            rs.setFloatUniform("uBody", bodyHx, hy, bodyXDu, d)
            rs.setFloatUniform("uDrop", dropXDu, dropRDu, dropKDu, if (spec.hasDroplet && dropT > 0.002f) 1f else 0f)
            rs.setFloatUniform("uTint", tr, tg, tb, tintOrEdge)
            rs.setFloatUniform("uSurface", sr, sg, sb, frostSigmaPx)
            rs.setFloatUniform("uOptics", refractDu, disp, sat, bendCurve)
            rs.setFloatUniform("uLighting", rimIntensity, fresnelIntensity, innerShading, caustic)
            rs.setFloatUniform("uTopAndDir", topRefl, lightMix, lightDirX, lightDirY)
            rs.setFloatUniform("uShadow", shAmt, shSoft, shOffset, shFlush)
            rs.setFloatUniform(
                "uBorder",
                spec.borderAlpha,
                (spec.borderWidthDp * d) / unit,
                spec.outlineAlpha,
                (0.6f * d) / unit,
            )
            rs.setFloatUniform("uGlow", glowXDu, glowYDu, glowRDu, glowAmt)
            rs.setFloatUniform("uLight", lightXDu, lightYDu, lightRDu, lightAmt)
            rs.setFloatUniform("uDarkMode", if (dark) 1f else 0f)

            paint.shader = rs
            canvas.drawRect(drawRect, paint)
            paint.shader = null
            return true
        }

        private fun drawFallback2D(canvas: Canvas, w: Float, h: Float) {
            val rad = if (spec.pill) min(w, h) * 0.5f else min(spec.radiusDp * d, min(w, h) * 0.5f)
            // Soft drop shadow
            if (spec.shadowScale > 0f) {
                shadowPaint.color = 0x16000000
                canvas.drawRoundRect(0f, 6f * d, w, h + 6f * d, rad, rad, shadowPaint)
            }
            paint.shader = null
            paint.style = Paint.Style.FILL
            val baseAlpha = when (spec.material) {
                Material.CARD -> 228
                Material.CLEAR -> 196
                Material.TINTED -> 255
            }
            paint.color = (baseAlpha shl 24) or (spec.tintColor and 0x00ffffff)
            if (spec.hasDroplet && dropletSpring.x > 0.02f) {
                val t = dropletSpring.x.coerceIn(0f, 1f)
                val pullPx = h * (1f + DROPLET_GAP) * t
                val bodyRight = max(h, w - pullPx)
                canvas.drawRoundRect(0f, 0f, bodyRight, h, rad, rad, paint)
                canvas.drawCircle(w - h * 0.5f, h * 0.5f, h * 0.5f, paint)
            } else {
                canvas.drawRoundRect(bodyRect, rad, rad, paint)
            }
            if (lightSpring.x > 0.01f) {
                val r = max(w, h) * 0.7f
                val a = (lightSpring.x.coerceIn(0f, 1f) * 70f).toInt()
                paint.shader = RadialGradient(
                    lightX, lightY, max(r, 1f),
                    intArrayOf((a shl 24) or 0x00ffffff, 0x00ffffff),
                    null, Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(bodyRect, rad, rad, paint)
                paint.shader = null
            }
        }
    }

    // ---- Ready-made light-theme component factories mirroring liquidglass.onemorethink.dev -----

    /** `GlassCard` (Hold verb) — white frosted glass, radial rim bend, ZERO flat border, soft twin shadow. */
    fun card(
        context: Context,
        radiusDp: Float = 28f,
        tintAlpha: Float = 0.72f,
        interactive: Boolean = false,
        pullable: Boolean = false,
    ): GlassView = GlassView(
        context,
        Spec(
            material = Material.CARD,
            radiusDp = radiusDp,
            surfaceColor = 0xfff3f3f6.toInt(),
            tintColor = 0xffffffff.toInt(),
            tintAlpha = tintAlpha,
            borderAlpha = 0f,
            outlineAlpha = 0f,
            interactive = interactive,
            pullable = pullable,
            shadowScale = 1.05f,
            shadowFlush = true,
            lightTheme = true,
        ),
    )

    /** `GlassButton` / `GlassButtonGroup` (Press / Share verb) — crystal-clear liquid glass with bevel refraction & floating shadow. */
    fun clearPill(
        context: Context,
        radiusDp: Float = 21f,
        pill: Boolean = true,
        tintAlpha: Float = 0.08f,
        pullable: Boolean = true,
    ): GlassView = GlassView(
        context,
        Spec(
            material = Material.CLEAR,
            radiusDp = radiusDp,
            pill = pill,
            surfaceColor = 0xfff3f3f6.toInt(),
            tintColor = 0xffffffff.toInt(),
            tintAlpha = tintAlpha,
            borderAlpha = 0f,
            outlineAlpha = 0f,
            interactive = true,
            pullable = pullable,
            shadowScale = 1.15f,
            shadowFlush = false,
            lightTheme = true,
        ),
    )

    /** `GlassActionButton` (Merge verb) — tinted liquid glass pill + floating circular droplet with real SDF fusion & twin shadow. */
    fun actionButton(
        context: Context,
        tintColor: Int = 0xff171717.toInt(),
        pullable: Boolean = true,
    ): GlassView = GlassView(
        context,
        Spec(
            material = Material.TINTED,
            pill = true,
            surfaceColor = 0xfff7f7f9.toInt(),
            tintColor = tintColor,
            edgeClear = 0.20f,
            borderAlpha = 0f,
            outlineAlpha = 0f,
            interactive = true,
            pullable = pullable,
            hasDroplet = true,
            shadowScale = 1.25f,
            shadowFlush = false,
            lightTheme = true,
        ),
    )

    /** Tinted pill button without droplet (used for sheet primary CTAs & GlassDialog confirm buttons). */
    fun tintedPill(
        context: Context,
        tintColor: Int = 0xff171717.toInt(),
        pullable: Boolean = false,
    ): GlassView = GlassView(
        context,
        Spec(
            material = Material.TINTED,
            pill = true,
            surfaceColor = 0xfff5f5f7.toInt(),
            tintColor = tintColor,
            edgeClear = 0.20f,
            borderAlpha = 0f,
            outlineAlpha = 0f,
            interactive = true,
            pullable = pullable,
            hasDroplet = false,
            shadowScale = 1.15f,
            shadowFlush = false,
            lightTheme = true,
        ),
    )

    /** Dark-studio frosted `GlassCard` (for photo/darkroom surfaces — zero flat border, bevel-only optical refraction). */
    fun darkCard(
        context: Context,
        radiusDp: Float = 32f,
        tintAlpha: Float = 0.42f,
        interactive: Boolean = false,
    ): GlassView = GlassView(
        context,
        Spec(
            material = Material.CARD,
            radiusDp = radiusDp,
            pill = false,
            surfaceColor = 0xff050506.toInt(),
            tintColor = 0xff0a0c11.toInt(),
            tintAlpha = tintAlpha,
            borderAlpha = 0f,
            outlineAlpha = 0f,
            interactive = interactive,
            pullable = false,
            shadowScale = 1.15f,
            shadowFlush = true,
            lightTheme = false,
        ),
    )

    /** Dark-studio clear `GlassButton` / `GlassPill` with live photo refraction, specular meniscus & gel pull (zero flat border). */
    fun darkClearPill(
        context: Context,
        radiusDp: Float = 20f,
        pill: Boolean = true,
        tintAlpha: Float = 0.24f,
        pullable: Boolean = true,
        interactive: Boolean = true,
    ): GlassView = GlassView(
        context,
        Spec(
            material = Material.CLEAR,
            radiusDp = radiusDp,
            pill = pill,
            surfaceColor = 0xff050506.toInt(),
            tintColor = 0xff0c0e14.toInt(),
            tintAlpha = tintAlpha,
            borderAlpha = 0f,
            outlineAlpha = 0f,
            interactive = interactive,
            pullable = pullable,
            shadowScale = 0.95f,
            shadowFlush = false,
            lightTheme = false,
        ),
    )

    /** Dark-studio luminous primary CTA pill (`GlassButton` tinted variant). */
    fun darkTintedPill(
        context: Context,
        tintColor: Int = 0xffece8df.toInt(),
        pullable: Boolean = true,
    ): GlassView = GlassView(
        context,
        Spec(
            material = Material.TINTED,
            pill = true,
            surfaceColor = 0xff050506.toInt(),
            tintColor = tintColor,
            edgeClear = 0.24f,
            borderAlpha = 0f,
            outlineAlpha = 0f,
            interactive = true,
            pullable = pullable,
            hasDroplet = false,
            shadowScale = 1.10f,
            shadowFlush = false,
            lightTheme = false,
        ),
    )

    // ---- Shared Gallery-White Architectural Stage Renderer (styles.css :root) -----------------

    /**
     * Renders the gallery-white Liquid Glass studio canvas (`#FBFBFC -> #ECECF1` + pastel ambient
     * washes + `--rail`/`--node` architectural grid) so clear glass controls visibly bend lines.
     */
    fun renderGalleryStage(vw: Int, vh: Int, d: Float, hues: IntArray): Bitmap {
        val bw = (vw / 2).coerceIn(360, 720)
        val bh = (vh / 2).coerceIn(640, 1440)
        val s = bw.toFloat() / max(1, vw)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        p.shader = LinearGradient(
            0f, 0f, 0f, bh.toFloat(),
            intArrayOf(0xfffbfbfc.toInt(), 0xfff3f3f6.toInt(), 0xffececf1.toInt()),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), p)

        val pools = arrayOf(
            floatArrayOf(0.84f, 0.08f, 0.44f, 0.42f),
            floatArrayOf(0.14f, 0.24f, 0.52f, 0.34f),
            floatArrayOf(0.82f, 0.48f, 0.48f, 0.32f),
        )
        for (i in pools.indices) {
            val col = hues[i % hues.size]
            val cx = pools[i][0] * bw
            val cy = pools[i][1] * bh
            val rad = pools[i][2] * bw
            val alpha = (pools[i][3] * 255f).toInt().coerceIn(0, 255)
            p.shader = RadialGradient(
                cx, cy, rad,
                intArrayOf((alpha shl 24) or (col and 0x00ffffff), col and 0x00ffffff),
                null, Shader.TileMode.CLAMP,
            )
            c.drawCircle(cx, cy, rad, p)
        }
        p.shader = null

        val step = 28f * d * s
        val railP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x130a1428
            strokeWidth = max(1f, 0.75f * d * s)
        }
        val nodeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x260a1428
            style = Paint.Style.FILL
        }
        var x = step * 0.5f
        while (x < bw) {
            c.drawLine(x, 0f, x, bh.toFloat(), railP)
            x += step
        }
        var y = step * 0.5f
        while (y < bh) {
            c.drawLine(0f, y, bw.toFloat(), y, railP)
            y += step
        }
        val rNode = max(1.1f, 1.35f * d * s)
        var nx = step * 0.5f
        while (nx < bw) {
            var ny = step * 0.5f
            while (ny < bh) {
                c.drawCircle(nx, ny, rNode, nodeP)
                ny += step * 2f
            }
            nx += step * 2f
        }
        return bmp
    }

    // ---- GlassTabs (Travel verb — spring-gliding liquid glass lens) ----------------------------

    /**
     * Port of `GlassTabs` (`liquidglass.onemorethink.dev`): a segmented pill track whose active
     * selection travels as a glossy floating liquid-glass lens with spring physics (`omega=14, zeta=0.75`).
     */
    class LiquidTabs(
        context: Context,
        private val labels: List<String>,
        initialIndex: Int,
        private val onPick: (Int) -> Unit,
    ) : View(context) {
        private val d = resources.displayMetrics.density
        private var chosen = initialIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
        private val slideSpring = Spring(chosen.toFloat(), 0f)
        private val pressSpring = Spring(0f, 0f)
        private var animating = false
        private var lastFrameNs = 0L
        private var held = false

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x120a1428 }
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lensPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * d }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 13f * resources.displayMetrics.scaledDensity
        }
        private val boldFace = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        private val regFace = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        private val rect = RectF()
        private val lensRect = RectF()

        private val frameCb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isAttachedToWindow || !animating) {
                    animating = false
                    return
                }
                val dt = if (lastFrameNs == 0L) 1f / 120f else ((frameTimeNanos - lastFrameNs) * 1e-9f).coerceIn(0.001f, 0.04f)
                lastFrameNs = frameTimeNanos
                var moving = false
                if (slideSpring.step(chosen.toFloat(), 14.5f, 0.74f, dt)) moving = true
                if (pressSpring.step(if (held) 1f else 0f, 16f, 0.62f, dt)) moving = true
                invalidate()
                if (moving) Choreographer.getInstance().postFrameCallback(this) else animating = false
            }
        }

        private fun wake() {
            if (!animating) {
                animating = true
                lastFrameNs = 0L
                Choreographer.getInstance().postFrameCallback(frameCb)
            }
        }

        fun setSelected(index: Int, animate: Boolean = true) {
            val clamped = index.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
            if (clamped == chosen) return
            chosen = clamped
            if (!animate) {
                slideSpring.x = clamped.toFloat()
                slideSpring.v = 0f
                invalidate()
            } else {
                wake()
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
                MeasureSpec.getSize(heightMeasureSpec)
            } else {
                (40f * d).toInt()
            }
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h)
        }

        override fun onDetachedFromWindow() {
            if (animating) {
                Choreographer.getInstance().removeFrameCallback(frameCb)
                animating = false
            }
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val n = labels.size
            if (n == 0 || width <= 2 || height <= 2) return
            val w = width.toFloat()
            val h = height.toFloat()
            val rad = h * 0.5f

            // Track pill
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, rad, rad, trackPaint)

            // Sliding liquid-glass lens (with velocity-coupled stretch + press swell)
            val pad = 3f * d
            val cellW = (w - pad * 2f) / n
            val velStretch = (abs(slideSpring.v) * 0.018f).coerceAtMost(0.14f)
            val pressGrow = pressSpring.x.coerceIn(0f, 1f) * 1.4f * d
            val lx = pad + slideSpring.x * cellW
            val extraW = cellW * velStretch
            lensRect.set(
                (lx - extraW * 0.5f - pressGrow).coerceAtLeast(pad * 0.5f),
                (pad - pressGrow * 0.4f).coerceAtLeast(1f * d),
                (lx + cellW + extraW * 0.5f + pressGrow).coerceAtMost(w - pad * 0.5f),
                (h - pad + pressGrow * 0.4f).coerceAtMost(h - 1f * d),
            )
            val lRad = lensRect.height() * 0.5f

            // Soft floating shadow beneath the travelling glass lens
            shadowPaint.color = 0x1c000000
            canvas.drawRoundRect(lensRect.left, lensRect.top + 2.5f * d, lensRect.right, lensRect.bottom + 2.5f * d, lRad, lRad, shadowPaint)
            shadowPaint.color = 0x0e000000
            canvas.drawRoundRect(lensRect.left - 1f * d, lensRect.top + 5f * d, lensRect.right + 1f * d, lensRect.bottom + 5f * d, lRad, lRad, shadowPaint)

            // Glossy luminous white liquid-glass dome fill + top specular bevel
            lensPaint.shader = LinearGradient(
                0f, lensRect.top, 0f, lensRect.bottom,
                intArrayOf(0xffffffff.toInt(), 0xf6f6f7fa.toInt(), 0xffffffff.toInt()),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(lensRect, lRad, lRad, lensPaint)
            lensPaint.shader = null

            // Specular rim catchlight + subtle warm bottom caustic
            rimPaint.shader = LinearGradient(
                0f, lensRect.top, 0f, lensRect.bottom,
                intArrayOf(0xffffffff.toInt(), 0x10000000, 0x33fff3e6),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(lensRect, lRad, lRad, rimPaint)
            rimPaint.shader = null

            // Tab labels
            val baseY = h * 0.5f - (textPaint.ascent() + textPaint.descent()) * 0.5f
            for (i in 0 until n) {
                val dist = abs(slideSpring.x - i).coerceIn(0f, 1f)
                textPaint.typeface = if (dist < 0.45f) boldFace else regFace
                textPaint.color = blendColor(0xff0b0b0c.toInt(), 0xff6e6e75.toInt(), dist)
                canvas.drawText(labels[i], pad + (i + 0.5f) * cellW, baseY, textPaint)
            }
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (labels.isEmpty() || width <= 0) return false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    held = true
                    wake()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val idx = ((ev.x / width) * labels.size).toInt().coerceIn(0, labels.lastIndex)
                    if (idx != chosen) {
                        chosen = idx
                        Haptics.tick(this)
                        wake()
                        onPick(chosen)
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    held = false
                    val idx = ((ev.x / width) * labels.size).toInt().coerceIn(0, labels.lastIndex)
                    if (idx != chosen) {
                        chosen = idx
                        Haptics.tick(this)
                        onPick(chosen)
                    }
                    wake()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    held = false
                    wake()
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }
    }

    // ---- Switch (Flip verb — liquid glass toggle with stretching lens thumb) -------------------

    class LiquidSwitch(
        context: Context,
        initialChecked: Boolean,
        private val onToggle: (Boolean) -> Unit,
    ) : View(context) {
        private val d = resources.displayMetrics.density
        var checked: Boolean = initialChecked
            private set
        private val posSpring = Spring(if (initialChecked) 1f else 0f, 0f)
        private val pressSpring = Spring(0f, 0f)
        private var held = false
        private var animating = false
        private var lastFrameNs = 0L

        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * d }
        private val r = RectF()

        private val frameCb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isAttachedToWindow || !animating) { animating = false; return }
                val dt = if (lastFrameNs == 0L) 1f / 120f else ((frameTimeNanos - lastFrameNs) * 1e-9f).coerceIn(0.001f, 0.04f)
                lastFrameNs = frameTimeNanos
                var moving = false
                if (posSpring.step(if (checked) 1f else 0f, 16f, 0.72f, dt)) moving = true
                if (pressSpring.step(if (held) 1f else 0f, 18f, 0.65f, dt)) moving = true
                invalidate()
                if (moving) Choreographer.getInstance().postFrameCallback(this) else animating = false
            }
        }

        private fun wake() {
            if (!animating) {
                animating = true
                lastFrameNs = 0L
                Choreographer.getInstance().postFrameCallback(frameCb)
            }
        }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((50f * d).toInt(), (30f * d).toInt())

        override fun onDetachedFromWindow() {
            if (animating) { Choreographer.getInstance().removeFrameCallback(frameCb); animating = false }
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val rad = h * 0.5f
            val t = posSpring.x.coerceIn(0f, 1f)
            val pr = pressSpring.x.coerceIn(0f, 1f)

            // Track pill: neutral studio grey -> obsidian #171717
            p.color = blendColor(0xffd8d8df.toInt(), 0xff171717.toInt(), t)
            r.set(0f, 0f, w, h)
            canvas.drawRoundRect(r, rad, rad, p)

            // Stretching liquid-glass thumb (widens on press like controls/Switch.tsx!)
            val pad = 3f * d
            val thumbH = h - pad * 2f
            val thumbW = thumbH + (6f * d) * pr
            val travel = w - pad * 2f - thumbW
            val left = pad + travel * t
            r.set(left, pad, left + thumbW, pad + thumbH)
            val tr = thumbH * 0.5f

            // Floating shadow
            p.color = 0x26000000
            canvas.drawRoundRect(r.left, r.top + 2f * d, r.right, r.bottom + 2f * d, tr, tr, p)

            // Morph from crisp white knob to clearer glass lens while pressed
            p.color = if (pr > 0.1f) blendColor(0xffffffff.toInt(), 0xe6f8f9fc.toInt(), pr) else 0xffffffff.toInt()
            canvas.drawRoundRect(r, tr, tr, p)

            rimP.color = 0x55ffffff
            canvas.drawRoundRect(r, tr, tr, rimP)
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { held = true; wake(); return true }
                MotionEvent.ACTION_UP -> {
                    held = false
                    checked = !checked
                    Haptics.tick(this)
                    wake()
                    onToggle(checked)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> { held = false; wake(); return true }
            }
            return super.onTouchEvent(ev)
        }
    }

    // ---- RangeSlider (Slide verb — thumb morphs into clear refractive liquid-glass lens!) -----

    class LiquidSlider(
        context: Context,
        private val label: String,
        private val min: Float,
        private val max: Float,
        initialValue: Float,
        private val format: (Float) -> String = { "${(it * 100f).toInt()}%" },
        private val onChange: (Float) -> Unit,
    ) : View(context) {
        private val d = resources.displayMetrics.density
        private var value = initialValue.coerceIn(min, max)
        private val pressSpring = Spring(0f, 0f)
        private var held = false
        private var animating = false
        private var lastFrameNs = 0L

        /** When > 0 the value snaps to multiples of it (and the track shows a tick at each). */
        var step = 0f

        /** Shows [v] without calling back (another source set it). */
        fun setValue(v: Float) {
            val c = v.coerceIn(min, max)
            if (c != value) { value = c; invalidate() }
        }

        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.1f * d }
        private val r = RectF()
        private val regFace = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        private val monoFace = android.graphics.Typeface.MONOSPACE

        private val frameCb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isAttachedToWindow || !animating) { animating = false; return }
                val dt = if (lastFrameNs == 0L) 1f / 120f else ((frameTimeNanos - lastFrameNs) * 1e-9f).coerceIn(0.001f, 0.04f)
                lastFrameNs = frameTimeNanos
                val moving = pressSpring.step(if (held) 1f else 0f, PRESS_OMEGA, PRESS_ZETA, dt)
                invalidate()
                if (moving) Choreographer.getInstance().postFrameCallback(this) else animating = false
            }
        }

        private fun wake() {
            if (!animating) {
                animating = true
                lastFrameNs = 0L
                Choreographer.getInstance().postFrameCallback(frameCb)
            }
        }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (50f * d).toInt())

        override fun onDetachedFromWindow() {
            if (animating) { Choreographer.getInstance().removeFrameCallback(frameCb); animating = false }
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val pad = 16f * d
            p.textSize = 12f * resources.displayMetrics.scaledDensity
            p.typeface = regFace
            p.color = 0xff5a5a62.toInt()
            p.textAlign = Paint.Align.LEFT
            canvas.drawText(label, 4f * d, 14f * d, p)

            p.typeface = monoFace
            p.color = 0xff0b0b0c.toInt()
            p.textAlign = Paint.Align.RIGHT
            canvas.drawText(format(value), width - 4f * d, 14f * d, p)

            val cy = 33f * d
            val x0 = pad
            val x1 = width - pad
            if (x1 <= x0) return
            val frac = ((value - min) / (max - min)).coerceIn(0f, 1f)
            val at = x0 + (x1 - x0) * frac
            val trackH = 5f * d

            // Track background
            p.color = 0x1a0a1428
            canvas.drawRoundRect(x0, cy - trackH * 0.5f, x1, cy + trackH * 0.5f, trackH * 0.5f, trackH * 0.5f, p)
            // a small dot at each step under the track
            if (step > 0f) {
                p.color = 0x330a1428
                val n = ((max - min) / step).roundToIntSafe()
                for (k in 0..n) {
                    val tx = x0 + (x1 - x0) * k / n.coerceAtLeast(1)
                    canvas.drawCircle(tx, cy + trackH * 0.5f + 5f * d, 1.4f * d, p)
                }
            }

            // Active fill from 0 (or min)
            val zeroFrac = ((0f.coerceIn(min, max) - min) / (max - min)).coerceIn(0f, 1f)
            val zeroX = x0 + (x1 - x0) * zeroFrac
            p.color = 0xff171717.toInt()
            canvas.drawRoundRect(min(zeroX, at), cy - trackH * 0.5f, max(zeroX, at), cy + trackH * 0.5f, trackH * 0.5f, trackH * 0.5f, p)

            // Morphing liquid-glass lens thumb (rest: 22x18 pill -> pressed: 36x24 clear refractive lens!)
            val pr = pressSpring.x.coerceIn(-0.1f, 1.15f)
            val tw = (22f + 14f * pr) * d
            val th = (18f + 6f * pr) * d
            val tr = th * 0.5f
            r.set(at - tw * 0.5f, cy - th * 0.5f, at + tw * 0.5f, cy + th * 0.5f)

            // Twin soft shadow under lens
            p.color = (0x24 + (0x14 * pr.coerceIn(0f, 1f)).toInt() shl 24)
            canvas.drawRoundRect(r.left, r.top + (2.5f + 2f * pr.coerceIn(0f, 1f)) * d, r.right, r.bottom + (2.5f + 2f * pr.coerceIn(0f, 1f)) * d, tr, tr, p)

            // Clear glass body when pressed, luminous pearl white at rest
            val clearA = (255 - (105 * pr.coerceIn(0f, 1f)).toInt()).coerceIn(130, 255)
            p.shader = LinearGradient(
                0f, r.top, 0f, r.bottom,
                intArrayOf((clearA shl 24) or 0xffffff, ((clearA - 18).coerceAtLeast(110) shl 24) or 0xf2f4f8, (clearA shl 24) or 0xffffff),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(r, tr, tr, p)
            p.shader = null

            // Specular rim & warm caustic when lifted as a lens
            rimP.shader = LinearGradient(
                0f, r.top, 0f, r.bottom,
                intArrayOf(0xffffffff.toInt(), 0x220a1428, 0x66ffe8d2),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(r, tr, tr, rimP)
            rimP.shader = null
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    held = true
                    wake()
                    updateFromX(e.x)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    updateFromX(e.x)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (e.actionMasked == MotionEvent.ACTION_UP) updateFromX(e.x)
                    held = false
                    wake()
                    return true
                }
            }
            return true
        }

        private fun updateFromX(x: Float) {
            val pad = 16f * d
            val span = (width - 2f * pad).coerceAtLeast(1f)
            val t = ((x - pad) / span).coerceIn(0f, 1f)
            var v = min + (max - min) * t
            if (min < 0f && max > 0f && abs(v) < (max - min) * 0.018f) v = 0f
            if (step > 0f) v = (Math.round(v / step) * step).coerceIn(min, max)
            if (v != value) {
                value = v
                invalidate()
                onChange(v)
            }
        }
    }

    // ---- GlassDialog (Rise verb — Apple HIG liquid-glass alert & input dialog) -----------------

    /**
     * Port of `GlassDialog` (`liquidglass.onemorethink.dev`): floating frosted white card modal
     * following Apple HIG Alert grammar (Cancel on left, primary or destructive action on right).
     */
    fun showAlertDialog(
        context: Context,
        title: String,
        message: String? = null,
        confirmLabel: String,
        cancelLabel: String = "取消",
        destructive: Boolean = false,
        inputHint: String? = null,
        inputInitial: String = "",
        onCancel: (() -> Unit)? = null,
        onConfirm: (inputText: String) -> Unit,
    ) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()

        val dialog = android.app.Dialog(context)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)

        var edit: android.widget.EditText? = null
        val content = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(dp(22f), dp(22f), dp(22f), dp(18f))

            addView(android.widget.TextView(context).apply {
                text = title
                textSize = 17.5f
                typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                setTextColor(0xff0b0b0c.toInt())
            })
            if (!message.isNullOrBlank()) {
                addView(android.widget.TextView(context).apply {
                    text = message
                    textSize = 13.5f
                    setTextColor(0xff5a5a62.toInt())
                    setLineSpacing(dp(2f).toFloat(), 1f)
                }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
            }
            if (inputHint != null) {
                edit = android.widget.EditText(context).apply {
                    setText(inputInitial)
                    hint = inputHint
                    setTextColor(0xff0b0b0c.toInt())
                    setHintTextColor(0xff8e8e93.toInt())
                    textSize = 15f
                    isSingleLine = true
                    setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(0x0d0a1428)
                        cornerRadius = 14f * d
                        setStroke(max(1, dp(1f)), 0x1a0a1428)
                    }
                    setSelection(text.length)
                }
                addView(edit, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f) })
            }

            // Footer: Cancel on left, main/destructive action on right (Apple HIG order)
            val footer = android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                clipChildren = false; clipToPadding = false
                val cancelBtn = clearPill(context, pill = true, tintAlpha = 0.10f, pullable = false).apply {
                    isClickable = true
                    addView(android.widget.TextView(context).apply {
                        text = cancelLabel; textSize = 14.5f
                        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                        setTextColor(0xff27272a.toInt()); gravity = android.view.Gravity.CENTER
                    }, FrameLayout.LayoutParams(-1, -1))
                    setOnClickListener { Haptics.tick(this); dialog.dismiss(); onCancel?.invoke() }
                }
                val confirmBtn = tintedPill(context, if (destructive) 0xffdc2626.toInt() else 0xff171717.toInt()).apply {
                    isClickable = true
                    addView(android.widget.TextView(context).apply {
                        text = confirmLabel; textSize = 14.5f
                        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                        setTextColor(0xffffffff.toInt()); gravity = android.view.Gravity.CENTER
                    }, FrameLayout.LayoutParams(-1, -1))
                    setOnClickListener {
                        Haptics.confirm(this)
                        val txt = edit?.text?.toString().orEmpty()
                        dialog.dismiss()
                        onConfirm(txt)
                    }
                }
                addView(cancelBtn, android.widget.LinearLayout.LayoutParams(0, dp(44f), 1f))
                addView(confirmBtn, android.widget.LinearLayout.LayoutParams(0, dp(44f), 1f).apply { marginStart = dp(10f) })
            }
            addView(footer, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20f) })
        }

        val cardView = card(context, radiusDp = 28f, tintAlpha = 0.90f, interactive = false).apply {
            isClickable = true
            addView(content, FrameLayout.LayoutParams(-1, -2))
        }

        val root = FrameLayout(context).apply {
            clipChildren = false; clipToPadding = false
            setBackgroundColor(0x4a0b0b0c)
            isClickable = true
            setOnClickListener { dialog.dismiss() }
            val lp = FrameLayout.LayoutParams(min(dp(332f), (context.resources.displayMetrics.widthPixels * 0.86f).toInt()), -2, android.view.Gravity.CENTER)
            addView(cardView, lp)
        }

        dialog.setContentView(root)
        dialog.window?.apply {
            setDecorFitsSystemWindows(false)
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
            setDimAmount(0f)
        }
        cardView.scaleX = 0.92f; cardView.scaleY = 0.92f; cardView.alpha = 0f
        dialog.show()
        cardView.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240L)
            .setInterpolator(android.view.animation.PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)).start()
    }

    private fun blendColor(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val aa = ((a ushr 24) + (((b ushr 24) - (a ushr 24)) * f)).toInt()
        val ar = (((a ushr 16) and 255) + ((((b ushr 16) and 255) - ((a ushr 16) and 255)) * f)).toInt()
        val ag = (((a ushr 8) and 255) + ((((b ushr 8) and 255) - ((a ushr 8) and 255)) * f)).toInt()
        val ab = ((a and 255) + (((b and 255) - (a and 255)) * f)).toInt()
        return (aa shl 24) or (ar shl 16) or (ag shl 8) or ab
    }
}

private fun Float.roundToIntSafe(): Int = Math.round(this)
