package org.photoall.film.archive

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import org.photoall.film.ui.CartridgeSprites
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Swiss Obsidian background with subtle darkroom ambient light pools + 32dp optical grid (refracted by Liquid Glass). */
class DarkroomGridDrawable(private val density: Float) : Drawable() {
    private val linePaint = Paint().apply {
        color = 0x08ffffff
        strokeWidth = max(0.5f, 0.5f * density)
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val b = bounds
        val wf = b.width().toFloat().coerceAtLeast(1f)
        val hf = b.height().toFloat().coerceAtLeast(1f)
        canvas.drawColor(ArchiveTheme.BG_OBSIDIAN)

        // Subtle warm safelight & tungsten optical light pools for AGSL Liquid Glass refraction
        glowPaint.shader = RadialGradient(
            wf * 0.14f, hf * 0.12f, wf * 0.72f,
            intArrayOf(0x1ce6a82e, 0x00e6a82e), null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(b, glowPaint)
        glowPaint.shader = RadialGradient(
            wf * 0.88f, hf * 0.54f, wf * 0.68f,
            intArrayOf(0x18e84a27, 0x00e84a27), null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(b, glowPaint)
        glowPaint.shader = RadialGradient(
            wf * 0.25f, hf * 0.86f, wf * 0.65f,
            intArrayOf(0x1235c2b0, 0x0035c2b0), null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(b, glowPaint)
        glowPaint.shader = null

        val step = 32f * density
        var x = b.left.toFloat()
        while (x <= b.right) {
            canvas.drawLine(x, b.top.toFloat(), x, b.bottom.toFloat(), linePaint)
            x += step
        }
        var y = b.top.toFloat()
        while (y <= b.bottom) {
            canvas.drawLine(b.left.toFloat(), y, b.right.toFloat(), y, linePaint)
            y += step
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}

/**
 * Reusable 3D PBR film canister view backed by CartridgeSprites (offscreen Three.js WebGL),
 * with optional accent glow and tilt angle.
 */
class ArchiveCanisterView(
    context: Context,
    private val spriteKey: String,
    private val yaw: Float = 0.28f,
    private val leaderRatio: Float = 0.56f, // leader mm / 25
    private val glowColor: Int = 0,
    private val glowAlpha: Float = 0.22f,
    private val tiltDeg: Float = 0f,
    private val castShadow: Float = 0.7f,
) : View(context) {
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cachedGlowShader: RadialGradient? = null
    private var cachedGlowW = -1f
    private var cachedGlowH = -1f
    private var cachedGlowPhase = Float.NaN
    private var spriteReadyAt = 0L
    private var waitedCold = false
    var breathPhase: Float = 0f
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val wf = width.toFloat(); val hf = height.toFloat()
        if (wf <= 2f || hf <= 2f) return
        if (glowColor != 0) {
            val r = min(wf, hf) * (0.48f + 0.04f * breathPhase)
            if (cachedGlowShader == null || cachedGlowW != wf || cachedGlowH != hf || cachedGlowPhase != breathPhase) {
                val a = glowAlpha + 0.08f * breathPhase
                cachedGlowShader = RadialGradient(
                    wf * 0.5f, hf * 0.52f, max(1f, r),
                    intArrayOf(ArchiveTheme.withAlpha(glowColor, a), Color.TRANSPARENT),
                    floatArrayOf(0f, 1f), Shader.TileMode.CLAMP,
                )
                cachedGlowW = wf
                cachedGlowH = hf
                cachedGlowPhase = breathPhase
            }
            glowPaint.shader = cachedGlowShader
            canvas.drawCircle(wf * 0.5f, hf * 0.52f, r, glowPaint)
            glowPaint.shader = null
        }
        canvas.save()
        if (tiltDeg != 0f) canvas.rotate(tiltDeg, wf * 0.5f, hf * 0.5f)
        val cartH = min(hf * 0.86f, wf / 0.76f)
        val cx = wf * 0.43f
        val baseY = hf * 0.5f + cartH * 0.48f
        CartridgeSprites.ensureDir(context)
        val px = CartridgeSprites.pixels(cartH * 1.2f)
        val bmp = CartridgeSprites.get(spriteKey, px, yaw, leaderRatio * 25f, onReady = {
            if (waitedCold && spriteReadyAt == 0L) spriteReadyAt = android.os.SystemClock.uptimeMillis()
            invalidate()
        }, urgent = true)
        if (bmp != null) {
            val alpha = if (waitedCold && spriteReadyAt > 0L) {
                val t = ((android.os.SystemClock.uptimeMillis() - spriteReadyAt) / 160f).coerceIn(0f, 1f)
                if (t < 1f) postInvalidateOnAnimation()
                (t * 255f).roundToInt()
            } else 255
            CartridgeSprites.drawPicture(canvas, bmp, cx, baseY, cartH, shadow = castShadow, alpha = alpha)
        } else {
            // Cold first-ever render: hold clean glow instead of flashing low-res flat vector canister.
            waitedCold = true
        }
        canvas.restore()
    }
}

/**
 * Unified interactive line chart for the dossier page (characteristic H&D curves,
 * spectral sensitivity, dye density). Mirrors iOS `PADossierLineChart`.
 */
data class DossierChartSeries(
    val name: String,
    val color: Int,
    val values: FloatArray,
    val dashed: Boolean = false,
)

class DossierLineChartView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density

    var series: List<DossierChartSeries> = emptyList()
        private set
    var rainbow: Boolean = false
        private set
    var normalize: Boolean = true
        private set
    var readoutX: (Int) -> String = { "" }
        private set
    var onScrubChange: (Int?) -> Unit = {}

    var progress: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    private var scrubIndex: Int? = null
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x10ffffff; strokeWidth = 0.65f * d }
    private val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1fffffff; strokeWidth = 0.8f * d; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(2f * d, 3f * d), 0f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xb3f4efe6.toInt(); style = Paint.Style.STROKE; strokeWidth = 1f * d
        pathEffect = DashPathEffect(floatArrayOf(3f * d, 3f * d), 0f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rainbowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val fillPath = Path()
    private val rect = RectF()
    private var rainbowShader: Shader? = null

    val sampleCount: Int get() = series.maxOfOrNull { it.values.size } ?: 0
    val peakValue: Float get() = max(0.001f, series.flatMap { it.values.asList() }.maxOrNull() ?: 1f)
    val yTopValue: Float get() = if (normalize) peakValue else max(0.5f, kotlin.math.ceil(peakValue * 2f) / 2f)

    fun setChartData(
        series: List<DossierChartSeries>,
        rainbow: Boolean,
        normalize: Boolean,
        readoutX: (Int) -> String,
    ) {
        this.series = series
        this.rainbow = rainbow
        this.normalize = normalize
        this.readoutX = readoutX
        this.scrubIndex = null
        onScrubChange(null)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val pad = 6f * d
        val cols = intArrayOf(
            0xff5b2cff.toInt(), 0xff2674ff.toInt(), 0xff16d4b8.toInt(), 0xff4be356.toInt(),
            0xfff5d21f.toInt(), 0xfff24429.toInt(), 0xff7a111a.toInt(),
        )
        rainbowShader = LinearGradient(pad, 0f, max(pad + 1f, w - pad), 0f, cols, null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val wf = width.toFloat(); val hf = height.toFloat()
        if (wf <= 4f || hf <= 4f) return
        val pad = 6f * d
        val w = max(1f, wf - pad * 2f)
        val h = max(pad + 1f, hf - (if (rainbow) 14f else 8f) * d)

        for (g in 0..4) {
            val y = pad + g / 4f * (h - pad)
            canvas.drawLine(pad, y, pad + w, y, gridPaint)
        }
        if (!normalize) {
            val mx = pad + w * 0.5f
            canvas.drawLine(mx, pad, mx, h, midPaint)
        }

        val yTop = yTopValue
        fun px(i: Int, n: Int) = pad + i.toFloat() / max(1, n - 1).toFloat() * w
        fun py(v: Float) = pad + (h - pad) * (1f - (v / yTop).coerceIn(0f, 1f))

        for (s in series) {
            val n = s.values.size
            if (n <= 1) continue
            val limit = max(1, ((n - 1) * progress).roundToInt()).coerceAtMost(n - 1)
            path.reset(); fillPath.reset()
            for (i in 0..limit) {
                val x = px(i, n)
                val y = py(s.values[i])
                if (i == 0) {
                    path.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    path.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(px(limit, n), h)
            fillPath.close()
            if (normalize) {
                fillPaint.color = ArchiveTheme.withAlpha(s.color, 0.10f)
                canvas.drawPath(fillPath, fillPaint)
            }
            linePaint.color = s.color
            linePaint.strokeWidth = (if (s.dashed) 1.4f else 2f) * d
            linePaint.pathEffect = if (s.dashed) DashPathEffect(floatArrayOf(4f * d, 3f * d), 0f) else null
            canvas.drawPath(path, linePaint)
        }
        linePaint.pathEffect = null

        val idx = scrubIndex
        val total = sampleCount
        if (idx != null && idx in 0 until total) {
            val cx = px(idx, total)
            canvas.drawLine(cx, 2f * d, cx, h, cursorPaint)
            for (s in series) {
                if (idx < s.values.size) {
                    val qx = px(idx, s.values.size)
                    val qy = py(s.values[idx])
                    dotPaint.color = s.color
                    canvas.drawCircle(qx, qy, 3.5f * d, dotPaint)
                }
            }
        }

        if (rainbow) {
            rainbowPaint.shader = rainbowShader
            rainbowPaint.alpha = 217
            rect.set(pad, hf - 5f * d, wf - pad, hf - 2f * d)
            canvas.drawRoundRect(rect, 1.5f * d, 1.5f * d, rainbowPaint)
            rainbowPaint.alpha = 255
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val total = sampleCount
        if (total <= 1) return false
        val pad = 6f * d
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val u = ((event.x - pad) / max(1f, width - pad * 2f)).coerceIn(0f, 1f)
                val i = (u * (total - 1)).roundToInt().coerceIn(0, total - 1)
                if (scrubIndex != i) {
                    scrubIndex = i
                    Haptics.tick(this)
                    onScrubChange(i)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (scrubIndex != null) {
                    scrubIndex = null
                    onScrubChange(null)
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

/** Interactive 36-wavelength spectral sensitivity / dye density chart (380..730 nm). */
class SpectralChartView(context: Context, private val dossier: FilmDossier) : View(context) {
    private val d = resources.displayMetrics.density
    private val sensCurves = LabSpectra.sensitivity(context.assets, dossier.baseStockIndex, dossier.spectralShift, dossier.spectralWidth)
    private val dyeCurves = LabSpectra.dyes(context.assets, dossier.baseStockIndex, dossier.dyeShift, dossier.dyeWidth, dossier.dyeMask)

    var mode: Int = 0 // 0 = sensitivity, 1 = dyes
        set(value) {
            if (field == value) return
            field = value
            scrubIndex = -1
            onScrub(null)
            invalidate()
        }

    var progress: Float = 1f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }

    var onScrub: (String?) -> Unit = {}

    private var scrubIndex = -1
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x12ffffff; strokeWidth = 0.7f * d }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99f4efe6.toInt(); style = Paint.Style.STROKE; strokeWidth = 1f * d
        pathEffect = DashPathEffect(floatArrayOf(3f * d, 3f * d), 0f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rainbowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val fillPath = Path()
    private val rect = RectF()
    private var rainbowShader: Shader? = null

    private val sensColors = intArrayOf(0xffff453a.toInt(), 0xff38e565.toInt(), 0xff4c82ff.toInt())
    private val dyeColors = intArrayOf(0xff00b8e6.toInt(), 0xffeb2a92.toInt(), 0xfffad200.toInt(), 0xfff28c28.toInt())

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val padX = 8f * d
        val colors = IntArray(8) { i -> LabSpectra.wavelengthColor(380f + i * 50f) }
        rainbowShader = LinearGradient(padX, 0f, max(padX + 1f, w - padX), 0f, colors, null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 4f || h <= 4f) return
        val padX = 8f * d; val padTop = 10f * d; val padBot = 14f * d
        val iw = max(1f, w - padX * 2f)
        val ih = max(1f, h - padTop - padBot)

        // Subtle grid
        for (i in 1..3) {
            val gy = padTop + ih * i / 4f
            canvas.drawLine(padX, gy, w - padX, gy, gridPaint)
        }
        for (step in intArrayOf(0, 8, 17, 26, 35)) {
            val gx = padX + step / 35f * iw
            canvas.drawLine(gx, padTop, gx, padTop + ih, gridPaint)
        }

        val activeCurves = if (mode == 0) sensCurves else dyeCurves
        val colors = if (mode == 0) sensColors else dyeColors
        var maxVal = 0.001f
        val count = if (mode == 0) 3 else if (dossier.dyeMask > 0.05f) 4 else 3
        for (c in 0 until count) for (v in activeCurves[c]) if (v > maxVal) maxVal = v

        val limitIdx = max(1, (35f * progress).roundToInt())
        for (c in 0 until count) {
            val arr = activeCurves[c]
            val col = colors[c]
            val isMask = mode == 1 && c == 3
            path.reset(); fillPath.reset()
            for (i in 0..limitIdx) {
                val x = padX + i / 35f * iw
                val yn = (arr[i] / maxVal).coerceIn(0f, 1f)
                val y = padTop + ih * (1f - yn)
                if (i == 0) {
                    path.moveTo(x, y)
                    fillPath.moveTo(x, padTop + ih)
                    fillPath.lineTo(x, y)
                } else {
                    path.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            val lastX = padX + limitIdx / 35f * iw
            fillPath.lineTo(lastX, padTop + ih)
            fillPath.close()

            if (!isMask) {
                fillPaint.shader = LinearGradient(0f, padTop, 0f, padTop + ih, ArchiveTheme.withAlpha(col, 0.14f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                canvas.drawPath(fillPath, fillPaint)
                fillPaint.shader = null
            }
            linePaint.color = col
            linePaint.strokeWidth = (if (isMask) 1.4f else 2.1f) * d
            linePaint.pathEffect = if (isMask) DashPathEffect(floatArrayOf(4f * d, 3f * d), 0f) else null
            canvas.drawPath(path, linePaint)
        }
        linePaint.pathEffect = null

        // Scrub cursor
        if (scrubIndex in 0..35) {
            val cx = padX + scrubIndex / 35f * iw
            canvas.drawLine(cx, padTop, cx, padTop + ih, cursorPaint)
            for (c in 0 until min(3, count)) {
                val yn = (activeCurves[c][scrubIndex] / maxVal).coerceIn(0f, 1f)
                val cy = padTop + ih * (1f - yn)
                dotPaint.color = ArchiveTheme.BG_OBSIDIAN
                canvas.drawCircle(cx, cy, 4.5f * d, dotPaint)
                dotPaint.color = colors[c]
                canvas.drawCircle(cx, cy, 3.2f * d, dotPaint)
            }
        }

        // Bottom 380..730nm rainbow spectrum bar
        rainbowPaint.shader = rainbowShader
        rect.set(padX, h - 5f * d, w - padX, h - 2f * d)
        canvas.drawRoundRect(rect, 1.5f * d, 1.5f * d, rainbowPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val padX = 8f * d
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val u = ((event.x - padX) / max(1f, width - padX * 2f)).coerceIn(0f, 1f)
                val idx = (u * 35f).roundToInt().coerceIn(0, 35)
                if (idx != scrubIndex) {
                    scrubIndex = idx
                    Haptics.tick(this)
                    val nm = 380 + idx * 10
                    val arr = if (mode == 0) sensCurves else dyeCurves
                    var maxVal = 0.001f
                    for (c in 0 until 3) for (v in arr[c]) if (v > maxVal) maxVal = v
                    val v0 = arr[0][idx] / maxVal
                    val v1 = arr[1][idx] / maxVal
                    val v2 = arr[2][idx] / maxVal
                    val label = if (mode == 0) {
                        String.format(Locale.US, "%d nm  R %.2f  G %.2f  B %.2f", nm, v0, v1, v2)
                    } else {
                        String.format(Locale.US, "%d nm  C %.2f  M %.2f  Y %.2f", nm, v0, v1, v2)
                    }
                    onScrub(label)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                scrubIndex = -1
                onScrub(null)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

/** Interactive H&D characteristic curve chart (-4..+5 EV, D 0.05..3.00). */
class HdCurveChartView(context: Context, private val dossier: FilmDossier) : View(context) {
    private val d = resources.displayMetrics.density
    var progress: Float = 1f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }
    var onScrub: (String?) -> Unit = {}

    private var scrubEV: Float? = null
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 0.7f * d }
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ArchiveTheme.withAlpha(dossier.accentColor, 0.13f) }
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = dossier.accentColor; style = Paint.Style.STROKE; strokeWidth = 2.5f * d; strokeCap = Paint.Cap.ROUND
    }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xa6f4efe6.toInt(); style = Paint.Style.STROKE; strokeWidth = 1f * d
        pathEffect = DashPathEffect(floatArrayOf(3f * d, 3f * d), 0f)
    }
    private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ArchiveTheme.INK_IVORY }
    private val dotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dossier.accentColor; style = Paint.Style.STROKE; strokeWidth = 2f * d }
    private val path = Path()

    private fun densityAt(stop: Float): Float {
        val shifted = stop - (if (dossier.isSlide) -0.1f else 0.4f)
        val effG = if (shifted > 0f) dossier.hdGamma / max(0.55f, dossier.hdShoulderSoft) else dossier.hdGamma
        val y = 1f / (1f + exp(-effG * shifted))
        return 0.12f + 2.68f * y
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 4f || h <= 4f) return
        val padX = 10f * d; val padY = 12f * d
        val iw = max(1f, w - padX * 2f); val ih = max(1f, h - padY * 2f)
        fun xOf(ev: Float) = padX + ((ev + 4f) / 9f) * iw
        fun yOf(den: Float) = h - padY - ((den - 0.05f) / 2.95f).coerceIn(0f, 1f) * ih

        // Latitude shaded band
        canvas.drawRect(xOf(dossier.latMin), padY, xOf(dossier.latMax), h - padY, bandPaint)

        // Vertical EV lines (-4..+5)
        for (ev in -4..5) {
            val gx = xOf(ev.toFloat())
            gridPaint.color = if (ev == 0) 0x38ffffff else 0x11ffffff
            gridPaint.strokeWidth = (if (ev == 0) 1.0f else 0.6f) * d
            canvas.drawLine(gx, padY, gx, h - padY, gridPaint)
        }

        // S-curve
        val steps = max(1, (64f * progress).roundToInt())
        path.reset()
        for (i in 0..steps) {
            val ev = -4f + i / 64f * 9f
            val px = xOf(ev); val py = yOf(densityAt(ev))
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        canvas.drawPath(path, curvePaint)

        scrubEV?.let { sev ->
            val cx = xOf(sev); val cy = yOf(densityAt(sev))
            canvas.drawLine(cx, padY, cx, h - padY, cursorPaint)
            canvas.drawCircle(cx, cy, 5f * d, dotFill)
            canvas.drawCircle(cx, cy, 5f * d, dotStroke)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val padX = 10f * d
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val u = ((event.x - padX) / max(1f, width - padX * 2f)).coerceIn(0f, 1f)
                val snapped = (((-4f + u * 9f) * 5f).roundToInt()) / 5f
                if (scrubEV != snapped) {
                    scrubEV = snapped
                    Haptics.tick(this)
                    val den = densityAt(snapped)
                    onScrub(String.format(Locale.US, "%+.1f EV · D %.2f", snapped, den))
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                scrubEV = null
                onScrub(null)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

/** Animated 6-axis optical signature hexagonal radar chart. */
class OpticalRadarView(context: Context, private val scores: FloatArray, private val accentColor: Int) : View(context) {
    private val d = resources.displayMetrics.density
    var progress: Float = 1f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1affffff; style = Paint.Style.STROKE; strokeWidth = 0.8f * d }
    private val spokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14ffffff; style = Paint.Style.STROKE; strokeWidth = 0.7f * d }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ArchiveTheme.withAlpha(accentColor, 0.26f); style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor; style = Paint.Style.STROKE; strokeWidth = 2f * d; strokeJoin = Paint.Join.ROUND }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ArchiveTheme.INK_IVORY }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f; val cy = height * 0.5f
        val radius = min(width, height) * 0.42f
        if (radius <= 2f) return

        for (ring in floatArrayOf(0.33f, 0.66f, 1.0f)) {
            path.reset()
            for (i in 0 until 6) {
                val a = i * PI / 3.0 - PI / 2.0
                val x = cx + (cos(a) * radius * ring).toFloat()
                val y = cy + (sin(a) * radius * ring).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            canvas.drawPath(path, ringPaint)
        }
        for (i in 0 until 6) {
            val a = i * PI / 3.0 - PI / 2.0
            canvas.drawLine(cx, cy, cx + (cos(a) * radius).toFloat(), cy + (sin(a) * radius).toFloat(), spokePaint)
        }

        path.reset()
        val pts = FloatArray(12)
        for (i in 0 until 6) {
            val v = scores.getOrElse(i) { 0.5f }.coerceIn(0.08f, 1f) * progress
            val a = i * PI / 3.0 - PI / 2.0
            val x = cx + (cos(a) * radius * v).toFloat()
            val y = cy + (sin(a) * radius * v).toFloat()
            pts[i * 2] = x; pts[i * 2 + 1] = y
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, strokePaint)
        for (i in 0 until 6) canvas.drawCircle(pts[i * 2], pts[i * 2 + 1], 3f * d, dotPaint)
    }
}

/** Bottom-sheet dialogs for LAB 01 (H&D Latitude Simulator), LAB 02 (Reciprocity Calculator), and Lesson Reader. */
object ArchiveDialogs {
    private fun makeBottomSheet(context: Context, content: View): Dialog = Dialog(context).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(content)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
        }
    }

    private fun sheetFrame(context: Context): LinearLayout {
        val d = context.resources.displayMetrics.density
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (22 * d).roundToInt()
            setPadding(pad, pad, pad, (28 * d).roundToInt())
            background = GradientDrawable().apply {
                setColor(0xff0d0c0b.toInt())
                cornerRadii = floatArrayOf(28 * d, 28 * d, 28 * d, 28 * d, 0f, 0f, 0f, 0f)
                setStroke((0.8f * d).roundToInt(), 0x20ffffff)
            }
        }
    }

    private fun closeBtn(context: Context, onClose: () -> Unit): View {
        val d = context.resources.displayMetrics.density
        return FrameLayout(context).apply {
            val sz = (32 * d).roundToInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x1affffff) }
            addView(ImageView(context).apply { setImageDrawable(Icon(Icon.Kind.CROSS, ArchiveTheme.INK_IVORY, 2f)) },
                FrameLayout.LayoutParams((16 * d).roundToInt(), (16 * d).roundToInt(), Gravity.CENTER))
            setOnClickListener { onClose() }
        }
    }


    /**
     * Beginner Tool 01: Interactive Film Format & Shots-Per-Roll Comparator.
     * Shows real physical millimeter scale (with 135 reference outline & sprocket holes),
     * shots per roll, and grain feel in plain Chinese.
     */
    fun showFormatLab(context: Context) {
        val d = context.resources.displayMetrics.density
        val box = sheetFrame(context)
        lateinit var dialog: Dialog
        data class FormatSpec(
            val chip: String, val name: String, val wMm: Float, val hMm: Float,
            val shots: String, val grain: String, val hasSprockets: Boolean, val desc: String,
        )
        val formats = listOf(
            FormatSpec("半格", "半格 135（竖构图）", 18f, 24f, "72 张 / 卷", "颗粒更明显", true,
                "把一张普通胶卷拆成两半来拍，一卷 36 张瞬间翻倍成 72 张。底片面积小一半，所以颗粒感更重、更有复古氛围。"),
            FormatSpec("135 标准", "135 全画幅（最常见）", 36f, 24f, "36 张 / 卷", "标准胶片颗粒", true,
                "大家平时说的「一卷胶卷」几乎都是它：有上下两排齿孔，标准一卷 36 张（也有 24 张装），大小和全画幅数码相机一样。"),
            FormatSpec("6×4.5", "120 中画幅 6×4.5", 56f, 41.5f, "16 张 / 卷", "细腻 · 颗粒更小", false,
                "入门中画幅，面积约是 135 的 2.7 倍，一卷 120 胶卷能拍 16 张，画面细节和层次明显更丰富。"),
            FormatSpec("6×6", "120 中画幅 6×6 正方形", 56f, 56f, "12 张 / 卷", "细腻 · 经典方画幅", false,
                "禄来、哈苏等经典双反/中画幅相机的标志性正方形画幅，一卷只能拍 12 张，构图很有仪式感。"),
            FormatSpec("6×7", "120 中画幅 6×7", 70f, 56f, "10 张 / 卷", "极细 · 影棚人像常用", false,
                "底片面积约是 135 的 4.5 倍，一卷只有 10 张，放很大也不容易看到粗糙颗粒。"),
            FormatSpec("6×9", "120 中画幅 6×9", 84f, 56f, "8 张 / 卷", "超细腻 · 宽银幕感", false,
                "120 胶卷里最大的常见画幅，一卷只能拍 8 张，但面积是 135 的 5.4 倍，宽阔通透、颗粒极细。"),
        )
        var idx = 1

        val chipRow = LinearLayout(context)
        val titleTv = TextView(context).apply {
            textSize = 18f; typeface = Typeface.create("sans-serif", Typeface.BOLD); setTextColor(ArchiveTheme.INK_IVORY)
        }
        val shotsTv = TextView(context).apply {
            textSize = 22f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); setTextColor(ArchiveTheme.CYAN_LAB)
        }
        val grainTv = TextView(context).apply {
            textSize = 15f; typeface = Typeface.create("sans-serif", Typeface.BOLD); setTextColor(ArchiveTheme.AMBER_GOLD)
        }
        val descTv = TextView(context).apply {
            textSize = 13f; setTextColor(ArchiveTheme.withAlpha(ArchiveTheme.INK_IVORY, 0.84f)); setLineSpacing(4f * d, 1.05f)
        }

        val scaleView = object : View(context) {
            private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            private val refP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; color = 0x55ffffff; strokeWidth = 1f * d
                pathEffect = DashPathEffect(floatArrayOf(4f * d, 3f * d), 0f)
            }
            private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            override fun onDraw(c: Canvas) {
                val wf = width.toFloat(); val hf = height.toFloat()
                val cur = formats[idx]
                // Map max 84x56 mm (with film border margin) cleanly into canvas
                val scale = min((wf - 44f * d) / 96f, (hf - 36f * d) / 68f)
                val cx = wf * 0.5f; val cy = hf * 0.5f

                // Film strip backing
                val stripW = (cur.wMm + 12f) * scale
                val stripH = (cur.hMm + (if (cur.hasSprockets) 11f else 8f)) * scale
                fillP.color = 0xff1b1815.toInt()
                val stripR = RectF(cx - stripW * 0.5f, cy - stripH * 0.5f, cx + stripW * 0.5f, cy + stripH * 0.5f)
                c.drawRoundRect(stripR, 6f * d, 6f * d, fillP)
                strokeP.color = 0x30ffffff; strokeP.strokeWidth = 1f * d
                c.drawRoundRect(stripR, 6f * d, 6f * d, strokeP)

                // Sprocket holes for 135 / half-frame
                if (cur.hasSprockets) {
                    fillP.color = 0xff0a0908.toInt()
                    val holeW = 2.4f * scale; val holeH = 2.8f * scale
                    val step = 4.8f * scale
                    var hx = stripR.left + 3f * scale
                    while (hx + holeW <= stripR.right - 2f * scale) {
                        c.drawRoundRect(hx, stripR.top + 1.4f * scale, hx + holeW, stripR.top + 1.4f * scale + holeH, 1f * d, 1f * d, fillP)
                        c.drawRoundRect(hx, stripR.bottom - 1.4f * scale - holeH, hx + holeW, stripR.bottom - 1.4f * scale, 1f * d, 1f * d, fillP)
                        hx += step
                    }
                }

                // Active negative frame
                val fw = cur.wMm * scale; val fh = cur.hMm * scale
                val frameR = RectF(cx - fw * 0.5f, cy - fh * 0.5f, cx + fw * 0.5f, cy + fh * 0.5f)
                fillP.color = ArchiveTheme.withAlpha(ArchiveTheme.CYAN_LAB, 0.16f)
                c.drawRoundRect(frameR, 3f * d, 3f * d, fillP)
                strokeP.color = ArchiveTheme.CYAN_LAB; strokeP.strokeWidth = 1.8f * d
                c.drawRoundRect(frameR, 3f * d, 3f * d, strokeP)

                // Dashed 135 reference outline when viewing other formats so scale difference is unmistakable
                if (idx != 1) {
                    val rw = 36f * scale; val rh = 24f * scale
                    c.drawRect(cx - rw * 0.5f, cy - rh * 0.5f, cx + rw * 0.5f, cy + rh * 0.5f, refP)
                }

                textP.color = ArchiveTheme.INK_IVORY; textP.textSize = 11.5f * d
                c.drawText("${cur.wMm.roundToInt()} × ${cur.hMm.roundToInt()} mm", cx, cy + 4f * d, textP)
                if (idx != 1) {
                    textP.color = 0x99ffffff.toInt(); textP.textSize = 9.5f * d
                    c.drawText("虚线框 = 标准 135 大小", cx, hf - 6f * d, textP)
                }
            }
        }.apply {
            background = GradientDrawable().apply { setColor(0x73000000); cornerRadius = 14 * d }
        }

        fun refresh() {
            val cur = formats[idx]
            titleTv.text = cur.name
            shotsTv.text = cur.shots
            grainTv.text = cur.grain
            descTv.text = cur.desc + "\n\n在调参台最底部的「画幅」里切换，就能体验对应底片的颗粒粗细。"
            scaleView.invalidate()
            for (i in 0 until chipRow.childCount) {
                val tv = chipRow.getChildAt(i) as TextView
                val on = i == idx
                tv.setTextColor(if (on) ArchiveTheme.BG_OBSIDIAN else ArchiveTheme.INK_MUTED)
                tv.typeface = Typeface.create("sans-serif", if (on) Typeface.BOLD else Typeface.NORMAL)
                tv.background = GradientDrawable().apply {
                    setColor(if (on) ArchiveTheme.CYAN_LAB else 0x14ffffff)
                    cornerRadius = 999 * d
                }
            }
        }

        box.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = "工具 01 · 一卷几张与画幅大小"; textSize = 11f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(ArchiveTheme.CYAN_LAB)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(closeBtn(context) { dialog.dismiss() })
        })
        for ((i, f) in formats.withIndex()) {
            chipRow.addView(TextView(context).apply {
                text = f.chip; textSize = 12.5f; gravity = Gravity.CENTER
                setPadding((12 * d).roundToInt(), 0, (12 * d).roundToInt(), 0)
                setOnClickListener { idx = i; Haptics.tick(this); refresh() }
            }, LinearLayout.LayoutParams(-2, (32 * d).roundToInt()).apply { if (i > 0) marginStart = (7 * d).roundToInt() })
        }
        box.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false; addView(chipRow)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (14 * d).roundToInt(); bottomMargin = (12 * d).roundToInt() })
        box.addView(titleTv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * d).roundToInt() })
        box.addView(scaleView, LinearLayout.LayoutParams(-1, (168 * d).roundToInt()).apply { bottomMargin = (12 * d).roundToInt() })
        box.addView(LinearLayout(context).apply {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * d).roundToInt(), (11 * d).roundToInt(), (14 * d).roundToInt(), (11 * d).roundToInt())
                background = GradientDrawable().apply { setColor(0x0fffffff); cornerRadius = 14 * d }
                addView(TextView(context).apply { text = "一卷能拍"; textSize = 11f; setTextColor(ArchiveTheme.INK_MUTED) })
                addView(shotsTv)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * d).roundToInt(), (11 * d).roundToInt(), (14 * d).roundToInt(), (11 * d).roundToInt())
                background = GradientDrawable().apply { setColor(0x0fffffff); cornerRadius = 14 * d }
                addView(TextView(context).apply { text = "画面颗粒"; textSize = 11f; setTextColor(ArchiveTheme.INK_MUTED) })
                addView(grainTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (4 * d).roundToInt() })
            }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = (10 * d).roundToInt() })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (12 * d).roundToInt() })
        box.addView(descTv)
        refresh()
        dialog = makeBottomSheet(context, box)
        dialog.show()
    }

    /**
     * Beginner Tool 02: Lighting -> ISO Picker + Visual Brightness Simulator.
     * Replaces arcane H&D curve & reciprocity math with plain-Chinese scene picks and visual tone bars.
     */
    fun showSceneIsoLab(context: Context) {
        val d = context.resources.displayMetrics.density
        val box = sheetFrame(context)
        lateinit var dialog: Dialog
        data class ScenePick(val label: String, val iso: String, val picks: String, val why: String)
        val scenes = listOf(
            ScenePick("大晴天户外", "推荐 ISO 50–200", "Gold 200 · Ektar 100 · Velvia 50",
                "太阳充足，用低度数胶卷画质最细腻；想要最省心就用 Gold 200，想要浓郁风光试 Velvia 50。"),
            ScenePick("阴天 / 树荫", "推荐 ISO 400", "Portra 400 · HP5 Plus · Superia 400",
                "光线柔和不刺眼，400 度是万金油选择，拍人像肤色舒服、日常扫街几乎不挑光线。"),
            ScenePick("室内 / 咖啡馆", "推荐 ISO 400–1600", "Portra 800 · Natura 1600 · Portra 400",
                "室内光线比室外暗很多，选 400–1600 度画面更明亮通透，暗部不容易发灰。"),
            ScenePick("夜晚 / 霓虹灯", "推荐 ISO 800–3200", "CineStill 800T · Vision3 500T · Delta 3200",
                "拍路灯、便利店和霓虹招牌首选 800T（自带红橙光晕）；喜欢粗颗粒黑白夜景试 Delta 3200。"),
        )
        var sceneIdx = 0
        var ev = 0.0f // -2.0 .. +3.0

        val chipRow = LinearLayout(context)
        val isoTv = TextView(context).apply {
            textSize = 18f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); setTextColor(ArchiveTheme.AMBER_GOLD)
        }
        val picksTv = TextView(context).apply {
            textSize = 14f; typeface = Typeface.create("sans-serif", Typeface.BOLD); setTextColor(ArchiveTheme.INK_IVORY)
        }
        val whyTv = TextView(context).apply {
            textSize = 12.5f; setTextColor(ArchiveTheme.INK_MUTED); setLineSpacing(3f * d, 1.05f)
        }
        val evTv = TextView(context).apply {
            textSize = 14f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); setTextColor(ArchiveTheme.AMBER_GOLD)
        }
        val negVerdict = TextView(context).apply { textSize = 12f; typeface = Typeface.create("sans-serif", Typeface.BOLD) }
        val slideVerdict = TextView(context).apply { textSize = 12f; typeface = Typeface.create("sans-serif", Typeface.BOLD) }

        // Visual 5-patch tone strip comparing negative vs slide highlight/shadow retention (no math curves)
        val toneView = object : View(context) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG)
            private val labels = arrayOf("暗部", "阴影", "中灰", "亮部", "天空")
            private val baseStops = floatArrayOf(-2.0f, -1.0f, 0.0f, 1.0f, 2.0f)
            private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 9.5f * d }
            override fun onDraw(c: Canvas) {
                val wf = width.toFloat(); val hf = height.toFloat()
                val gap = 4f * d
                val padX = 8f * d
                val colW = (wf - padX * 2f - gap * 4f) / 5f
                val rowH = (hf - 32f * d) * 0.5f
                fun drawRow(yTop: Float, isSlide: Boolean) {
                    for (i in 0..4) {
                        val s = baseStops[i] + ev
                        val luma = if (!isSlide) {
                            // Negative: soft shoulder resists highlight blow-out; deep underexposure turns muddy grey
                            val norm = 1f / (1f + exp(-0.85f * (s - 0.15f)))
                            if (s < -2.3f) 0.12f else norm.coerceIn(0.06f, 0.96f)
                        } else {
                            // Slide: steep contrast, clips hard to pure white above +1.2 EV and black below -1.6 EV
                            val norm = 1f / (1f + exp(-2.1f * s))
                            when {
                                s > 1.35f -> 1.0f
                                s < -1.75f -> 0.02f
                                else -> norm.coerceIn(0.02f, 1.0f)
                            }
                        }
                        val v = (luma * 255f).roundToInt().coerceIn(0, 255)
                        p.color = if (!isSlide) Color.rgb(v, (v * 0.97f).roundToInt(), (v * 0.92f).roundToInt())
                                  else Color.rgb(v, v, v)
                        val left = padX + i * (colW + gap)
                        c.drawRoundRect(left, yTop, left + colW, yTop + rowH, 6f * d, 6f * d, p)
                        if (isSlide && luma >= 0.995f) {
                            tp.color = ArchiveTheme.SAFE_RED
                            c.drawText("死白", left + colW * 0.5f, yTop + rowH * 0.58f, tp)
                        } else if (!isSlide && s < -2.3f) {
                            tp.color = ArchiveTheme.SAFE_RED
                            c.drawText("发灰", left + colW * 0.5f, yTop + rowH * 0.58f, tp)
                        }
                    }
                }
                drawRow(6f * d, false)
                drawRow(12f * d + rowH, true)
                tp.color = ArchiveTheme.INK_MUTED
                for (i in 0..4) {
                    val left = padX + i * (colW + gap)
                    c.drawText(labels[i], left + colW * 0.5f, hf - 4f * d, tp)
                }
            }
        }.apply {
            background = GradientDrawable().apply { setColor(0x73000000); cornerRadius = 14 * d }
        }

        fun refresh() {
            val cur = scenes[sceneIdx]
            isoTv.text = cur.iso
            picksTv.text = "推荐试拍：${cur.picks}"
            whyTv.text = cur.why
            evTv.text = when {
                ev < -0.15f -> String.format(Locale.US, "调暗 %.1f 档", ev)
                ev > 0.15f -> String.format(Locale.US, "调亮 +%.1f 档", ev)
                else -> "默认亮度 (0 档)"
            }
            val (nv, nc) = when {
                ev < -1.1f -> "太暗了 · 暗部发灰、颗粒会变粗" to ArchiveTheme.SAFE_RED
                ev <= 1.8f -> "很稳妥 · 亮暗细节都保住了" to ArchiveTheme.CYAN_LAB
                else -> "很亮 · 负片高光依然撑得住" to ArchiveTheme.AMBER_GOLD
            }
            val (sv, sc) = when {
                ev < -1.0f -> "偏暗 · 阴影变黑，但天空不会白" to ArchiveTheme.AMBER_GOLD
                ev <= 0.4f -> "刚刚好 · 色彩最饱满" to ArchiveTheme.CYAN_LAB
                else -> "太亮了 · 天空/灯光直接死白！" to ArchiveTheme.SAFE_RED
            }
            negVerdict.text = nv; negVerdict.setTextColor(nc)
            slideVerdict.text = sv; slideVerdict.setTextColor(sc)
            toneView.invalidate()
            for (i in 0 until chipRow.childCount) {
                val tv = chipRow.getChildAt(i) as TextView
                val on = i == sceneIdx
                tv.setTextColor(if (on) ArchiveTheme.BG_OBSIDIAN else ArchiveTheme.INK_MUTED)
                tv.typeface = Typeface.create("sans-serif", if (on) Typeface.BOLD else Typeface.NORMAL)
                tv.background = GradientDrawable().apply {
                    setColor(if (on) ArchiveTheme.AMBER_GOLD else 0x14ffffff)
                    cornerRadius = 999 * d
                }
            }
        }

        box.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = "工具 02 · 选 ISO 与亮暗体验"; textSize = 11f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(ArchiveTheme.AMBER_GOLD)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(closeBtn(context) { dialog.dismiss() })
        })
        for ((i, sc) in scenes.withIndex()) {
            chipRow.addView(TextView(context).apply {
                text = sc.label; textSize = 12.5f; gravity = Gravity.CENTER
                setPadding((12 * d).roundToInt(), 0, (12 * d).roundToInt(), 0)
                setOnClickListener { sceneIdx = i; Haptics.tick(this); refresh() }
            }, LinearLayout.LayoutParams(-2, (32 * d).roundToInt()).apply { if (i > 0) marginStart = (7 * d).roundToInt() })
        }
        box.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false; addView(chipRow)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (14 * d).roundToInt(); bottomMargin = (10 * d).roundToInt() })

        box.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * d).roundToInt(), (12 * d).roundToInt(), (14 * d).roundToInt(), (12 * d).roundToInt())
            background = GradientDrawable().apply { setColor(0x0fffffff); cornerRadius = 14 * d }
            addView(isoTv)
            addView(picksTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (4 * d).roundToInt() })
            addView(whyTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (4 * d).roundToInt() })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (14 * d).roundToInt() })

        box.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = "拖一拖看亮暗区别"; textSize = 13.5f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setTextColor(ArchiveTheme.INK_IVORY)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(evTv)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (8 * d).roundToInt() })
        box.addView(toneView, LinearLayout.LayoutParams(-1, (108 * d).roundToInt()))
        box.addView(SeekBar(context).apply {
            max = 50; progress = 20 // -2.0 .. +3.0
            progressTintList = android.content.res.ColorStateList.valueOf(ArchiveTheme.AMBER_GOLD)
            thumbTintList = android.content.res.ColorStateList.valueOf(ArchiveTheme.AMBER_GOLD)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    ev = -2.0f + p * 0.1f; refresh()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * d).roundToInt(); bottomMargin = (10 * d).roundToInt() })

        fun verdictRow(label: String, out: TextView) = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = label; textSize = 12f; setTextColor(ArchiveTheme.INK_MUTED) },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(out)
        }
        box.addView(verdictRow("上排 · 彩负（不怕稍亮）", negVerdict), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (6 * d).roundToInt() })
        box.addView(verdictRow("下排 · 反转片（怕太亮死白）", slideVerdict))
        refresh()
        dialog = makeBottomSheet(context, box)
        dialog.show()
    }
}
