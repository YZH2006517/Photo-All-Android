package org.photoall.film.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import org.photoall.film.settings.Settings
import org.photoall.film.settings.SettingsStore
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * 圣诞: one roll of film makes the tree. The viewfinder is a frame of a colour negative, its
 * perforations lit like fairy lights and moving on by a frame with every shot; the shutter is the
 * cartridge's steel end with a star of six iris leaves let into it; snow at the blue hour behind.
 * After the notes on what is new, the film ([Tree]) winds up out of its cartridge into a lit tree.
 *
 * The pictures in assets/christmas are rendered (Blender) for this theme; all else is drawn here.
 */
object Christmas {
    const val NIGHT = 0xff0c2344.toInt()
    const val CREAM = 0xfff8f1e2.toInt()
    const val CANDLE = 0xffffc24a.toInt()
    const val RED = 0xffc8321f.toInt()
    const val INK = 0xff17130d.toInt()
    private const val FILM = 0xffb04a1a.toInt()
    private const val FILM_EDGE = 0xff6f2a0e.toInt()
    private const val PRINT = 0xffffd27a.toInt()

    val palette = Palette("圣诞", NIGHT, 0xff17365f.toInt(), 0xff214679.toInt(), 0xff3b6195.toInt(),
        CREAM, 0xffc6d3e5.toInt(), 0xff8a9fbc.toInt(), CANDLE, INK, 0xd9081730.toInt())

    private fun alpha(color: Int, a: Float) = ((255 * a.coerceIn(0f, 1f)).toInt() shl 24) or (color and 0xffffff)
    private fun ease(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    // ----- the pictures, read when first drawn ------------------------------------------------

    /** Set once at the app's start. */
    lateinit var app: Context

    private fun picture(name: String): Bitmap? = runCatching {
        app.assets.open("christmas/$name").use { BitmapFactory.decodeStream(it) }
    }.getOrNull()
    private val plate by lazy { picture("plate.jpg") }
    private val plateLand by lazy { picture("plate_land.jpg") }
    private val steel by lazy { picture("shutter.png") }
    val cartridge by lazy { picture("can.png") }
    /** Four frames of the negative, their holes lit. */
    val strip by lazy { picture("strip.jpg") }
    /** The counter's figures (Anton, SIL OFL) and the film's edge print. */
    val figures: Typeface by lazy { runCatching { Typeface.createFromAsset(app.assets, "fonts/offline/anton.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD) }
    private val print: Typeface by lazy { runCatching { Typeface.createFromAsset(app.assets, "fonts/edge/texgyreheros-bold.otf") }.getOrDefault(Typeface.DEFAULT_BOLD) }

    // ----- the week it runs -----------------------------------------------------------------

    /** Its place in the theme list, after the palettes and the other styles. */
    val THEME get() = Style.palettes.size + Skin.CHRISTMAS - 1

    /** Here through 31 December 2026 (a week from Christmas Day), by the phone's own clock. */
    val open: Boolean get() = System.currentTimeMillis() < end
    val end: Long get() = java.util.Calendar.getInstance().apply { clear(); set(2027, java.util.Calendar.JANUARY, 1) }.timeInMillis

    private const val ONCE = "christmas_2026_once"

    /**
     * The first start in the week puts it on, the camera's theme and the light table's; once:
     * whoever then picks another keeps that one.
     */
    fun arrive(context: Context) {
        val ui = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
        if (!open || ui.getBoolean(ONCE, false)) return
        SettingsStore(context)[Settings.THEME] = THEME.toFloat()
        context.getSharedPreferences("lightbox", Context.MODE_PRIVATE).edit().putInt("skin", Skin.CHRISTMAS).apply()
        ui.edit().putBoolean(ONCE, true).apply()
    }

    /** Once the week is over: whoever still wears it is put back in 经典. True when something changed. */
    fun expire(context: Context): Boolean {
        if (open) return false
        var changed = false
        val table = context.getSharedPreferences("lightbox", Context.MODE_PRIVATE)
        if (table.getInt("skin", Skin.CAMERA) == Skin.CHRISTMAS) {
            table.edit().putInt("skin", Skin.CAMERA).apply()
            changed = true
        }
        val store = SettingsStore(context)
        if (store[Settings.THEME].toInt() == THEME) {
            store[Settings.THEME] = Settings.CLASSIC_THEME.toFloat()
            changed = true
        }
        return changed
    }

    // ----- the film round the picture ---------------------------------------------------------

    /** The number of the frame in the gate, for the edge print. */
    var frame = 1
    /** The last shot, in [Skin.time]: the film moves on by a frame after it. */
    var shotAt = -10f

    /** The picture and the viewfinder in the window, as the overlay last drew them; empty before that. */
    private val gate = RectF()
    private val finder = RectF()
    private var holed = false

    /** How far the film has still to run, 1..0, after a shot. */
    private fun run(): Float {
        val since = Skin.time - shotAt - 0.12f
        return if (Skin.calm || since < 0f || since > 0.62f) 0f else 1f - ease(since / 0.62f)
    }

    private val film = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lamp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private val src = Rect()

    private fun halo(color: Int): Bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { b ->
        Canvas(b).drawCircle(32f, 32f, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(32f, 32f, 32f, intArrayOf(alpha(color, 0.8f), alpha(color, 0.3f), alpha(color, 0f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        })
    }
    private val warm by lazy { halo(0xffffa83c.toInt()) }
    private val red by lazy { halo(0xffff4a30.toInt()) }

    /** One lit perforation, [w] x [h] round [x],[y]; [n] says which lamp it is. */
    private fun hole(c: Canvas, x: Float, y: Float, w: Float, h: Float, n: Int, time: Float) {
        val isRed = Math.floorMod(n * 5, 8) == 0
        // each lamp breathes on its own; a shot brightens them all
        val since = time - shotAt
        val flare = if (since in 0f..0.8f) 1f - since / 0.8f else 0f
        val lit = (if (Skin.calm) 0.85f else 0.74f + 0.22f * sin(time * 0.9f + n * 2.4f)) + 0.35f * flare
        lamp.alpha = (200 * lit).toInt().coerceIn(0, 255)
        val r = w * (1.12f + 0.25f * flare)
        box.set(x - r, y - r, x + r, y + r)
        c.drawBitmap(if (isRed) red else warm, null, box, lamp)
        lamp.alpha = 255
        ink.style = Paint.Style.FILL
        ink.shader = null
        box.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        ink.color = if (isRed) 0xffff6a48.toInt() else 0xffffd488.toInt()
        c.drawRoundRect(box, h * 0.26f, h * 0.26f, ink)
        box.inset(w * 0.16f, h * 0.18f)
        ink.color = alpha(if (isRed) 0xffd9c8 else 0xfff8e6, 0.85f * lit)
        c.drawRoundRect(box, h * 0.2f, h * 0.2f, ink)
    }

    /** The film's base over [r]: orange mask, its edges deeper, across a strip running up ([up]) or along. */
    private fun base(c: Canvas, r: RectF, from: Float, to: Float, up: Boolean) {
        film.shader = LinearGradient(if (up) from else 0f, if (up) 0f else from, if (up) to else 0f, if (up) 0f else to,
            intArrayOf(FILM_EDGE, FILM, FILM, FILM_EDGE), floatArrayOf(0f, 0.09f, 0.91f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(r, film)
        film.shader = null
    }

    /**
     * Over the viewfinder: the film round the picture in place of the plain mask. [r] is the
     * picture in a view of [w] x [h] whose corner is at [ox],[oy] in the window. 135 has its
     * perforations; roll film (120) has none, only its edge print. True when it covered the mask.
     */
    fun drawGate(c: Canvas, r: RectF, w: Float, h: Float, ox: Float, oy: Float, d: Float, is135: Boolean) {
        gate.set(r); gate.offset(ox, oy)
        finder.set(ox, oy, ox + w, oy + h)
        val up = h >= w
        val band = if (up) r.left else r.top
        holed = is135 && band >= 11 * d
        val screen = if (up) ox * 2 + w else oy * 2 + h
        c.save()
        c.clipRect(0f, 0f, w, h)
        c.save()
        c.clipOutRect(r)
        c.translate(-ox, -oy)
        base(c, finder, 0f, screen, up)
        c.restore()
        if (band >= 11 * d) {
            if (holed) {
                // KS perforations to scale: 2.8 across the film, 1.98 along it, one each 4.75
                val across = min(13 * d, band * 0.62f)
                val along = across * 1.98f / 2.8f
                val pitch = across * 4.75f / 2.8f
                val shift = run() * pitch * 8
                val length = if (up) h else w
                val near = band * 0.5f
                val far = (if (up) w else h) - near
                var k = -9
                while (k * pitch + pitch / 2 + shift < length + pitch) {
                    val at = k * pitch + pitch / 2 + shift
                    if (at > -pitch) {
                        if (up) { hole(c, near, at, across, along, k, Skin.time); hole(c, far, at, across, along, k * 3 + 1, Skin.time) }
                        else { hole(c, at, near, along, across, k, Skin.time); hole(c, at, far, along, across, k * 3 + 1, Skin.time) }
                    }
                    k++
                }
            } else {
                edge(d, 9f)
                for (side in 0..1) {
                    c.save()
                    if (up) { c.translate(if (side == 0) band * 0.5f else w - band * 0.5f, h / 2); c.rotate(if (side == 0) -90f else 90f) }
                    else c.translate(w / 2, if (side == 0) band * 0.5f else h - band * 0.5f)
                    ink.textAlign = Paint.Align.CENTER
                    c.drawText("PHOTO ALL 400     MERRY 12·25     $frame", 0f, 3.2f * d, ink)
                    c.restore()
                }
            }
        }
        // the frame's own edge, a little burnt in
        ink.style = Paint.Style.STROKE
        ink.shader = null
        ink.strokeWidth = 1f * d
        ink.color = 0xb32a0d04.toInt()
        c.drawRect(r, ink)
        ink.style = Paint.Style.FILL
        c.restore()
    }

    private fun edge(d: Float, size: Float) {
        ink.shader = null
        ink.style = Paint.Style.FILL
        ink.typeface = print
        ink.textSize = size * d
        ink.letterSpacing = 0.08f
        ink.color = PRINT
    }

    /** A length of the film as a key's face: [r] rounded by [radius], a lit hole every few dp along both edges. */
    fun tape(c: Canvas, r: RectF, radius: Float, d: Float) {
        c.save()
        c.clipPath(Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) })
        base(c, r, r.top, r.bottom, up = false)
        val pitch = 9 * d
        var x = r.left + (r.width() % pitch) / 2 + pitch / 2
        var k = 0
        while (x < r.right) {
            hole(c, x, r.top + 4.2f * d, 2.7f * d, 3.8f * d, k, 0f)
            hole(c, x, r.bottom - 4.2f * d, 2.7f * d, 3.8f * d, k * 3 + 1, 0f)
            x += pitch; k++
        }
        c.restore()
    }

    // ----- the body: snow at the blue hour, the film running up it --------------------------------

    class Scene(private val d: Float, private val landscape: Boolean) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()
        private val soft by lazy { halo(0xffeaf2ff.toInt()) }

        fun draw(c: Canvas, w: Float, h: Float) {
            if (w <= 0f || h <= 0f) return
            c.drawColor(NIGHT)
            val time = Skin.time
            if (time < shotAt) shotAt = -10f // the clock starts again with each visit
            val sx = -Skin.tiltX * 6 * d
            val sy = Skin.tiltY * 6 * d
            (if (landscape) plateLand else plate)?.let { b ->
                val k = maxOf((w + 12 * d) / b.width, (h + 12 * d) / b.height)
                dst.set(w / 2 - b.width * k / 2 + sx, h / 2 - b.height * k / 2 + sy, w / 2 + b.width * k / 2 + sx, h / 2 + b.height * k / 2 + sy)
                c.drawBitmap(b, null, dst, p)
            }
            snow(c, w, h, time, sx, sy)
            if (landscape) return
            if (w < 300 * d) card(c, w, h) else if (finder.width() > w * 0.5f && finder.top < h * 0.4f) strip(c, w)
        }

        /** Above and below the viewfinder: the frame before this one behind the top bar, the film's end under the picture. */
        private fun strip(c: Canvas, w: Float) {
            val end = finder.bottom + 27 * d
            p.shader = LinearGradient(0f, end, 0f, end + 190 * d, intArrayOf(0xa3040d22.toInt(), 0x8c071a3a.toInt(), 0x66081d40, 0x00081d40), floatArrayOf(0f, 0.2f, 0.62f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(0f, end, w, end + 190 * d, p)
            p.shader = null
            dst.set(0f, 0f, w, end)
            base(c, dst, 0f, w, up = true)
            ink.shader = null
            ink.color = 0x99ffd696.toInt()
            c.drawRect(0f, end - 0.8f * d, w, end, ink)
            val top = finder.top
            // the frame before, negative, moving in from the gate after a shot
            val b = Christmas.strip
            if (b != null && top > 24 * d) {
                val pic = RectF(gate.left, top - 15 * d - gate.height(), gate.right, top - 15 * d)
                c.save()
                c.clipRect(gate.left, 0f, gate.right, top - 15 * d)
                c.translate(pic.centerX(), pic.centerY() + run() * gate.height())
                c.rotate(90f)
                val fr = Math.floorMod(frame, 4)
                src.set((fr * 330 + 9).coerceAtMost(b.width - 313), 48, (fr * 330 + 321).coerceAtMost(b.width), 256)
                box.set(-pic.height() / 2, -pic.width() / 2, pic.height() / 2, pic.width() / 2)
                c.drawBitmap(b, src, box, p)
                c.restore()
                // the top bar's words stay readable over it
                p.shader = LinearGradient(0f, 0f, 0f, top, 0xb8180703.toInt(), 0x59180703, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, top, p)
                p.shader = null
            }
            edge(d, 8.5f)
            ink.textAlign = Paint.Align.LEFT
            // (the top bar's keys lie over the edge above the picture: all of the print is below it)
            c.drawText("$frame    ${frame}A    PHOTO ALL 400    MERRY 12·25", gate.left + 2 * d, finder.bottom + 17 * d, ink)
        }

        /** The theme picker's small card: the same, round its little viewfinder. */
        private fun card(c: Canvas, w: Float, h: Float) {
            dst.set(0f, 0f, w + 8 * d, h * 0.6f)
            base(c, dst, 0f, w + 4 * d, up = true)
            val pitch = 15 * d
            for (k in 0..((h * 0.6f / pitch).toInt())) for (x in floatArrayOf(11.5f * d, w - 6.5f * d))
                hole(c, x, k * pitch + 7 * d, 8.5f * d, 6 * d, k + x.toInt(), Skin.time)
        }

        private fun snow(c: Canvas, w: Float, h: Float, time: Float, sx: Float, sy: Float) = flakes(c, p, dst, soft, d, w, h, time, sx, sy)
    }

    private fun flakes(c: Canvas, p: Paint, dst: RectF, soft: Bitmap, d: Float, w: Float, h: Float, time: Float, sx: Float, sy: Float) {
        for (i in 0 until 40) {
            val z = 0.25f + 0.75f * ((i * 0.377f) % 1f)
            val u = (time * (0.02f + 0.045f * z) + (i * 0.7548f) % 1f) % 1f
            val x = w * ((i * 0.618034f) % 1f) + (8 + 10 * z) * d * sin(time * (0.35f + 0.2f * (i % 4)) + i * 1.9f) + sx * z
            val y = -10 * d + (h + 20 * d) * u + sy * z
            val r = (1.2f + 2.6f * z) * d
            p.alpha = (150 * (0.45f + 0.55f * z)).toInt()
            dst.set(x - r, y - r, x + r, y + r)
            c.drawBitmap(soft, null, dst, p)
        }
        p.alpha = 255
    }

    // ----- the shutter ----------------------------------------------------------------------------

    /** The cartridge's steel end and its star; a shot turns it one leaf on. */
    class Release(private val d: Float) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()

        fun draw(c: Canvas, cx: Float, cy: Float, r: Float, pressed: Boolean, since: Float) {
            val shot = if (since in 0f..0.9f) sin(since / 0.9f * PI.toFloat()) else 0f
            p.shader = RadialGradient(cx, cy, r * 1.2f, intArrayOf(alpha(0xffb450, 0.5f + 0.4f * shot), alpha(0xffa646, 0.26f + 0.3f * shot), 0x00ffa646), floatArrayOf(0f, 0.72f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r * 1.2f, p)
            p.shader = RadialGradient(cx, cy + 3 * d, r, intArrayOf(0x80020814.toInt(), 0x66020814, 0x00020814), floatArrayOf(0f, 0.88f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy + 3 * d, r, p)
            p.shader = null
            val b = steel
            if (b == null) { p.color = CANDLE; c.drawCircle(cx, cy, r * 0.9f, p); return }
            // the picture's own margin round the steel
            val k = r * 1.04f
            dst.set(cx - k, cy - k, cx + k, cy + k)
            c.drawBitmap(b, null, dst, p)
            if (since in 0f..0.6f) {
                // turned a leaf on: the turning one gives way to the one at rest, their light the same
                val u = since / 0.6f
                c.save()
                c.rotate(-60f * (1 - ease(u)), cx, cy)
                p.alpha = (255 * (1 - u * u)).toInt()
                c.drawBitmap(b, null, dst, p)
                p.alpha = 255
                c.restore()
            }
            if (pressed) { p.color = 0x40020814; c.drawCircle(cx, cy, r * 0.93f, p); p.color = 0xff000000.toInt() }
        }
    }

    // ----- keys and panels --------------------------------------------------------------------------

    /** Dark blue enamel (the cartridge's red once [chosen]) in a rim of steel. */
    fun enamel(c: Canvas, p: Paint, r: RectF, radius: Float, d: Float, pressed: Boolean, chosen: Boolean = false) {
        p.style = Paint.Style.FILL
        p.color = 0xff000000.toInt()
        val top = if (chosen) 0xffd9432e.toInt() else if (pressed) 0xff13233c.toInt() else 0xff28405f.toInt()
        val bottom = if (chosen) 0xff9c2113.toInt() else if (pressed) 0xff0a1526.toInt() else 0xff0e1b30.toInt()
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, top, bottom, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, radius, radius, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.4f * d
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, intArrayOf(0xffe3e9f1.toInt(), 0xff9aa7b9.toInt(), 0xff55647b.toInt(), 0xff8f9db0.toInt()),
            floatArrayOf(0f, 0.35f, 0.8f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, radius, radius, p)
        p.shader = null
        p.style = Paint.Style.FILL
    }

    /**
     * A panel on the snow without a cut edge: smoked blue that thins out over its last few dp.
     * [ruler]: only a shade behind the ticks, gone at both ends. Made once for its size.
     */
    class Pane(private val d: Float, private val ruler: Boolean) : android.graphics.drawable.Drawable() {
        private val p = Paint(Paint.FILTER_BITMAP_FLAG)
        private var made: Bitmap? = null

        override fun draw(canvas: Canvas) {
            val w = bounds.width(); val h = bounds.height()
            if (w <= 0 || h <= 0) return
            val b = made?.takeIf { it.width == w && it.height == h } ?: make(w, h).also { made = it }
            canvas.drawBitmap(b, bounds.left.toFloat(), bounds.top.toFloat(), p)
        }

        private fun make(w: Int, h: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b)
            val soft = if (ruler) 5 * d else 4.5f * d
            val q = Paint(Paint.ANTI_ALIAS_FLAG)
            // the blur reaches out as far as the shape is drawn in: nothing is cut at the view's edge
            q.maskFilter = android.graphics.BlurMaskFilter(soft, android.graphics.BlurMaskFilter.Blur.NORMAL)
            q.shader = if (ruler) LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(0x000b2145, 0x8c0b2145.toInt(), 0x8c0b2145.toInt(), 0x000b2145), floatArrayOf(0f, 0.28f, 0.72f, 1f), Shader.TileMode.CLAMP)
            else LinearGradient(0f, 0f, 0f, h.toFloat(), 0xa3143058.toInt(), 0x94091c3c.toInt(), Shader.TileMode.CLAMP)
            val r = RectF(soft, soft, w - soft, h - soft)
            val k = if (ruler) r.height() / 2 else 14 * d
            c.drawRoundRect(r, k, k, q)
            if (ruler) return@also
            // light caught along the top, fading down the sides
            q.maskFilter = android.graphics.BlurMaskFilter(0.8f * d, android.graphics.BlurMaskFilter.Blur.NORMAL)
            q.style = Paint.Style.STROKE
            q.strokeWidth = 0.8f * d
            q.shader = LinearGradient(0f, r.top, 0f, r.bottom, intArrayOf(0x4ddfeaff, 0x14dfeaff, 0x00dfeaff), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
            r.inset(-1.5f * d, -1.5f * d)
            c.drawRoundRect(r, k, k, q)
        }

        override fun setAlpha(alpha: Int) { p.alpha = alpha }
        override fun setColorFilter(f: android.graphics.ColorFilter?) { p.colorFilter = f }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    // ----- a shot, over the picture for an instant ------------------------------------------------

    /** The lamps flare: warm light in from the film's two edges, the picture's middle left clear. */
    fun flare(c: Canvas, p: Paint, w: Float, h: Float, glow: Float) {
        p.style = Paint.Style.FILL
        p.color = 0xff000000.toInt()
        val up = h >= w
        val stops = floatArrayOf(0f, 0.3f, 0.7f, 1f)
        val tones = intArrayOf(alpha(0xffb95c, 0.8f * glow), alpha(0xffa040, 0.12f * glow), alpha(0xffa040, 0.12f * glow), alpha(0xffb95c, 0.8f * glow))
        p.shader = LinearGradient(0f, 0f, if (up) w else 0f, if (up) 0f else h, tones, stops, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
    }

    // ----- the change of theme ----------------------------------------------------------------------

    /** The old screen is the frame just taken: the film closes round it and carries it up and away. */
    fun wind(c: Canvas, p: Paint, old: Bitmap, dst: RectF, d: Float, t: Float) {
        val w = dst.width(); val h = dst.height()
        val side = 28 * d * ease(t / 0.22f)
        val gap = 34 * d
        val y = -ease((t - 0.2f) / 0.8f) * (h + gap)
        c.save()
        c.translate(0f, y)
        box.set(0f, 0f, w, h + gap)
        base(c, box, 0f, w, up = true)
        val inset = side / w
        val pic = RectF(side, h * inset, w - side, h * (1 - inset))
        c.drawBitmap(old, null, pic, p)
        val pitch = 22 * d
        var k = 0
        while (k * pitch < h + gap) {
            for (s in 0..1) hole(c, if (s == 0) side - 14 * d else w - side + 14 * d, k * pitch + pitch / 2, 13 * d, 9.2f * d, if (s == 0) k else k * 3 + 1, Skin.time)
            k++
        }
        edge(d, 10f)
        ink.textAlign = Paint.Align.LEFT
        c.drawText("PHOTO ALL 400", 36 * d, h + 20 * d, ink)
        ink.textAlign = Paint.Align.RIGHT
        c.drawText("MERRY 12·25", w - 36 * d, h + 20 * d, ink)
        c.restore()
    }

    /** The night's snow filling a page: the light table's ground. */
    fun ground(c: Canvas, w: Float, h: Float) {
        val b = (if (w > h) plateLand else plate) ?: return
        val k = maxOf(w / b.width, h / b.height)
        box.set(w / 2 - b.width * k / 2, h / 2 - b.height * k / 2, w / 2 + b.width * k / 2, h / 2 + b.height * k / 2)
        c.drawBitmap(b, null, box, lamp)
    }

    // ----- the film after the notes ---------------------------------------------------------------

    private const val FILM_SEEN = "christmas_2026_film"

    /** The notes come up once more in the week, with 圣诞 among them and the film after them. */
    fun due(context: Context) = open && !context.getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean(FILM_SEEN, false)
    fun shown(context: Context) {
        if (open) context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putBoolean(FILM_SEEN, true).apply()
    }

    /** The film plays after the notes: in the week, unless the system's animations are off. */
    val plays: Boolean get() = open && android.animation.ValueAnimator.areAnimatorsEnabled()

    /** The home screen wears it for as long as the app does. */
    fun worn(context: Context) = open && SettingsStore(context)[Settings.THEME].toInt() == THEME

    /** The film's first picture: it stands in until the player's own is there. */
    private val first by lazy { picture("tree.jpg") }
    /** Reads the film's pictures ahead, off the main thread. */
    fun warm() { if (open) kotlin.concurrent.thread(name = "christmas-warm") { first?.prepareToDraw(); plate } }

    /** The film's last picture against [plate]: the same snow, this much nearer, about this point. */
    const val NEAR = 1.14f
    const val NEAR_Y = 0.43f

    /**
     * The film winds up out of its cartridge into a tree and lights. Read ahead when it is added;
     * [enter] fades it in on its first picture and runs it. Near its end, or at a touch, it goes: it
     * draws back while it thins out, and [leaving] gets the way gone, 0..1, for what comes after it.
     *
     * Its music (Deck the Halls, traditional; arranged and made for it) runs on past the last picture
     * and rings out over what follows; at a touch it fades. It goes by the media volume alone, as a video does,
     * whatever the ringer is set to.
     */
    class Tree(context: Context, private val leaving: (Float) -> Unit = {}, private val done: (Tree) -> Unit) :
        FrameLayout(context), TextureView.SurfaceTextureListener {
        private val d = resources.displayMetrics.density
        private val view = TextureView(context)
        private val skip = android.widget.TextView(context)
        private var player: MediaPlayer? = null
        private var surface: Surface? = null
        private var ready = false
        private var entered = false
        private var going = false
        private var over = false
        private val feather = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        private val still = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()

        init {
            alpha = 0f
            contentDescription = "圣诞快乐"
            view.isOpaque = false
            view.surfaceTextureListener = this
            addView(view, LayoutParams(-1, -1))
            skip.apply {
                text = "跳过"
                textSize = 13f
                setTextColor(0xccf8f1e2.toInt())
                setPadding((18 * d).toInt(), (12 * d).toInt(), (18 * d).toInt(), (12 * d).toInt())
                alpha = 0f
                setOnClickListener { leave() }
            }
            addView(skip, LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.END))
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                (skip.layoutParams as LayoutParams).let { it.topMargin = bars.top; it.rightMargin = bars.right; skip.layoutParams = it }
                insets
            }
            setOnClickListener { if (skip.alpha > 0.1f) leave() } // (not the tap that closed the notes, twice)
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); requestApplyInsets() }

        /** Where the cartridge stands in the first picture. */
        fun cartridge(w: Float, h: Float): RectF {
            place(w, h)
            return RectF(dst.left + dst.width() * 0.13f, dst.top + dst.height() * 0.285f, dst.left + dst.width() * 0.87f, dst.top + dst.height() * 0.78f)
        }

        fun enter(delay: Long, ms: Long) {
            animate().alpha(1f).setStartDelay(delay).setDuration(ms).setInterpolator(android.view.animation.DecelerateInterpolator())
                .withEndAction { entered = true; run() }.start()
            skip.animate().alpha(1f).setStartDelay(delay + ms + 900).setDuration(500).start()
            postDelayed({ if ((player?.let { p -> runCatching { p.currentPosition }.getOrDefault(0) } ?: 0) == 0) leave() }, delay + ms + 3000)
        }

        private fun run() {
            if (!ready || !entered || going) return
            runCatching {
                loud = 1f
                player?.setVolume(loud, loud)
                player?.start()
            }.onFailure { leave() }
            postOnAnimation(watch)
        }

        /** It starts to go while it still moves: no picture stands still in between. */
        private val watch = object : Runnable {
            override fun run() {
                val p = player ?: return
                if (going) return
                if (runCatching { p.currentPosition }.getOrDefault(FILM_MS) > FILM_MS - 450) leave() else postOnAnimation(this)
            }
        }

        fun leave() {
            if (going) return
            going = true
            isClickable = false
            skip.animate().cancel()
            skip.visibility = GONE
            animate().cancel()
            val near = player?.let { runCatching { it.currentPosition > 8500 }.getOrDefault(false) } ?: false
            hush(near)
            pivotX = width / 2f
            pivotY = height * NEAR_Y
            val from = alpha
            invalidate()
            android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1250
                interpolator = null
                val glide = android.view.animation.PathInterpolator(0.4f, 0f, 0.1f, 1f)
                addUpdateListener {
                    val t = it.animatedValue as Float
                    val e = glide.getInterpolation(t)
                    val k = if (near) 1f + (1f / NEAR - 1f) * e else 1f
                    scaleX = k; scaleY = k
                    alpha = from * (1f - ease((t - 0.08f) / 0.62f))
                    leaving(if (near) e else 1f)
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) { finish() }
                })
                start()
            }
        }

        private fun finish() {
            if (over) return
            over = true
            release()
            done(this)
        }

        /** The music outlives the picture: it rings to its end by itself, or fades within a second. */
        private fun hush(rings: Boolean) {
            val p = player ?: return
            if (!entered || loud == 0f) return
            player = null
            echo = p
            if (rings) { p.setOnCompletionListener { quiet() }; return }
            android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 900
                addUpdateListener { val v = it.animatedValue as Float; runCatching { p.setVolume(v * v, v * v) } }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) { quiet() }
                })
                start()
            }
        }

        private var loud = 0f
        private fun quiet() {
            echo?.let { runCatching { it.release() } }
            echo = null
        }

        /** Out of sight (another app, the screen off): no music from nowhere. */
        override fun onWindowVisibilityChanged(v: Int) {
            super.onWindowVisibilityChanged(v)
            if (v == VISIBLE || windowVisibility == VISIBLE) return // (also told so when it is only taken off its window)
            quiet()
            if (entered && !going) { runCatching { player?.setVolume(0f, 0f) }; loud = 0f; leave() }
        }

        private fun release() {
            player?.let { runCatching { it.release() } }
            player = null
            runCatching { echo?.setSurface(null) }
            surface?.release()
            surface = null
        }

        override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
            val s = Surface(st).also { surface = it }
            runCatching {
                player = MediaPlayer().apply {
                    context.assets.openFd("christmas/tree.mp4").use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                    setSurface(s)
                    setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    setVolume(0f, 0f)
                    setOnVideoSizeChangedListener { _, _, _ -> fit() }
                    setOnPreparedListener { ready = true; fit(); this@Tree.run() }
                    setOnCompletionListener { leave() }
                    setOnErrorListener { _, _, _ -> if (entered) leave(); true }
                    prepareAsync()
                }
            }
        }

        /** Upright: fills the screen. Sideways: its full height, the same snow running on either side. */
        private fun place(w: Float, h: Float) {
            val k = if (w > h) h / FILM_H else maxOf(w / FILM_W, h / FILM_H)
            dst.set(w / 2 - FILM_W * k / 2, h / 2 - FILM_H * k / 2, w / 2 + FILM_W * k / 2, h / 2 + FILM_H * k / 2)
        }

        private fun fit() {
            if (width == 0 || height == 0) return
            place(width.toFloat(), height.toFloat())
            view.setTransform(Matrix().apply { setScale(dst.width() / width, dst.height() / height, width / 2f, height / 2f) })
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); fit() }

        override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
            if (child !== view) return super.drawChild(canvas, child, drawingTime)
            val w = width.toFloat(); val h = height.toFloat()
            place(w, h)
            val wide = w > h
            if (!wide && !going) {
                first?.let { canvas.drawBitmap(it, null, dst, still) }
                return super.drawChild(canvas, child, drawingTime)
            }
            if (wide) ground(canvas, w, h)
            val l = if (wide) dst.left else 0f; val r = if (wide) dst.right else w
            val n = canvas.saveLayer(l, 0f, r, h, null)
            first?.let { canvas.drawBitmap(it, null, dst, still) }
            val more = super.drawChild(canvas, child, drawingTime)
            fun soft(x: Float, y: Float, f: Float) {
                feather.shader = LinearGradient(if (x > 0) l else 0f, 0f, if (x > 0) r else 0f, y * h, intArrayOf(0, 0xff000000.toInt(), 0xff000000.toInt(), 0), floatArrayOf(0f, f, 1f - f, 1f), Shader.TileMode.CLAMP)
                canvas.drawRect(l, 0f, r, h, feather)
            }
            soft(1f, 0f, if (wide) 0.16f else 0.1f)
            // drawing back, it uncovers the same snow and sky round its edges
            if (!wide) soft(0f, 1f, 0.08f)
            canvas.restoreToCount(n)
            return more
        }

        override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) = fit()
        override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean { release(); return true }
        override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); over = true; release() }
    }

    /** The music still ringing after its film has gone; held here, or it would be collected. */
    private var echo: MediaPlayer? = null
    private const val FILM_W = 720f
    private const val FILM_H = 1560f
    private const val FILM_MS = 11040

    // ----- the home screen ------------------------------------------------------------------------

    /** The snow falling behind the home screen's cards; thirty times a second is enough for it. */
    class Snowfall(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()
        private val soft by lazy { halo(0xffeaf2ff.toInt()) }
        private val next = Runnable { invalidate() }
        /** Stands while it cannot be seen. */
        var falling = true
            set(v) { if (field != v) { field = v; invalidate() } }

        override fun onDraw(c: Canvas) {
            flakes(c, p, dst, soft, d, width.toFloat(), height.toFloat(), (android.os.SystemClock.uptimeMillis() % 100_000_000L) / 1000f, 0f, 0f)
            removeCallbacks(next)
            if (falling && isShown && android.animation.ValueAnimator.areAnimatorsEnabled()) postDelayed(next, 33)
        }
        override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); if (v == VISIBLE) invalidate() }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(next) }
    }

    /** The home screen's sheets: a light field of snow, a little candle light on it. */
    fun drift(c: Canvas, w: Float, h: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0xfff6f9fd.toInt(), 0xffe9eff7.toInt(), 0xffdbe4f0.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        for ((x, y, r) in listOf(Triple(0.86f, 0.1f, 0.6f), Triple(0.1f, 0.62f, 0.7f))) {
            p.shader = RadialGradient(w * x, h * y, w * r, 0x52ffd79a, 0x00ffd79a, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
        }
    }

    /** The home screen as it was, over the new one for a moment when it changes. */
    var before: Bitmap? = null
}
