package org.photoall.film.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * One theme: the same named colours, different values. Photos, the viewfinder and the
 * histogram are never tinted by a theme; readouts over the viewfinder keep a dark [scrim].
 */
class Palette(
    val name: String,
    val bg: Int, val surface: Int, val surface2: Int, val hairline: Int,
    val text: Int, val text2: Int, val text3: Int,
    val accent: Int, val onAccent: Int, val scrim: Int,
    val light: Boolean = false,
) {
    /** The same with another accent (and words on it dark or white, whichever reads). */
    fun withAccent(a: Int): Palette {
        val l = 0.2126f * android.graphics.Color.red(a) + 0.7152f * android.graphics.Color.green(a) + 0.0722f * android.graphics.Color.blue(a)
        return Palette(name, bg, surface, surface2, hairline, text, text2, text3, a or 0xff000000.toInt(),
            if (l > 150f) 0xff1c1c1e.toInt() else 0xffffffff.toInt(), scrim, light)
    }
}

/**
 * The app's one visual language: minimal and professional. A warm ground, hairlines,
 * no decoration; a single accent marks only what is on or selected. Numbers use
 * tabular figures so readouts do not jitter. The colours come from the chosen theme
 * ([apply] at each screen's start); a theme change recreates the screens.
 */
object Style {
    /** In the order of the settings' theme choice. Text pairs keep a contrast of 4.5 or more. */
    val palettes = listOf(
        Palette("暗盒", 0xff0b0b0a.toInt(), 0xff171615.toInt(), 0xff22201e.toInt(), 0xff2c2a27.toInt(),
            0xfff3efe7.toInt(), 0xffa8a29a.toInt(), 0xff5e5953.toInt(), 0xfff2b544.toInt(), 0xff0b0b0a.toInt(), 0xd90b0b0a.toInt()),
        // Night: only red light, so the eye stays dark-adapted.
        Palette("暗房红灯", 0xff000000.toInt(), 0xff140504.toInt(), 0xff230907.toInt(), 0xff3a0e0a.toInt(),
            0xffff6a55.toInt(), 0xffd9503c.toInt(), 0xff6a1e15.toInt(), 0xffff3b22.toInt(), 0xff000000.toInt(), 0xd9000000.toInt()),
        // Daylight: paper white and ink.
        Palette("相纸", 0xffefeae0.toInt(), 0xffe2dbcd.toInt(), 0xffd4cbb9.toInt(), 0xffc9c0ae.toInt(),
            0xff1b1a18.toInt(), 0xff5e574d.toInt(), 0xff9a9286.toInt(), 0xff9a360b.toInt(), 0xffffffff.toInt(), 0xd90b0b0a.toInt(),
            light = true),
        Palette("黄铜", 0xff161813.toInt(), 0xff20231c.toInt(), 0xff2b2f25.toInt(), 0xff363a2f.toInt(),
            0xffece6d6.toInt(), 0xffa9a390.toInt(), 0xff5f5c50.toInt(), 0xffc9a45c.toInt(), 0xff161813.toInt(), 0xd9101210.toInt()),
        Palette("冷银", 0xff0e1012.toInt(), 0xff171a1d.toInt(), 0xff21252a.toInt(), 0xff2b3036.toInt(),
            0xffeef1f4.toInt(), 0xff9aa3ad.toInt(), 0xff525a63.toInt(), 0xff8cc8e6.toInt(), 0xff0e1012.toInt(), 0xd90e1012.toInt()),
    )

    /** 暗盒 in the dark: the camera's screen and 拼贴's (white words on a dark photo ground). */
    // words on the glass read on any photo ground: the second and third greys well lifted
    val GLASS_DARK = Palette("暗盒", 0xff101012.toInt(), 0x17ffffff, 0x38ffffff, 0x38ffffff,
        0xfff5f5f7.toInt(), 0xffc7c7cc.toInt(), 0xff98989d.toInt(), 0xffffd60a.toInt(), 0xff1c1c1e.toInt(), 0xcc101012.toInt())

    /** Screens that keep the dark liquid glass in 暗盒: the camera (black, as Apple's) and the editor. */
    private val DARK_GLASS = setOf("EditActivity")

    /**
     * 暗盒 on the camera: the frosted grey of the chooser (Photo All's first screen) — a lit grey
     * ground, panes of frosted glass a little lighter than it, white words, yellow for what is on.
     */
    val GLASS_CAMERA = Palette("暗盒", 0xff2a2a2d.toInt(), 0x2effffff, 0x47ffffff, 0x3dffffff,
        0xfff5f5f7.toInt(), 0xffd1d1d6.toInt(), 0xffa1a1a6.toInt(), 0xffffd60a.toInt(), 0xff1c1c1e.toInt(), 0xcc1c1c1e.toInt())

    var palette: Palette = palettes[0]
        private set

    val BG get() = palette.bg
    val SURFACE get() = palette.surface        // buttons, panels
    val SURFACE_2 get() = palette.surface2     // selected / raised
    /** The chosen entry of the theme list: 0-4 the themes, past them the camera styles (Skin). */
    var themeIndex = 0
        private set
    val HAIRLINE get() = palette.hairline
    val TEXT get() = palette.text
    val TEXT_2 get() = palette.text2           // secondary, inactive controls
    val TEXT_3 get() = palette.text3           // disabled
    val ACCENT get() = palette.accent          // on / selected only
    val ON_ACCENT get() = palette.onAccent     // text on an accent fill
    val SCRIM get() = palette.scrim            // panels over a photo: always dark

    /**
     * Frosted glass, a lit ground, round corners (see [Glass], [ground]): the 经典 style (its own
     * colours on the liquid glass).
     */
    val glass get() = Skin.kind == Skin.CAMERA

    /**
     * The ground of a screen. Glass: the latest photo, blurred to colour and dimmed, so the
     * frosted panels over it take its hues (a blue photo, a blue screen; a warm one, warm);
     * before any photo, a neutral dark. Other themes: the flat [BG].
     */
    fun ground(): Drawable = if (!glass) android.graphics.drawable.ColorDrawable(BG)
        // 经典's camera: the photo ground too, for its glass to bend (see Skin.Backdrop)
        else if (fixedGround && Skin.kind != Skin.CAMERA) GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            if (palette.light) intArrayOf(0xffd1d1d6.toInt(), 0xffc7c7cc.toInt(), 0xffbdbdc2.toInt())
            else intArrayOf(0xff48484b.toInt(), 0xff2e2e31.toInt(), 0xff1b1b1d.toInt())) // the camera: the chooser's frosted grey, lit from above, fixed
        else Ambient(dark = !palette.light)

    /** This screen keeps a fixed grey ground (the camera: nothing re-rendered behind it). */
    private var fixedGround = false

    /** The photo the glass ground is made of: tiny, blurred, a little deeper in colour. */
    @Volatile var ambient: android.graphics.Bitmap? = null
        private set
    /** The same photo for the light glass: a pale frosted grey with its hue faint in it. */
    @Volatile var ambientLight: android.graphics.Bitmap? = null
        private set
    private val grounds = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Ambient, Boolean>())
    private var ambientKey: Any? = null
    /** The photo the ground is made of (its uri), once read. */
    val ambientOf: Any? get() = ambientKey
    /** The album header's colour from the same photo. */
    @Volatile var ambientTop = 0
        private set
    private val watchers = java.util.WeakHashMap<Drawable, Boolean>()
    /** [d] draws [ambient] itself (a style's body): drawn again when it changes. */
    fun watchAmbient(d: Drawable) { watchers[d] = true }

    /** A new photo for the ground (any size; [key] skips the same photo twice). Any thread. */
    fun setAmbient(photo: android.graphics.Bitmap, key: Any? = null) {
        // a colour of the user's own: the ground made from it, whatever photo comes
        if (groundColor != 0 && key !is GroundKey) { setAmbient(colorGround(groundColor), GroundKey(groundColor)); return }
        if (key != null && key == ambientKey) return
        ambientKey = key
        // a thumbnail may be a hardware bitmap (no pixel access): a software copy first
        val soft = if (photo.config == android.graphics.Bitmap.Config.HARDWARE) photo.copy(android.graphics.Bitmap.Config.ARGB_8888, false) ?: return else photo
        // the album header's colour: the photo's mean, deep
        ambientTop = android.graphics.Bitmap.createScaledBitmap(soft, 1, 1, true).getPixel(0, 0).let { c ->
            Color.rgb((Color.red(c) * 0.3f).toInt(), (Color.green(c) * 0.3f).toInt(), (Color.blue(c) * 0.3f).toInt())
        }
        val small = android.graphics.Bitmap.createScaledBitmap(soft, 24, maxOf(8, 24 * soft.height / maxOf(1, soft.width)), true)
        val w = small.width; val h = small.height
        val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
        // a box blur, three passes each way on the tiny copy: only the colours stay
        val r = FloatArray(w * h); val g = FloatArray(w * h); val b = FloatArray(w * h)
        for (i in px.indices) { r[i] = ((px[i] shr 16) and 255).toFloat(); g[i] = ((px[i] shr 8) and 255).toFloat(); b[i] = (px[i] and 255).toFloat() }
        repeat(3) { for (ch in listOf(r, g, b)) blur(ch, w, h) }
        val pl = IntArray(w * h)
        for (i in px.indices) {
            // deeper and a little richer, dark enough for white words on it
            val l = 0.3f * r[i] + 0.59f * g[i] + 0.11f * b[i]
            fun c(v: Float) = ((l + (v - l) * 1.6f) * 0.74f).coerceIn(0f, 255f).toInt() // a wallpaper, as Glisse's glass sits on
            px[i] = (0xff shl 24) or (c(r[i]) shl 16) or (c(g[i]) shl 8) or c(b[i])
            // light: Apple's pale grey, the photo's hue only a breath in it, ink-dark words readable
            fun q(v: Float) = (236f + (v - l) * 0.16f + (l - 128f) * 0.03f).coerceIn(0f, 255f).toInt()
            pl[i] = (0xff shl 24) or (q(r[i]) shl 16) or (q(g[i]) shl 8) or q(b[i])
        }
        val out = android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val outLight = android.graphics.Bitmap.createBitmap(pl, w, h, android.graphics.Bitmap.Config.ARGB_8888)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            // the old colours melt into the new (the album's first photo deleted, a new one
            // taken), not a jump: the tiny grounds mixed frame by frame
            fade?.cancel()
            val fromDark = ambient; val fromLight = ambientLight
            fun show(d: android.graphics.Bitmap, l: android.graphics.Bitmap?) {
                ambient = d; ambientLight = l
                grounds.toList().forEach { it.invalidateSelf() }
                watchers.keys.toList().forEach { it.invalidateSelf() }
            }
            if (fromDark == null || Skin.calm) { show(out, outLight); return@post }
            val a = sized(fromDark, w, h); val al = fromLight?.let { sized(it, w, h) } ?: outLight
            val pa = IntArray(w * h).also { a.getPixels(it, 0, w, 0, 0, w, h) }
            val pal = IntArray(w * h).also { al.getPixels(it, 0, w, 0, 0, w, h) }
            fade = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 450
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { v ->
                    val t = v.animatedValue as Float
                    if (t >= 1f) show(out, outLight)
                    else show(mix(pa, px, t, w, h), mix(pal, pl, t, w, h))
                }
                start()
            }
        }
    }

    private var fade: android.animation.ValueAnimator? = null

    private fun sized(b: android.graphics.Bitmap, w: Int, h: Int) =
        if (b.width == w && b.height == h) b else android.graphics.Bitmap.createScaledBitmap(b, w, h, true)

    /** Two tiny grounds mixed, [t] of the way from [a] to [b]. */
    private fun mix(a: IntArray, b: IntArray, t: Float, w: Int, h: Int): android.graphics.Bitmap {
        val o = IntArray(a.size)
        for (i in a.indices) {
            val x = a[i]; val y = b[i]
            fun ch(s: Int) = (((x shr s) and 255) + (((y shr s) and 255) - ((x shr s) and 255)) * t).toInt()
            o[i] = (0xff shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        return android.graphics.Bitmap.createBitmap(o, w, h, android.graphics.Bitmap.Config.ARGB_8888)
    }

    /**
     * A photo's own colours as a ground (经典's liquid glass): the photo drawn tiny and blurred
     * until only its colours stay, its main colour pulled through the whole of it, deepened for
     * white words. Any thread.
     */
    fun groundOf(photo: android.graphics.Bitmap): android.graphics.Bitmap {
        val soft = if (photo.config == android.graphics.Bitmap.Config.HARDWARE) photo.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else photo
        val small = android.graphics.Bitmap.createScaledBitmap(soft, 24, maxOf(8, 24 * soft.height / maxOf(1, soft.width)), true)
        val w = small.width; val h = small.height
        val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
        val r = FloatArray(w * h); val g = FloatArray(w * h); val b = FloatArray(w * h)
        for (i in px.indices) { r[i] = ((px[i] shr 16) and 255).toFloat(); g[i] = ((px[i] shr 8) and 255).toFloat(); b[i] = (px[i] and 255).toFloat() }
        // the main colour: the most colourful of the photo's common hues (12 bins, weighted by
        // how much of the picture holds each and how strong its colour is)
        val bins = FloatArray(12); val sumR = FloatArray(12); val sumG = FloatArray(12); val sumB = FloatArray(12)
        val hsv = FloatArray(3)
        for (i in px.indices) {
            android.graphics.Color.colorToHSV(px[i], hsv)
            val wgt = hsv[1] * (0.25f + hsv[2])
            val k = ((hsv[0] / 30f).toInt()).coerceIn(0, 11)
            bins[k] += wgt; sumR[k] += r[i] * wgt; sumG[k] += g[i] * wgt; sumB[k] += b[i] * wgt
        }
        val top = bins.indices.maxByOrNull { bins[it] } ?: 0
        val main = if (bins[top] > 0.5f) floatArrayOf(sumR[top] / bins[top], sumG[top] / bins[top], sumB[top] / bins[top]) else null
        repeat(3) { for (ch in listOf(r, g, b)) blur(ch, w, h) }
        for (i in px.indices) {
            var rr = r[i]; var gg = g[i]; var bb = b[i]
            if (main != null) { rr = rr * 0.6f + main[0] * 0.4f; gg = gg * 0.6f + main[1] * 0.4f; bb = bb * 0.6f + main[2] * 0.4f }
            val l = 0.3f * rr + 0.59f * gg + 0.11f * bb
            fun c(v: Float) = ((l + (v - l) * 1.6f) * 0.5f).coerceIn(0f, 255f).toInt()
            px[i] = (0xff shl 24) or (c(rr) shl 16) or (c(gg) shl 8) or c(bb)
        }
        return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
    }

    /**
     * 经典: the screen's ground made of [photo]'s colours (its root's own fill taken away so it
     * shows); the glass on it bends it. Other styles: nothing. Main thread.
     */
    fun photoGround(activity: android.app.Activity, root: View, photo: android.graphics.Bitmap) {
        if (!glass) return
        val bmp = runCatching { groundOf(photo) }.getOrNull() ?: return
        val ground = (activity.window.decorView.background as? Ambient) ?: Ambient(dark = true).also { activity.window.setBackgroundDrawable(it) }
        ground.own = bmp
        root.background = null
        // the screen's own fills taken away (the liquid glass's ground view sits first in the content)
        (activity.findViewById<android.view.ViewGroup>(android.R.id.content))?.let { content ->
            for (i in 0 until content.childCount) content.getChildAt(i).let { if (it !is LiquidKeys.Ground) it.background = null }
        }
    }

    private fun blur(ch: FloatArray, w: Int, h: Int) {
        val t = ch.copyOf()
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f; var n = 0
            for (dx in -2..2) { val xx = x + dx; if (xx in 0 until w) { s += t[y * w + xx]; n++ } }
            ch[y * w + x] = s / n
        }
        val u = ch.copyOf()
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f; var n = 0
            for (dy in -2..2) { val yy = y + dy; if (yy in 0 until h) { s += u[yy * w + x]; n++ } }
            ch[y * w + x] = s / n
        }
    }

    /** Where [bmp] lies when it covers a [w] x [h] window (centred, cropped). */
    fun coverMatrix(bmp: android.graphics.Bitmap, w: Float, h: Float) = android.graphics.Matrix().apply {
        val k = maxOf(w / bmp.width, h / bmp.height)
        setScale(k, k)
        postTranslate((w - bmp.width * k) / 2, (h - bmp.height * k) / 2)
    }

    /** The glass ground: [ambient] stretched to cover (its bilinear scaling is the blur), shaded below. */
    class Ambient(val dark: Boolean = true) : Drawable() {
        /** This screen's own ground (the editor: its photo's colours), in place of the latest photo's. */
        var own: android.graphics.Bitmap? = null
            set(v) { field = v; invalidateSelf() }
        /** What this ground shows (and the glass over it bends). */
        fun image() = own ?: if (dark) ambient else ambientLight
        private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val shade = android.graphics.Paint()
        private val dst = android.graphics.RectF()
        init { grounds += this }
        override fun draw(c: android.graphics.Canvas) {
            val bmp = image()
            val bw = bounds.width().toFloat(); val bh = bounds.height().toFloat()
            if (bmp == null) {
                c.drawColor(if (dark) 0xff121214.toInt() else 0xfff2f2f7.toInt())
            } else {
                val k = maxOf(bw / bmp.width, bh / bmp.height)
                val dw = bmp.width * k; val dh = bmp.height * k
                dst.set(bounds.left + (bw - dw) / 2, bounds.top + (bh - dh) / 2, bounds.left + (bw + dw) / 2, bounds.top + (bh + dh) / 2)
                c.drawBitmap(bmp, null, dst, paint)
            }
            shade.shader = android.graphics.LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(),
                if (dark) intArrayOf(0x0a000000, 0x24000000, 0x59000000) else intArrayOf(0x59ffffff, 0x14ffffff, 0x0a000000),
                floatArrayOf(0f, 0.5f, 1f), android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(bounds, shade)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
    }

    /** At an activity's start: the latest photo as the ground, read once in the background. */
    fun loadAmbient(context: Context) {
        if (groundColor != 0) { if (ambientKey != GroundKey(groundColor)) setAmbient(colorGround(groundColor), GroundKey(groundColor)); return }
        if (ambient != null || ambientKey != null) return
        ambientKey = "loading"
        val app = context.applicationContext
        Thread {
            runCatching {
                val p = org.photoall.film.gallery.Photos.list(app).firstOrNull() ?: return@runCatching
                val thumb = app.contentResolver.loadThumbnail(p.uri, android.util.Size(96, 96), null)
                setAmbient(thumb, p.uri)
            }
        }.start()
    }

    /**
     * Frosted glass: a thin white tint over what lies behind, light caught across its top,
     * a rim bright at the top and faint below. Brightens a little while pressed.
     */
    class Glass(private val d: Float, val tint: Int, val radius: Float,
                private val rim: Boolean = true) : Drawable() {
        /** Over the light ground (fixed when made: a screen behind keeps its own look). */
        private val light = palette.light
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val r = android.graphics.RectF()
        private var pressed = false
        override fun isStateful() = true
        override fun onStateChange(state: IntArray): Boolean {
            val now = state.contains(android.R.attr.state_pressed)
            if (now == pressed) return false
            pressed = now; invalidateSelf(); return true
        }
        override fun draw(c: android.graphics.Canvas) {
            r.set(bounds); r.inset(0.5f * d, 0.5f * d)
            val rad = minOf(radius, r.height() / 2, r.width() / 2)
            paint.style = android.graphics.Paint.Style.FILL
            if (tint ushr 24 != 0 && refract(c, rad)) return // Glisse lights its own rim
            val a = ((tint ushr 24) + if (pressed) 0x16 else 0).coerceAtMost(0xff)
            // lifted on the light ground: a soft shadow under the pane. Not on the dark one: there it
            // hardly shows, and what spills past the view is cut square by its parent (a box round
            // the rounded corners)
            if (rim && tint ushr 24 != 0 && light) {
                // the pane itself drawn over it
                paint.color = 0x01000000
                paint.setShadowLayer(if (light) 14f * d else 9f * d, 0f, 3f * d, if (light) 0x1f000000 else 0x40000000)
                c.drawRoundRect(r, rad, rad, paint)
                paint.clearShadowLayer()
            }
            paint.color = (a shl 24) or (tint and 0xffffff)
            c.drawRoundRect(r, rad, rad, paint)
            if (tint ushr 24 == 0 && !pressed) return // a clear key: nothing but its press
            edges(c, rad)
        }

        /** The sheen across the top and the rim of light. */
        private fun edges(c: android.graphics.Canvas, rad: Float) {
            paint.style = android.graphics.Paint.Style.FILL
            paint.shader = android.graphics.LinearGradient(0f, r.top, 0f, r.bottom,
                intArrayOf(0x24ffffff, 0x06ffffff, 0x00ffffff, 0x08ffffff), floatArrayOf(0f, 0.45f, 0.75f, 1f), android.graphics.Shader.TileMode.CLAMP)
            c.drawRoundRect(r, rad, rad, paint)
            if (rim) {
                paint.style = android.graphics.Paint.Style.STROKE
                paint.strokeWidth = 1f * d
                paint.shader = android.graphics.LinearGradient(0f, r.top, 0f, r.bottom,
                    if (light) intArrayOf(0xe6ffffff.toInt(), 0x66ffffff, 0x0f000000, 0x1a000000)
                    else intArrayOf(0x73ffffff, 0x1affffff, 0x0affffff, 0x2effffff), floatArrayOf(0f, 0.3f, 0.7f, 1f),
                    android.graphics.Shader.TileMode.CLAMP)
                c.drawRoundRect(r, rad, rad, paint)
            }
            paint.shader = null
        }
        private var shader: Any? = null

        /** Liquid glass (Android 13+): [Lens], over the screen's ground. False: plain frosted. */
        private fun refract(c: android.graphics.Canvas, rad: Float): Boolean {
            val view = callback as? View ?: return false
            val dark = !light
            val a = ((tint ushr 24) + if (pressed) 0x16 else 0).coerceAtMost(0xff)
            return Lens.draw(c, view, r, rad, d, Lens.Kind.CLEAR, dark = dark, pressed = pressed)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /**
     * Liquid glass drawn as Glisse draws it (Kelvin Zhang's "Liquid Glass for the web", MIT,
     * https://github.com/0kzh/glisse: its optics shader, ported to AGSL).
     * The shader below is adapted from Glisse's src/internal/optics.ts: Copyright (c) 2026
     * Kelvin Zhang, MIT License (permission granted free of charge to use, copy and modify, with
     * this notice kept; provided "as is", without warranty of any kind). What lies under the
     * pane is read again through it: a point a share x of the bevel in from the rim shows what
     * is bend * (1 - sqrt((2 - x) * x)) further in, along the way in from the rim; the colours
     * split along that bend in seven readings (red weighted to the far end, blue to the near);
     * then saturated, tinted, and the rim lit as Apple's key light from the upper left and its
     * echo from the lower right, a fine line along the edge and a soft glow inside it.
     *
     * What is under it: the window's photo ground ([Ambient], its shade put back on) or, on a
     * screen with a drawn ground (a camera style's body), that ground drawn small once per size.
     */
    object Lens {
        /**
         * Glisse's two glasses. LENS: its Glass set as a lens (the docs' lens example): a bevel
         * 0.55 of half the short side, bend 1.7, dispersion 1.4, zoom 1.29 (+0.16 held), no frost,
         * saturate 1, white at 3 %, rim shine 0.8 (1 held). CLEAR: its clear glass for panes
         * (GLASS: bevel 0.3 of the short side, 36 px at most, strength 2, dispersion 0.6; frost
         * 0.5 px, saturate 1.5, white at 12 % on a dark page, rim shine 0.13).
         */
        enum class Kind { LENS, CLEAR }

        private var shader: Any? = null
        private class Snap(val bmp: android.graphics.Bitmap, val ambient: Any?)
        private val snaps = java.util.WeakHashMap<Drawable, Snap>()
        private val m = android.graphics.Matrix()
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        /** Draws the pane [r] (radius [rad]) of [view] in [c]; false when it can't (then draw it plainly). */
        fun draw(c: android.graphics.Canvas, view: View, r: android.graphics.RectF, rad: Float, d: Float,
                 kind: Kind, dark: Boolean, pressed: Boolean = false): Boolean {
            if (android.os.Build.VERSION.SDK_INT < 33 || !c.isHardwareAccelerated) return false
            if (shader == false) return false
            val root = view.rootView
            if (root.width == 0 || view.width == 0) return false
            val loc = IntArray(2); view.getLocationInWindow(loc)
            // what is under the pane, in the view's own coordinates
            val image: android.graphics.Bitmap
            var ambientGround = false
            val win = (view.context as? android.app.Activity)?.window?.takeIf { it.decorView === root }?.decorView?.background
            if (win is Ambient && win.image() != null && (dark || view.rootView === (view.context as? android.app.Activity)?.window?.decorView)) {
                image = win.image()!!
                ambientGround = true
                m.set(coverMatrix(image, root.width.toFloat(), root.height.toFloat()))
                m.postTranslate(-loc[0].toFloat(), -loc[1].toFloat())
            } else {
                // the nearest ground that covers behind it (a style's body): drawn a quarter size,
                // again when the photo it is made of changes
                var p = view.parent as? View
                while (p != null && p.background.let { b -> b == null || !(b is Skin.Backdrop || @Suppress("DEPRECATION") b.opacity == android.graphics.PixelFormat.OPAQUE) })
                    p = p.parent as? View
                val bg = p?.background ?: return false
                val pw = p.width; val ph = p.height
                if (pw == 0 || ph == 0) return false
                val k = 4
                val sw = maxOf(1, pw / k); val sh = maxOf(1, ph / k)
                image = snaps[bg]?.takeIf { it.bmp.width == sw && it.bmp.height == sh && it.ambient === ambient }?.bmp
                    ?: android.graphics.Bitmap.createBitmap(sw, sh, android.graphics.Bitmap.Config.ARGB_8888).also { bmp ->
                        val cv = android.graphics.Canvas(bmp)
                        cv.scale(1f / k, 1f / k)
                        val old = android.graphics.Rect(bg.bounds)
                        bg.setBounds(0, 0, pw, ph); bg.draw(cv); bg.bounds = old
                        snaps[bg] = Snap(bmp, ambient)
                    }
                val at = IntArray(2); p.getLocationInWindow(at)
                m.setScale(k.toFloat(), k.toFloat())
                m.postTranslate((at[0] - loc[0]).toFloat(), (at[1] - loc[1]).toFloat())
            }
            val rs = (shader as? android.graphics.RuntimeShader)
                ?: runCatching { android.graphics.RuntimeShader(GLISSE) }
                    .onFailure { android.util.Log.w("Glass", "glisse shader", it); shader = false }.getOrNull()?.also { shader = it }
                ?: return false
            val img = android.graphics.BitmapShader(image, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
            img.setLocalMatrix(m)
            img.filterMode = android.graphics.BitmapShader.FILTER_MODE_LINEAR
            rs.setInputShader("img", img)
            val short = minOf(r.width(), r.height())
            val radius = minOf(rad, short / 2)
            // optics.ts: depth is the bevel's width; bend = strength * depth / 2; split = 0.2 * dispersion
            val depth: Float; val bend: Float; val split: Float; val zoom: Float
            val saturation: Float; val tint: Float; val shine: Float
            when (kind) {
                Kind.LENS -> {
                    depth = 0.55f * short / 2
                    bend = 1.7f * depth * 0.5f
                    split = 0.2f * 1.4f
                    zoom = 1.29f + if (pressed) 0.16f else 0f
                    saturation = 1f
                    tint = 0.03f
                    shine = if (pressed) 1f else 0.8f
                }
                Kind.CLEAR -> {
                    depth = minOf(0.3f * short, 36f * d)
                    bend = 2f * depth * 0.5f
                    split = 0.2f * 0.6f
                    zoom = 1f
                    saturation = 1.15f
                    tint = if (dark) (if (pressed) 0.28f else 0.18f) else (if (pressed) 0.34f else 0.24f)
                    shine = if (dark) 0.13f else 0.3f
                }
            }
            rs.setFloatUniform("box", r.left, r.top, r.right, r.bottom)
            rs.setFloatUniform("radius", radius)
            rs.setFloatUniform("depth", depth)
            rs.setFloatUniform("bend", bend)
            rs.setFloatUniform("split", split)
            rs.setFloatUniform("zoom", zoom)
            rs.setFloatUniform("saturation", saturation)
            rs.setFloatUniform("tint", 1f, 1f, 1f, tint)
            rs.setFloatUniform("light", 1.5f * d, shine, maxOf(1.5f * d, 0.07f * short))
            rs.setFloatUniform("winY", loc[1].toFloat(), root.height.toFloat())
            rs.setFloatUniform("ground", if (ambientGround && dark) 1f else 0f)
            // the light along the top and bottom: a button's (Glisse's field shine, light page) and a pane's (dark page)
            rs.setFloatUniform("along", if (kind == Kind.LENS) (if (pressed) 0.7f else 0.5f) else 0.27f)
            rs.setFloatUniform("dp", d)
            paint.shader = rs
            c.drawRoundRect(r, radius, radius, paint)
            paint.shader = null
            return true
        }

        /** A drawn ground changed (a new style, a turn of the phone): drawn again when next needed. */
        fun forget() = snaps.clear()
    }

    private const val GLISSE = """
        uniform shader img;
        uniform float4 box;
        uniform float radius;
        uniform float depth;
        uniform float bend;
        uniform float split;
        uniform float zoom;
        uniform float saturation;
        uniform float4 tint;
        uniform float3 light;
        uniform float2 winY;
        uniform float ground;
        uniform float along;
        uniform float dp;
        float shade(float y) { // the photo ground's own darkening, top to bottom (see Ambient)
            float t = clamp((y + winY.x) / winY.y, 0.0, 1.0);
            return t < 0.5 ? mix(0.039, 0.141, t * 2.0) : mix(0.141, 0.349, (t - 0.5) * 2.0);
        }
        half3 seen(float2 q) {
            return img.eval(q).rgb * half(1.0 - shade(q.y) * ground);
        }
        half4 main(float2 p) {
            float2 c = (box.xy + box.zw) * 0.5;
            float2 h = (box.zw - box.xy) * 0.5;
            float2 from = p - c;
            float2 qd = abs(from) - h + radius;
            float edge = length(max(qd, 0.0)) + min(max(qd.x, qd.y), 0.0) - radius;
            // the way in from the rim, turned smoothly round each corner
            float2 sg = float2(from.x < 0.0 ? -1.0 : 1.0, from.y < 0.0 ? -1.0 : 1.0);
            float2 o = (qd.x > 0.0 && qd.y > 0.0) ? sg * normalize(qd)
                     : (qd.x > qd.y ? float2(sg.x, 0.0) : float2(0.0, sg.y));
            float x = clamp(-edge / max(depth, 0.001), 0.0, 1.0);
            float pull = bend * (1.0 - sqrt((2.0 - x) * x));
            float2 base = c + from / zoom - o * pull;
            float2 sp = o * pull * split;
            half3 col;
            if (dot(sp, sp) < 0.04) {
                col = seen(base);
            } else {
                half3 a = seen(base + sp);
                half3 b = seen(base + sp * 0.6667);
                half3 cc = seen(base + sp * 0.3333);
                half3 dd = seen(base);
                half3 e = seen(base - sp * 0.3333);
                half3 f = seen(base - sp * 0.6667);
                half3 g = seen(base - sp);
                col = half3((a.r + b.r * 0.6667 + cc.r * 0.3333) * 0.5,
                            (b.g * 0.3333 + cc.g * 0.6667 + dd.g + e.g * 0.6667 + f.g * 0.3333) / 3.0,
                            (e.b * 0.3333 + f.b * 0.6667 + g.b) * 0.5);
            }
            half grey = dot(col, half3(0.2126, 0.7152, 0.0722));
            col = clamp(mix(half3(grey), col, half(saturation)), 0.0, 1.0);
            col = col * half(1.0 - tint.a) + half3(tint.rgb) * half(tint.a);
            // the rim catches the light: key from the upper left, its echo from the lower right
            float line = clamp(1.0 + edge / light.x, 0.0, 1.0);
            float glow = clamp(1.0 + edge / light.z, 0.0, 1.0);
            float key = clamp(dot(o, float2(-0.7071, -0.7071)), 0.0, 1.0);
            float fill = clamp(dot(o, float2(0.7071, 0.7071)), 0.0, 1.0);
            float lit = light.y * (0.3 + 0.7 * max(key, 0.6 * fill)) * max(line * line, 0.45 * glow * glow);
            col = col * half(1.0 - lit) + half(lit);
            // and lit along its top and bottom, as macOS lights a field's glass (Glisse's
            // alongRimMap): a line brightest at the edge, gone 1.22 px in, and a glow a fifth as
            // bright 1.5 px in, gone by 7 px; fading round the corners, none where the edge stands upright
            float inside = max(-edge, 0.0);
            float fy = abs(o.y);
            float ln = inside < 1.22 * dp ? 1.0 - pow(inside / (1.22 * dp), 1.5) : 0.0;
            float gw = 0.31 * exp(-inside / (2.1 * dp)) * max(0.0, 1.0 - inside / (7.0 * dp));
            float al = along * fy * fy * fy * max(ln, gw);
            col = col * half(1.0 - al) + half(al);
            return half4(col, 1.0) * half(clamp(0.5 - edge, 0.0, 1.0));
        }
    """

    /**
     * Before super.onCreate: the chosen theme's colours, the matching platform theme
     * (dialogs, switches) and window / system-bar colours.
     */
    fun apply(activity: android.app.Activity, darkGlass: Boolean = false) {
        Christmas.expire(activity)
        val index = org.photoall.film.settings.SettingsStore(activity)[org.photoall.film.settings.Settings.THEME].toInt()
        // The theme list runs on into the camera styles: past the themes, a style with its own colours.
        val store = org.photoall.film.settings.SettingsStore(activity)
        var theme = index
        val raw = activity.getSharedPreferences("film-settings", android.content.Context.MODE_PRIVATE)
        val oldSkin = raw.getFloat(org.photoall.film.settings.Settings.SKIN, 0f).toInt()
        if (oldSkin > 0) { // from the build that kept them apart
            theme = palettes.size + oldSkin - 1
            raw.edit().remove(org.photoall.film.settings.Settings.SKIN).apply()
            store[org.photoall.film.settings.Settings.THEME] = theme.toFloat()
        }
        loadGroundColor(activity)
        applyTheme(activity, theme, darkGlass)
    }

    /** The colours and style of theme [theme] (an index into the themes, then the styles), nothing else. */
    fun use(theme: Int) {
        palette = palettes[theme.coerceIn(0, palettes.lastIndex)]
        themeIndex = theme.coerceAtLeast(0)
        Skin.load(if (theme >= palettes.size) theme - palettes.size + 1 else 0)?.let { palette = it }
    }

    /**
     * 经典 (liquid glass): the colour of the ground its glass sits on (主题色): 0 自动 (the latest
     * photo's colours), else the user's colour, made into a ground of its own. Kept apart from
     * the settings (not a preset's, not a float).
     */
    var groundColor = 0
        private set

    private const val GROUND_PREFS = "ui"
    private const val GROUND_KEY = "glass_ground"

    fun loadGroundColor(context: Context) {
        groundColor = context.getSharedPreferences(GROUND_PREFS, Context.MODE_PRIVATE).getInt(GROUND_KEY, 0)
    }

    /** A new ground colour (0 自动): kept, and the ground made again from it (or from the latest photo). */
    fun saveGroundColor(context: Context, color: Int) {
        groundColor = color
        context.getSharedPreferences(GROUND_PREFS, Context.MODE_PRIVATE).edit().putInt(GROUND_KEY, color).apply()
        if (color != 0) setAmbient(colorGround(color), GroundKey(color))
        else { ambientKey = null; ambient = null; ambientLight = null; loadAmbient(context) }
    }

    /** The ground's key when it is made from a colour (not a photo). */
    private data class GroundKey(val color: Int)

    /**
     * A ground from one colour: lit a little lighter and warmer at the top left, deeper at the
     * bottom right, as a photo's colours would lie, for the glass to bend.
     */
    private fun colorGround(color: Int): android.graphics.Bitmap {
        val w = 24; val h = 36
        val hsv = FloatArray(3); Color.colorToHSV(color, hsv)
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val t = (x.toFloat() / (w - 1) * 0.4f + y.toFloat() / (h - 1) * 0.6f)
            val c = floatArrayOf((hsv[0] + 14f * (0.5f - t) + 360f) % 360f, (hsv[1] * (0.85f + 0.3f * t)).coerceIn(0f, 1f),
                (hsv[2] * (1.25f - 0.55f * t)).coerceIn(0f, 1f))
            px[y * w + x] = Color.HSVToColor(c)
        }
        return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
    }

    /**
     * A ground from a photo's own colours, not the photo: its three strongest hues (by how much of
     * the picture they cover, weighted by how vivid they are) laid as soft light pools over a deep
     * base of its average colour. Small, for the bilinear stretch to smooth it.
     */
    fun paletteGround(src: android.graphics.Bitmap): android.graphics.Bitmap {
        val s = android.graphics.Bitmap.createScaledBitmap(src, 32, 32, true)
        val px = IntArray(32 * 32); s.getPixels(px, 0, 32, 0, 0, 32, 32)
        val bins = 12; val weight = FloatArray(bins); val sum = Array(bins) { FloatArray(3) }
        var ar = 0f; var ag = 0f; var ab = 0f
        val hsv = FloatArray(3)
        for (c in px) {
            Color.colorToHSV(c, hsv); ar += Color.red(c); ag += Color.green(c); ab += Color.blue(c)
            val w = (0.15f + hsv[1]) * (0.2f + hsv[2])
            val b = ((hsv[0] / 360f) * bins).toInt().coerceIn(0, bins - 1)
            weight[b] += w; sum[b][0] += Color.red(c) * w; sum[b][1] += Color.green(c) * w; sum[b][2] += Color.blue(c) * w
        }
        val n = px.size.toFloat()
        fun deep(c: Int, v: Float, sat: Float): Int {
            Color.colorToHSV(c, hsv); hsv[1] = (hsv[1] * sat).coerceIn(0f, 0.85f); hsv[2] = v; return Color.HSVToColor(hsv)
        }
        val base = deep(Color.rgb((ar / n).toInt(), (ag / n).toInt(), (ab / n).toInt()), 0.16f, 1.2f)
        val top = (0 until bins).filter { weight[it] > 0f }.sortedByDescending { weight[it] }.take(3)
        val pools = top.map { b -> deep(Color.rgb((sum[b][0] / weight[b]).toInt(), (sum[b][1] / weight[b]).toInt(), (sum[b][2] / weight[b]).toInt()), 0.62f, 1.15f) }
            .ifEmpty { listOf(deep(base, 0.42f, 1f)) }
        val w = 36; val h = 54
        val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(out); cv.drawColor(base)
        // where the pools lie: the strongest at the top left, the others lower and across
        val at = arrayOf(floatArrayOf(0.22f, 0.18f, 0.75f), floatArrayOf(0.88f, 0.52f, 0.62f), floatArrayOf(0.3f, 0.92f, 0.6f))
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        pools.forEachIndexed { i, c ->
            val (x, y, r) = at[i].let { Triple(it[0] * w, it[1] * h, it[2] * w * 1.3f) }
            paint.shader = android.graphics.RadialGradient(x, y, r, intArrayOf(c, c and 0x00ffffff), null, android.graphics.Shader.TileMode.CLAMP)
            cv.drawCircle(x, y, r, paint)
        }
        return out
    }

    /** The theme chosen in the settings (the app's own; a screen with a style of its own puts it back with [use]). */
    fun storedTheme(context: android.content.Context) =
        org.photoall.film.settings.SettingsStore(context)[org.photoall.film.settings.Settings.THEME].toInt()

    /** [apply] with a given theme: a screen with a style of its own (the light table). */
    fun applyTheme(activity: android.app.Activity, theme: Int, darkGlass: Boolean = false) {
        use(theme)

        // the camera and the album: the chooser's frosted grey (white words on glass over a deep ground)

        activity.setTheme(if (palette.light) org.photoall.film.R.style.FilmThemeLight else org.photoall.film.R.style.FilmTheme)
        fixedGround = activity.javaClass.simpleName == "CameraActivity"
        if (glass) loadAmbient(activity)
        activity.window.setBackgroundDrawable(ground())
        // glass: the bars see-through, the photo's colour runs under them
        // 圣诞's camera and light table too: the snow runs on under the bar, no band across it
        val snow = Skin.kind == Skin.CHRISTMAS && (fixedGround || activity.javaClass.simpleName == "LightboxActivity")
        val under = glass || snow
        activity.window.navigationBarColor = if (under) Color.TRANSPARENT else BG
        activity.window.statusBarColor = if (glass) Color.TRANSPARENT else BG
        val appearance = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        activity.window.decorView.post {
            // (once the window has its decor: making it reads the platform theme's own answer)
            if (snow) activity.window.isNavigationBarContrastEnforced = false
            activity.window.insetsController?.setSystemBarsAppearance(if (palette.light) appearance else 0, appearance)
        }
    }

    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    fun dp(context: Context, v: Float) = (v * context.resources.displayMetrics.density).roundToInt()

    /** A rounded fill with a ripple in the text colour; [stroke] draws a hairline outline. */
    fun surface(context: Context, fill: Int = SURFACE, radiusDp: Float = 8f, stroke: Int = 0): Drawable {
        if (glass) {
            // glass: corners rounder, the fill as frosted glass (an opaque fill, the accent, kept solid)
            val d = context.resources.displayMetrics.density
            val radius = maxOf(radiusDp * 1.5f, 12f) * d
            if ((fill ushr 24) == 0xff) return GradientDrawable().apply { cornerRadius = radius; setColor(fill) }
            return Glass(d, if (fill == Color.TRANSPARENT && stroke != 0) (if (palette.light) 0x66ffffff else 0x0dffffff) else fill, radius, rim = fill != Color.TRANSPARENT || stroke != 0)
        }
        val shape = GradientDrawable().apply {
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(fill)
            if (stroke != 0) setStroke(maxOf(1, dp(context, 0.75f)), stroke)
        }
        val mask = GradientDrawable().apply { cornerRadius = dp(context, radiusDp).toFloat(); setColor(Color.WHITE) }
        return RippleDrawable(ColorStateList.valueOf(TEXT and 0x00ffffff or 0x33000000), shape, mask)
    }

    /**
     * The ground of a row in a long list: [surface]'s look, but where a sheet's panes stand on live
     * glass ([LiquidKeys]) the same pane drawn plainly, so a list of hundreds scrolls freely.
     */
    fun listRow(context: Context, fill: Int, radiusDp: Float): Drawable =
        if (glass && LiquidKeys.able) RowGlass(context.resources.displayMetrics.density, fill, maxOf(radiusDp * 1.5f, 12f) * context.resources.displayMetrics.density)
        else surface(context, fill, radiusDp)

    /**
     * A pane as the live glass shows it over a plain ground: a breath of white, and the rim lit at
     * the upper left and the lower right, dimmer down the sides, next to nothing along top and bottom.
     */
    private class RowGlass(private val d: Float, private val tint: Int, private val radius: Float) : Drawable() {
        private val light = palette.light
        private val body = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val rim = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE }
        private val r = android.graphics.RectF()
        private var pressed = false
        override fun isStateful() = true
        override fun onStateChange(state: IntArray): Boolean {
            val now = state.contains(android.R.attr.state_pressed)
            if (now == pressed) return false
            pressed = now; invalidateSelf(); return true
        }

        override fun onBoundsChange(b: android.graphics.Rect) {
            if (b.isEmpty) return
            val hw = b.width() / 2f; val hh = b.height() / 2f
            val rad = minOf(radius, hh)
            // round the pane from the middle of its right side (y down): where a side ends, the
            // middle of its corner, where the corner meets the bottom
            fun turn(x: Float, y: Float) = (Math.atan2(y.toDouble(), x.toDouble()) / (2 * Math.PI)).toFloat()
            val a = turn(hw, (hh - rad).coerceAtLeast(0.01f)); val m = turn(hw - 0.29f * rad, hh - 0.29f * rad); val e = turn(hw - rad, hh)
            fun ink(share: Float) = if (light) ((share * 0x30).toInt() shl 24) else ((share * 0xff).toInt() shl 24) or 0xffffff
            rim.shader = android.graphics.SweepGradient(b.exactCenterX(), b.exactCenterY(),
                intArrayOf(ink(.42f), ink(.62f), ink(.85f), ink(.12f), ink(.03f), ink(.06f), ink(.24f),
                    ink(.42f), ink(.62f), ink(.85f), ink(.12f), ink(.03f), ink(.06f), ink(.24f), ink(.42f)),
                floatArrayOf(0f, a, m, e, .5f - e, .5f - m, .5f - a,
                    .5f, .5f + a, .5f + m, .5f + e, 1f - e, 1f - m, 1f - a, 1f))
        }

        override fun draw(c: android.graphics.Canvas) {
            r.set(bounds)
            val rad = minOf(radius, r.height() / 2)
            if (tint ushr 24 != 0) { body.color = tint; c.drawRoundRect(r, rad, rad, body) }
            body.color = if (light) (if (pressed) 0x14000000 else 0x66ffffff) else if (pressed) 0x1effffff else 0x08ffffff
            c.drawRoundRect(r, rad, rad, body)
            // the line of light, and its glow just inside
            rim.strokeWidth = 0.7f * d; rim.alpha = 0xff
            r.inset(0.35f * d, 0.35f * d); c.drawRoundRect(r, rad - 0.35f * d, rad - 0.35f * d, rim)
            rim.strokeWidth = 1.8f * d; rim.alpha = 0x1e
            r.inset(1.1f * d, 1.1f * d); c.drawRoundRect(r, rad - 1.45f * d, rad - 1.45f * d, rim)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /**
     * Press feedback for anything tappable: it sinks a little under the finger and comes
     * back with a slight spring. Replaces the platform's elevation animator.
     */
    /**
     * A double tap on [bar] calls [reset] (that one setting back to its default); drags and
     * single taps stay the bar's own.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun doubleTapReset(bar: android.widget.SeekBar, reset: () -> Unit) {
        // the second tap is the reset's alone: handed on, the bar would move to the finger after it
        var eaten = false
        val taps = android.view.GestureDetector(bar.context, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: android.view.MotionEvent): Boolean { eaten = true; reset(); return true }
        })
        bar.setOnTouchListener { _, e ->
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) eaten = false
            taps.onTouchEvent(e)
            val swallow = eaten
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP || e.actionMasked == android.view.MotionEvent.ACTION_CANCEL) eaten = false
            swallow
        }
    }

    fun pressable(view: View) {
        val down = android.animation.ObjectAnimator.ofPropertyValuesHolder(
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 0.95f),
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.95f)).setDuration(90)
        val up = android.animation.ObjectAnimator.ofPropertyValuesHolder(
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f),
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f)).setDuration(180).apply {
            interpolator = android.view.animation.OvershootInterpolator(2f)
        }
        view.stateListAnimator = android.animation.StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed), down)
            addState(intArrayOf(), up)
        }
    }

    /**
     * A text button that never cuts its text: no font padding, no vertical padding, centred,
     * one line; the caller's height then fits any system font size.
     */
    fun compact(b: TextView, horizontalDp: Float = 12f) {
        b.includeFontPadding = false
        b.minHeight = 0; b.minimumHeight = 0; b.minWidth = 0; b.minimumWidth = 0
        val h = dp(b.context, horizontalDp)
        b.setPadding(h, 0, h, 0)
        b.gravity = android.view.Gravity.CENTER
        b.isSingleLine = true
        b.ellipsize = android.text.TextUtils.TruncateAt.END
    }

    /** Readouts: tabular figures, so changing numbers keep their width. */
    fun numeric(view: TextView) {
        view.fontFeatureSettings = "tnum"
    }

    /** A control button: surface, medium weight, secondary text until it is on. */
    fun button(b: Button, sizeSp: Float = 13f) {
        b.includeFontPadding = false
        b.background = surface(b.context)
        b.setTextColor(TEXT_2)
        b.textSize = sizeSp
        b.typeface = medium
        b.isAllCaps = false
        b.stateListAnimator = null
        b.elevation = 0f
        numeric(b)
    }

    /** A plain text action (bars, dialogs): no fill. */
    fun textButton(b: Button, sizeSp: Float = 14f) {
        b.includeFontPadding = false
        b.background = surface(b.context, fill = Color.TRANSPARENT)
        b.setTextColor(TEXT)
        b.textSize = sizeSp
        b.typeface = medium
        b.isAllCaps = false
        b.stateListAnimator = null
        b.elevation = 0f
    }

    /** On / off controls: the accent when on, secondary grey when off. */
    fun active(view: TextView, on: Boolean) {
        view.setTextColor(if (on) ACCENT else TEXT_2)
    }

    /** One of a set (a lens): raised surface and accent text when chosen. */
    fun selected(b: Button, chosen: Boolean) {
        b.background = surface(b.context, fill = if (chosen) SURFACE_2 else Color.TRANSPARENT, radiusDp = 18f)
        b.setTextColor(if (chosen) ACCENT else TEXT_2)
    }

    /** Text that only applies when something is on: full when it does, dim when not. */
    fun enabled(view: TextView, on: Boolean, normal: Int = TEXT) {
        view.setTextColor(if (on) normal else TEXT_3)
    }

    /** A section title: small, spaced, grey. */
    fun sectionTitle(view: TextView) {
        view.textSize = 11f
        view.letterSpacing = 0.12f
        view.typeface = medium
        view.setTextColor(TEXT_2)
    }

    fun hairline(context: Context) = View(context).apply { setBackgroundColor(HAIRLINE) }

    /** The shutter, in the theme's metal and finish (see [ShutterFace]). */
    fun shutter(context: Context): Drawable = if (glass && !Skin.active) AppleShutter(context.resources.displayMetrics.density) else ShutterFace(context.resources.displayMetrics.density,
        ShutterFace.materials[palettes.indexOf(palette).coerceIn(0, ShutterFace.materials.lastIndex)])

    /**
     * Apple's shutter. On the dark camera: a white ring, a dark gap, a white disc. On the light grey
     * one: a ring of white frosted glass lifted off the ground by a soft shadow, a fine groove
     * inside it, and a raised white disc lit from above; the disc gives a little while pressed.
     */
    class AppleShutter(private val d: Float) : Drawable() {
        private val light = palette.light
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private var pressed = false
        private var k = 1f
        private var anim: android.animation.ValueAnimator? = null
        override fun isStateful() = true
        override fun onStateChange(state: IntArray): Boolean {
            val now = state.contains(android.R.attr.state_pressed)
            if (now == pressed) return false
            pressed = now
            anim?.cancel()
            anim = android.animation.ValueAnimator.ofFloat(k, if (now) 0.88f else 1f).apply {
                duration = if (now) 90 else 180
                addUpdateListener { k = it.animatedValue as Float; invalidateSelf() }
                start()
            }
            return true
        }
        override fun draw(c: android.graphics.Canvas) {
            val cx = bounds.exactCenterX(); val cy = bounds.exactCenterY()
            val r = minOf(bounds.width(), bounds.height()) / 2f - 1f * d
            if (light) { frosted(c, cx, cy, r - 3f * d); return }
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = 4f * d
            paint.color = 0xffffffff.toInt()
            c.drawCircle(cx, cy, r - 2f * d, paint)
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = if (pressed) 0xffd1d1d6.toInt() else 0xffffffff.toInt()
            c.drawCircle(cx, cy, (r - 7.5f * d) * k, paint)
        }

        private fun frosted(c: android.graphics.Canvas, cx: Float, cy: Float, r: Float) {
            val G = android.graphics.Shader.TileMode.CLAMP
            paint.shader = null; paint.style = android.graphics.Paint.Style.FILL
            // the ring: white glass, lifted
            paint.color = 0x01000000
            paint.setShadowLayer(10f * d, 0f, 4f * d, 0x38000000); c.drawCircle(cx, cy, r, paint)
            paint.setShadowLayer(1.5f * d, 0f, 0.8f * d, 0x26000000); c.drawCircle(cx, cy, r, paint)
            paint.clearShadowLayer()
            paint.color = 0xff000000.toInt() // a shader takes the paint's alpha: full for the fills below
            paint.shader = android.graphics.LinearGradient(0f, cy - r, 0f, cy + r, 0xffffffff.toInt(), 0xfff7f7f9.toInt(), G)
            c.drawCircle(cx, cy, r, paint)
            // its rim catching the light at the top
            paint.style = android.graphics.Paint.Style.STROKE; paint.strokeWidth = 1f * d
            paint.shader = android.graphics.LinearGradient(0f, cy - r, 0f, cy + r, intArrayOf(0xffffffff.toInt(), 0x00ffffff, 0x1a000000), null, G)
            c.drawCircle(cx, cy, r - 0.5f * d, paint)
            // the groove
            val inner = r - 6f * d
            paint.shader = null; paint.strokeWidth = 1.2f * d; paint.color = 0x24000000
            c.drawCircle(cx, cy, inner + 0.6f * d, paint)
            // the disc: raised, lit from above; darker while pressed
            val dr = (inner - 1.5f * d) * k
            paint.style = android.graphics.Paint.Style.FILL; paint.color = 0x01000000
            paint.setShadowLayer(3f * d, 0f, 1.5f * d, 0x40000000); c.drawCircle(cx, cy, dr, paint); paint.clearShadowLayer()
            paint.color = 0xff000000.toInt()
            paint.shader = android.graphics.LinearGradient(0f, cy - dr, 0f, cy + dr,
                if (pressed) intArrayOf(0xffececf0.toInt(), 0xffdcdce1.toInt()) else intArrayOf(0xffffffff.toInt(), 0xfff9f9fb.toInt()), null, G)
            c.drawCircle(cx, cy, dr, paint)
            paint.style = android.graphics.Paint.Style.STROKE; paint.strokeWidth = 0.8f * d
            paint.shader = android.graphics.LinearGradient(0f, cy - dr, 0f, cy + dr, intArrayOf(0xffffffff.toInt(), 0x14000000), null, G)
            c.drawCircle(cx, cy, dr - 0.4f * d, paint)
            paint.shader = null
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    fun slider(seek: SeekBar) {
        seek.progressTintList = ColorStateList.valueOf(TEXT)
        seek.progressBackgroundTintList = ColorStateList.valueOf(HAIRLINE)
        seek.thumbTintList = ColorStateList.valueOf(TEXT)
    }

    fun switch(sw: Switch) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = ColorStateList(states, intArrayOf(TEXT, TEXT_2))
        sw.trackTintList = ColorStateList(states, intArrayOf(ACCENT, HAIRLINE))
    }
}
