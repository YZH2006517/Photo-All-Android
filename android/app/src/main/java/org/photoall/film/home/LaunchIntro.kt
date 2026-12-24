package org.photoall.film.home

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import org.photoall.film.settings.WhatsNewActivity
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.OneMoreGlass
import org.photoall.film.ui.Space
import org.photoall.film.ui.TechText
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.photoall.film.ui.hapticFeedback

/**
 * 更新介绍: the first time the app opens after an install or an update, over the home screen.
 *
 * One unbroken movement from the icon screen on: the icon screen's icon is handed to a copy
 * beneath it while its ground thins out over the home screen, which frosts; the copy draws out
 * into a small plain card, 「Photo All · V 0.5.1」; the card gathers itself (squeezes, trembles,
 * a warm glow builds, the ticks come faster); then 啵 — a sound, a knock, a ring and a spray of
 * droplets — and it is liquid glass (OneMoreGlass `GlassCard`), which opens out into this
 * version's changes, card after card, with the `GlassActionButton` last. 「开始使用」 or back
 * folds it away and the frost clears.
 */
private const val CARD_W = 300f
private const val CARD_H = 172f
/** The card's corner, plain and glass alike. */
private const val CARD_R = 28f

class LaunchIntro(
    private val activity: ComponentActivity,
    private val blurTarget: View,
    /** 圣诞: what the home screen does round the film. */
    private val stage: Stage? = null,
    private val onDone: () -> Unit = {},
) {
    interface Stage {
        /** Nothing moves on the home screen while it lies frosted: every change under the frost is the whole frost again. */
        fun still(on: Boolean)
        /** The changes stand still, being read: the time for work that would hold a frame up. */
        fun reading()
        /** The film covers it: everything but the ground goes. */
        fun clear()
        /** The film goes, 0..1: the ground draws back with it, and the cards come up out of the snow. */
        fun back(t: Float)
        fun landed()
    }

    private var tree: org.photoall.film.ui.Christmas.Tree? = null
    private val d = activity.resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).roundToInt()
    private fun sp(step: Int) = dp(step.toFloat())
    private val ease = PathInterpolator(0.32f, 0.72f, 0f, 1f)
    private val easeIn = PathInterpolator(0.55f, 0f, 0.85f, 0.4f)

    private val ink = 0xff0b0b0c.toInt()
    private val ink2 = 0xff5a5a62.toInt()
    private val obsidian = 0xff171717.toInt()
    private val amber = 0xffe8a33d.toInt()

    private val host: FrameLayout = activity.findViewById(android.R.id.content)
    private val overlay = FrameLayout(activity).apply { clipChildren = false; clipToPadding = false; isClickable = true }
    private val canBlur = Build.VERSION.SDK_INT >= 31
    private val wash = View(activity).apply { setBackgroundColor(if (canBlur) 0x59f3f3f6 else 0xd9f3f3f6.toInt()) }
    private val halo = Halo(activity)
    private val wave = Wave(activity)
    private val sparks = Sparks(activity)
    private val iconCopy = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_XY }

    /** What moves: its bounds are animated; the plain card and the glass sit in it. */
    private val shell = FrameLayout(activity).apply { clipChildren = false; clipToPadding = false }
    private val plainGround = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = CARD_R * d }
    private val plain = FrameLayout(activity).apply { background = plainGround; elevation = 14f * d; clipToOutline = true }
    private val glass = OneMoreGlass.card(activity, radiusDp = CARD_R, tintAlpha = 0.8f, interactive = false)
    /** The card's face: labels, the moving word; above both the plain card and the glass. */
    private val tech = TechText(activity).apply { fontSize = 58f * d }
    private lateinit var face: FrameLayout
    private val faceBits = mutableListOf<View>()
    private lateinit var panel: LinearLayout

    // The glass opens (and closes) as a round-cornered window moving over itself at its full size:
    // nothing is laid out and no glass is worked out anew on the way.
    private val cut = android.graphics.Rect()
    private val edge = Edge(activity, cut).apply { visibility = View.GONE; elevation = 12f * d }
    private fun window(r: RectF) {
        val at = shell.layoutParams as FrameLayout.LayoutParams
        cut.set((r.left - at.leftMargin).roundToInt(), (r.top - at.topMargin).roundToInt(), (r.right - at.leftMargin).roundToInt(), (r.bottom - at.topMargin).roundToInt())
        glass.invalidateOutline()
        edge.invalidate()
        // the changes hang from its top corner, never cut by it
        panel.translationX = cut.left.toFloat(); panel.translationY = cut.top.toFloat()
    }
    private fun cutting(on: Boolean) {
        glass.clipToOutline = on
        glass.elevation = if (on) 9f * d else 0f
        edge.animate().cancel()
        if (on) { edge.alpha = 1f; edge.visibility = View.VISIBLE }
        else edge.animate().alpha(0f).setDuration(200L).withEndAction { edge.visibility = View.GONE }.start()
    }
    private lateinit var items: LinearLayout
    private lateinit var cta: View

    private var blur = 0f
    private var started = false
    private var leaving = false
    private var opened = false
    private var sound: PopSound? = null
    private val back = object : OnBackPressedCallback(true) { override fun handleOnBackPressed() { if (leaving) tree?.leave() else leave() } }

    // ---- the way in ------------------------------------------------------------------------

    /** From the system's icon screen: its icon becomes our card without a cut. */
    @android.annotation.TargetApi(31)
    fun startFromSplash(splash: android.window.SplashScreenView) {
        if (started) { splash.remove(); return }
        started = true
        attach(fromSplash = true)
        val icon = splash.iconView
        var from: RectF? = null
        if (icon != null && icon.width > 0 && icon.height > 0) {
            val at = IntArray(2); icon.getLocationOnScreen(at)
            val base = IntArray(2); host.getLocationOnScreen(base)
            from = RectF((at[0] - base[0]).toFloat(), (at[1] - base[1]).toFloat(),
                (at[0] - base[0] + icon.width).toFloat(), (at[1] - base[1] + icon.height).toFloat())
            runCatching {
                Bitmap.createBitmap(icon.width, icon.height, Bitmap.Config.ARGB_8888).also { icon.draw(Canvas(it)) }
            }.getOrNull()?.let { iconCopy.setImageBitmap(it) }
        }
        // the home screen's first frames are heavy: the icon screen stays up until frames run
        // smoothly, so not one step of the morph is dropped; then its ground thins out over the
        // frosting home while its icon, now our copy beneath, draws out into the card
        whenSmooth {
            splash.animate().alpha(0f).setDuration(420L).setInterpolator(ease).withEndAction { splash.remove() }.start()
            morph(from)
        }
    }

    /** Runs [then] once three frames in a row come within 25 ms of each other (or after 1.6 s). */
    private fun whenSmooth(then: () -> Unit) {
        val ch = android.view.Choreographer.getInstance()
        val t0 = System.nanoTime()
        var last = 0L; var good = 0
        ch.postFrameCallback(object : android.view.Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                if (last != 0L) good = if (now - last < 25_000_000L) good + 1 else 0
                last = now
                if (good >= 3 || now - t0 > 1_600_000_000L) {
                    if (org.photoall.film.BuildConfig.DEBUG) {
                        android.util.Log.d("LaunchIntro", "smooth after ${(System.nanoTime() - t0) / 1_000_000} ms")
                    }
                    then()
                } else ch.postFrameCallback(this)
            }
        })
    }

    /** No icon screen to come from (an older Android, or none shown): the card rises by itself. */
    fun start() {
        if (started) return
        started = true
        attach(fromSplash = false)
        whenSmooth {
            wash.animate().alpha(1f).setDuration(520L).setInterpolator(ease).start()
            animateBlur(to = 26f * d, ms = 620L)
            morph(null)
        }
    }

    private fun attach(fromSplash: Boolean) {
        WhatsNewActivity.markSeen(activity)
        org.photoall.film.ui.Christmas.warm()
        stage?.still(true)
        host.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(wash, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(halo, FrameLayout.LayoutParams(dp(380f), dp(380f), Gravity.TOP or Gravity.START))
        overlay.addView(wave, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(shell, FrameLayout.LayoutParams(0, 0, Gravity.TOP or Gravity.START))
        overlay.addView(sparks, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(iconCopy, FrameLayout.LayoutParams(0, 0, Gravity.TOP or Gravity.START))
        shell.addView(glass, FrameLayout.LayoutParams(-1, -1))
        shell.addView(edge, FrameLayout.LayoutParams(-1, -1))
        glass.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { if (!cut.isEmpty) o.setRoundRect(cut, CARD_R * d) }
        }
        shell.addView(plain, FrameLayout.LayoutParams(-1, -1))
        plain.addView(Drafting(activity) { plainGround.cornerRadius }, FrameLayout.LayoutParams(-1, -1))
        face = buildFace().apply { elevation = 15f * d }
        shell.addView(face, FrameLayout.LayoutParams(dp(CARD_W), dp(CARD_H), Gravity.CENTER))
        buildPanel()
        glass.alpha = 0f
        halo.alpha = 0f
        activity.onBackPressedDispatcher.addCallback(activity, back)
        // the home screen is frosted already when the icon screen thins out over it: a frost that
        // deepens is worked out anew in every frame, just when the card draws out
        wash.alpha = if (fromSplash) 1f else 0f
        if (fromSplash && canBlur) {
            blur = 26f * d
            val fx = RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
            blurTargets().forEach { it.setRenderEffect(fx) }
        }
    }

    private fun mono(t: String, size: Float, color: Int) = TextView(activity).apply {
        text = t; textSize = size; setTextColor(color); typeface = Typeface.MONOSPACE; letterSpacing = 0.14f; maxLines = 1
    }

    /** A type specimen card: labels at the corners, the word in the middle, a version tag. */
    private fun buildFace() = FrameLayout(activity).apply {
        clipChildren = false; clipToPadding = false
        setPadding(sp(Space.XXL), sp(Space.L), sp(Space.XXL), sp(Space.L))
        addView(tech, FrameLayout.LayoutParams(-1, dp(104f), Gravity.CENTER))
        val tl = mono("SPECIMEN · 01", 8.5f, ink2)
        val tr = TextView(activity).apply {
            text = "V ${WhatsNewActivity.VERSION}"; textSize = 10f; setTextColor(Color.WHITE); maxLines = 1
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); letterSpacing = 0.12f
            setPadding(sp(Space.S), dp(2f), sp(Space.S), dp(2f))
            background = GradientDrawable().apply { cornerRadius = 999f * d; setColor(obsidian) }
        }
        val bl = mono("FILM ENGINE · BUILD ${org.photoall.film.BuildConfig.VERSION_CODE}", 8f, ink2)
        val br = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(View(activity).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(amber) } },
                LinearLayout.LayoutParams(dp(6f), dp(6f)).apply { marginEnd = sp(Space.XS) })
            addView(mono("NEW", 8f, ink))
        }
        addView(tl, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        addView(tr, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        addView(bl, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
        addView(br, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END))
        faceBits += listOf(tl, tr, bl, br)
        for (v in faceBits) v.alpha = 0f
    }

    /**
     * The plain card's paper: a dot grid, and corner marks that run concentric with the card's
     * own round corners (inset, with the radius less the inset), never square against a curve.
     */
    private class Drafting(c: Context, private val radius: () -> Float) : View(c) {
        private val d = c.resources.displayMetrics.density
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1f0b0b0c }
        private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = 0x4d0b0b0c; strokeWidth = 1.2f * d; strokeCap = Paint.Cap.ROUND
        }
        private val path = android.graphics.Path()
        private val arc = RectF()
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val R = radius().coerceAtMost(min(w, h) / 2f)
            val m = 7f * d
            val r = (R - m).coerceAtLeast(1f)
            val tail = 7f * d
            // dots only inside the inner rounded field, clear of the corners' curve
            val step = 12f * d
            canvas.save()
            path.reset(); path.addRoundRect(m, m, w - m, h - m, r, r, android.graphics.Path.Direction.CW)
            canvas.clipPath(path)
            var y = step
            while (y < h) { var x = step; while (x < w) { canvas.drawCircle(x, y, 0.8f * d, dot); x += step }; y += step }
            canvas.restore()
            // four corner marks: a short straight, the quarter arc, a short straight
            path.reset()
            arc.set(m, m, m + 2 * r, m + 2 * r)
            path.moveTo(m, m + r + tail); path.arcTo(arc, 180f, 90f); path.lineTo(m + r + tail, m)
            arc.set(w - m - 2 * r, m, w - m, m + 2 * r)
            path.moveTo(w - m - r - tail, m); path.arcTo(arc, 270f, 90f); path.lineTo(w - m, m + r + tail)
            arc.set(w - m - 2 * r, h - m - 2 * r, w - m, h - m)
            path.moveTo(w - m, h - m - r - tail); path.arcTo(arc, 0f, 90f); path.lineTo(w - m - r - tail, h - m)
            arc.set(m, h - m - 2 * r, m + 2 * r, h - m)
            path.moveTo(m + r + tail, h - m); path.arcTo(arc, 90f, 90f); path.lineTo(m, h - m - r - tail)
            canvas.drawPath(path, mark)
        }
    }

    // ---- geometry ----------------------------------------------------------------------------

    private fun insets(): android.graphics.Insets =
        host.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            ?: android.graphics.Insets.NONE

    /** The small card: centred, a little above the middle. */
    private fun cardRect(): RectF {
        val w = dp(CARD_W).toFloat(); val h = dp(CARD_H).toFloat()
        val cx = host.width / 2f; val cy = host.height * 0.45f
        return RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    /** The opened card: the page less its gutters and bars. */
    private fun panelRect(): RectF {
        val i = insets()
        return RectF((i.left + sp(Space.GUTTER)).toFloat(), (i.top + sp(Space.XXXL)).toFloat(),
            (host.width - i.right - sp(Space.GUTTER)).toFloat(), (host.height - i.bottom - sp(Space.XXL)).toFloat())
    }

    private fun place(v: View, r: RectF) {
        val lp = v.layoutParams as FrameLayout.LayoutParams
        lp.leftMargin = r.left.roundToInt(); lp.topMargin = r.top.roundToInt()
        lp.width = r.width().roundToInt().coerceAtLeast(1); lp.height = r.height().roundToInt().coerceAtLeast(1)
        v.layoutParams = lp
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun lerp(a: RectF, b: RectF, t: Float) = RectF(lerp(a.left, b.left, t), lerp(a.top, b.top, t), lerp(a.right, b.right, t), lerp(a.bottom, b.bottom, t))
    private fun phase(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)

    /** For measuring on a phone: when each step begins (debug builds). */
    private fun mark(step: String) {
        if (org.photoall.film.BuildConfig.DEBUG) android.util.Log.d("LaunchIntro", "step $step at ${System.nanoTime()}")
    }

    // ---- 1. the icon draws out into the small card ---------------------------------------------

    private fun morph(from: RectF?) {
        mark("morph")
        host.post {
            val card = cardRect()
            if (from == null) {
                iconCopy.visibility = View.GONE
                place(shell, card)
                shell.alpha = 0f; shell.scaleX = 0.6f; shell.scaleY = 0.6f
                shell.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(520L)
                    .setInterpolator(OvershootInterpolator(1.6f)).start()
                shell.postDelayed({ specimen() }, 420L)
                return@post
            }
            place(iconCopy, from)
            place(shell, from)
            face.alpha = 0f
            val r0 = from.width() * 0.3f
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 600L
                interpolator = ease
                addUpdateListener {
                    val t = it.animatedValue as Float
                    val r = lerp(from, card, t)
                    place(shell, r)
                    plainGround.cornerRadius = lerp(r0, CARD_R * d, t); plain.invalidateOutline()
                    // the copy of the icon rides along the card's centre and melts into it
                    iconCopy.translationX = r.centerX() - from.centerX()
                    iconCopy.translationY = r.centerY() - from.centerY()
                    val s = lerp(1f, 0.62f, t)
                    iconCopy.scaleX = s; iconCopy.scaleY = s
                    iconCopy.alpha = 1f - phase(t, 0f, 0.5f)
                    // the face rides at the card's scale as it grows
                    val fs = r.width() / card.width()
                    face.scaleX = fs; face.scaleY = r.height() / card.height()
                    face.alpha = phase(t, 0.55f, 1f)
                    // the word starts its lines as the card lands
                    if (t > 0.78f && !specimenStarted) specimen()
                }
                doOnEnd { iconCopy.visibility = View.GONE; face.scaleX = 1f; face.scaleY = 1f; face.alpha = 1f; specimen() }
                start()
            }
        }
    }

    // ---- 2. the word draws itself ----------------------------------------------------------

    private var specimenStarted = false

    private fun specimen() {
        if (specimenStarted || leaving) return
        specimenStarted = true
        mark("word")
        tech.playIntro(1.25f, sweepAfter = true)
        faceBits.forEachIndexed { i, v ->
            v.translationY = (if (i < 2) -1 else 1) * dp(6f).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(120L + 90L * i).setDuration(420L).setInterpolator(ease).start()
        }
        shell.postDelayed({ prepare() }, 700L)
        shell.postDelayed({ charge() }, 1750L)
    }

    /**
     * While the word draws itself: the glass and the changes are drawn once already, behind the plain
     * card and too faint to see, so that at the pop and at the opening they are only shown.
     */
    private fun prepare() {
        if (leaving) return
        val r = panelRect()
        panel.layoutParams = panel.layoutParams.apply { width = r.width().roundToInt(); height = r.height().roundToInt() }
        panel.alpha = 0.004f
        panel.visibility = View.VISIBLE
        shell.postDelayed({ if (!leaving && !opened) glass.alpha = 0.01f }, 250L) // (the two apart: each takes a frame)
    }

    // ---- 3. 蓄力: it gathers itself --------------------------------------------------------------

    private fun charge() {
        if (leaving) return
        mark("charge")
        sound = PopSound(activity)
        val card = cardRect()
        place(halo, RectF(card.centerX() - dp(190f), card.centerY() - dp(190f), card.centerX() + dp(190f), card.centerY() + dp(190f)))
        var ticks = 0
        tech.sweep(true, 4f)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000L
            interpolator = null
            addUpdateListener {
                val p = it.animatedValue as Float
                val e = easeIn.getInterpolation(p)
                shell.scaleX = 1f - 0.08f * e
                shell.scaleY = 1f - 0.12f * e
                shell.rotation = sin(p * 92f) * 2.2f * e
                shell.translationX = sin(p * 131f) * dp(2.4f) * e
                shell.translationY = cos(p * 109f) * dp(1.2f) * e
                halo.alpha = e
                val hs = 0.55f + 0.55f * e
                halo.scaleX = hs; halo.scaleY = hs
                plainGround.setColor(blend(Color.WHITE, 0xfffff4e2.toInt(), e))
                // the ticks come faster as it gathers
                val k = (e * 14f).toInt()
                if (k > ticks) { ticks = k; overlay.hapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
            }
            doOnEnd { burst() }
            start()
        }
    }

    // ---- 4. 啵: plain becomes glass -------------------------------------------------------------

    private fun burst() {
        if (leaving) return
        mark("glass")
        sound?.play()
        overlay.hapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
        val card = cardRect()
        plain.animate().alpha(0f).scaleX(1.06f).scaleY(1.06f).setDuration(120L).start()
        glass.animate().alpha(1f).setDuration(140L).start()
        glass.pulse()
        tech.sweep(false)
        tech.kick()
        shell.animate().scaleX(1f).scaleY(1f).rotation(0f).translationX(0f).translationY(0f)
            .setDuration(520L).setInterpolator(OvershootInterpolator(3.4f)).start()
        halo.animate().alpha(0f).scaleX(1.7f).scaleY(1.7f).setDuration(620L).setInterpolator(DecelerateInterpolator(1.6f)).start()
        wave.fire(card.centerX(), card.centerY(), dp(300f).toFloat())
        sparks.fire(card.centerX(), card.centerY(), card.width() * 0.5f, card.height() * 0.5f, dp(160f).toFloat())
        shell.postDelayed({ open() }, 700L)
    }

    // ---- 5. the glass opens out into the changes -------------------------------------------------

    private fun open() {
        if (leaving) return
        mark("open")
        val from = cardRect()
        val to = panelRect()
        var revealed = false
        opened = true
        glass.stopAnimation()
        place(shell, to)
        cutting(true)
        window(from)
        val rise = from.centerY() - to.centerY()
        face.translationY = rise
        val opening = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 700L
            interpolator = ease
            addUpdateListener {
                val t = it.animatedValue as Float
                window(lerp(from, to, t))
                val q = phase(t, 0f, 0.35f)
                face.alpha = 1f - q
                face.scaleX = 1f - 0.12f * q; face.scaleY = face.scaleX
                face.translationY = rise * (1f - t) - q * dp(40f)
                if (!revealed && t > 0.72f) { revealed = true; reveal() }
            }
            doOnEnd {
                face.visibility = View.GONE
                if (!revealed) reveal()
                if (!leaving) cutting(false)
                // the film is read in once the changes stand still
                overlay.postDelayed({ if (!leaving) load() }, 1500L)
                overlay.postDelayed({ if (!leaving) stage?.reading() }, 2300L)
            }
        }
        // the full-sized glass is worked out while the card still stands; only then does it move
        overlay.postDelayed({ if (!leaving) opening.start() }, 60L)
    }

    private fun buildPanel() {
        panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sp(Space.XL), sp(Space.XL), sp(Space.XL), sp(Space.L))
            visibility = View.GONE // no part of the layout until [prepare]
        }
        val head = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply {
                text = "Photo All"; textSize = 26f; setTextColor(ink)
                typeface = Typeface.create(Typeface.DEFAULT, 800, false); letterSpacing = -0.02f
            })
            addView(TextView(activity).apply {
                text = "V ${WhatsNewActivity.VERSION}"; textSize = 12f; setTextColor(Color.WHITE)
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); letterSpacing = 0.12f
                setPadding(sp(Space.S), sp(Space.XXS), sp(Space.S), sp(Space.XXS))
                background = GradientDrawable().apply { cornerRadius = 999f * d; setColor(obsidian) }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = sp(Space.S) })
        }
        panel.addView(head)
        items = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, sp(Space.S), 0, sp(Space.S)) }
        WhatsNewActivity.CHANGES.forEachIndexed { i, c -> items.addView(item(i + 1, c), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10f) }) }
        panel.addView(ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(sp(Space.L))
            addView(items)
        }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = sp(Space.M) })
        // GlassActionButton (Merge): obsidian pill + droplet
        val word = TextView(activity).apply {
            text = "开始使用"; textSize = 15.5f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, 700, false)
        }
        val drop = FrameLayout(activity).apply {
            addView(ImageView(activity).apply { setImageDrawable(Icon(Icon.Kind.CHEVRON, Color.WHITE, 2f)) },
                FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER))
        }
        val h = sp(Space.BUTTON)
        val half = ((h + h * 0.24f) / 2f).roundToInt()
        cta = OneMoreGlass.actionButton(activity, obsidian, pullable = false).apply {
            isClickable = true
            bodyChild = word; dropletChild = drop
            addView(word, FrameLayout.LayoutParams(-1, -1).apply { leftMargin = half; rightMargin = half })
            addView(drop, FrameLayout.LayoutParams(h, h, Gravity.END or Gravity.CENTER_VERTICAL))
            setOnClickListener { Haptics.confirm(this); mergeDroplet(); postDelayed({ leave() }, 180L) }
        }
        panel.addView(cta, LinearLayout.LayoutParams(-1, h).apply { topMargin = sp(Space.M) })
        // at the size it ends up in from the start (prepare); the opening glass cuts it to itself
        glass.addView(panel, FrameLayout.LayoutParams(-1, -1))
    }

    private fun item(n: Int, c: WhatsNewActivity.Change): View = LinearLayout(activity).apply {
        setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
        background = GradientDrawable().apply {
            cornerRadius = 16f * d
            setColor(0x0b0b0b0c)
            setStroke(dp(0.8f).coerceAtLeast(1), 0x100b0b0c)
        }
        addView(TextView(activity).apply {
            text = "$n"; textSize = 11.5f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, 700, false)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (c.new) obsidian else 0xff6a6a72.toInt()) }
        }, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(11f); topMargin = dp(2f) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(activity).apply {
                    text = c.title; textSize = 15.5f; setTextColor(ink)
                    typeface = Typeface.create(Typeface.DEFAULT, 700, false)
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (c.new) addView(TextView(activity).apply {
                    tag = "new"
                    text = "NEW"; textSize = 9.5f; setTextColor(Color.WHITE); letterSpacing = 0.08f
                    maxLines = 1; isSingleLine = true
                    typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                    setPadding(sp(Space.XS) + dp(2f), dp(1.5f), sp(Space.XS) + dp(2f), dp(1.5f))
                    background = GradientDrawable().apply { cornerRadius = 8f * d; setColor(amber) }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = sp(Space.S) })
            })
            addView(TextView(activity).apply {
                text = marked(c.text, c.marks); textSize = 13f; setTextColor(ink2)
                setLineSpacing(dp(3f).toFloat(), 1f)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun marked(s: String, marks: List<String>): CharSequence {
        val b = SpannableStringBuilder(s)
        for (m in marks) {
            val at = s.indexOf(m)
            if (at < 0) continue
            b.setSpan(ForegroundColorSpan(ink), at, at + m.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            b.setSpan(StyleSpan(Typeface.BOLD), at, at + m.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return b
    }

    /** The changes come in one after another; NEW tags pop; the button rises last. */
    private fun reveal() {
        mark("reveal")
        panel.visibility = View.VISIBLE
        panel.alpha = 1f
        panel.getChildAt(0).let { v ->
            v.alpha = 0f; v.translationY = -dp(12f).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(0L).setDuration(520L).setInterpolator(ease).start()
        }
        for (i in 0 until items.childCount) {
            val v = items.getChildAt(i)
            v.alpha = 0f; v.translationY = dp(34f).toFloat() // (not scaled: text is set anew at every size)
            val delay = 160L + 65L * min(i, 9)
            v.animate().alpha(1f).translationY(0f).setStartDelay(delay)
                .setDuration(620L).setInterpolator(ease).start()
            v.findViewWithTag<View>("new")?.let { tagView ->
                tagView.scaleX = 0f; tagView.scaleY = 0f
                tagView.animate().scaleX(1f).scaleY(1f).setStartDelay(delay + 260L).setDuration(420L)
                    .setInterpolator(OvershootInterpolator(3f)).start()
            }
        }
        cta.alpha = 0f; cta.translationY = dp(40f).toFloat()
        cta.animate().alpha(1f).translationY(0f).setStartDelay(160L + 65L * min(items.childCount, 9) + 80L)
            .setDuration(620L).setInterpolator(OvershootInterpolator(1.3f)).start()
    }

    // ---- the way out ---------------------------------------------------------------------------

    fun leave() {
        if (leaving || !started) return
        leaving = true
        if (opened) load() // (left before it was read ahead)
        if (stage != null && tree != null) { film(stage); return }
        stage?.still(false)
        back.remove()
        overlay.isClickable = false
        panel.animate().alpha(0f).setDuration(160L).start()
        shell.animate().cancel()
        shell.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).translationY(dp(28f).toFloat())
            .setDuration(440L).setInterpolator(ease).start()
        wash.animate().alpha(0f).setStartDelay(80L).setDuration(520L).setInterpolator(ease).start()
        animateBlur(to = 0f, ms = 560L) {
            if (canBlur) blurTargets().forEach { it.setRenderEffect(null) }
            host.removeView(overlay)
            sound?.release(); sound = null
            onDone()
        }
    }

    /** 圣诞's film, read ahead under the notes while they are read. */
    private fun load() {
        val s = stage ?: return
        if (tree != null || !org.photoall.film.ui.Christmas.plays) return
        tree = org.photoall.film.ui.Christmas.Tree(activity, { s.back(it) }) {
            back.remove()
            host.removeView(it)
            tree = null
            s.landed()
            onDone()
        }.also { host.addView(it, host.indexOfChild(overlay), FrameLayout.LayoutParams(-1, -1)) }
    }

    /**
     * The notes roll up into the film: their card draws in to where the cartridge stands and turns
     * into it, while the frosted home screen behind clears to the snow the cartridge stands in.
     */
    private fun film(stage: Stage) {
        val film = tree ?: return
        panel.animate().alpha(0f).setDuration(200L).withEndAction { panel.visibility = View.INVISIBLE }.start()
        shell.animate().cancel()
        val from = panelRect()
        val to = film.cartridge(host.width.toFloat(), host.height.toFloat())
        glass.stopAnimation()
        place(shell, from)
        cutting(true)
        window(from)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 780L
            interpolator = PathInterpolator(0.5f, 0f, 0.15f, 1f)
            addUpdateListener {
                val t = it.animatedValue as Float
                window(lerp(from, to, t))
                shell.alpha = 1f - phase(t, 0.55f, 1f)
            }
            start()
        }
        wash.animate().alpha(0f).setStartDelay(120L).setDuration(500L).setInterpolator(ease).start()
        film.enter(220L, 520L)
        // the film covers all by now: the frost under it goes unseen
        overlay.postDelayed({
            stage.clear()
            if (canBlur) blurTargets().forEach { it.setRenderEffect(null) }
            blur = 0f
            host.removeView(overlay)
            sound?.release(); sound = null
        }, 840L)
    }

    /** Everything on the screen under the overlay (the ground and the home screen). */
    private fun blurTargets() = (0 until host.childCount).map { host.getChildAt(it) }.filter { it !== overlay && it !== tree }

    private fun animateBlur(to: Float, ms: Long, end: (() -> Unit)? = null) {
        val from = blur
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = ease
            addUpdateListener {
                blur = lerp(from, to, it.animatedValue as Float)
                if (canBlur) {
                    val fx = if (blur < 0.5f) null else RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
                    blurTargets().forEach { v -> v.setRenderEffect(fx) }
                }
            }
            if (end != null) doOnEnd(end)
            start()
        }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (((a shr s) and 0xff) + ((((b shr s) and 0xff) - ((a shr s) and 0xff)) * t)).roundToInt() shl s
        return (0xff shl 24) or ch(16) or ch(8) or ch(0)
    }

    private fun ValueAnimator.doOnEnd(f: () -> Unit) = addListener(object : android.animation.AnimatorListenerAdapter() {
        override fun onAnimationEnd(animation: android.animation.Animator) = f()
    })

    // ---- the pieces ------------------------------------------------------------------------------

    /** A warm glow behind the card while it gathers. */
    private class Halo(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            p.shader = RadialGradient(w / 2f, h / 2f, w / 2f,
                intArrayOf(0xccffd9a6.toInt(), 0x66ffe8cc, 0x00ffffff), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        }
        override fun onDraw(canvas: Canvas) = canvas.drawCircle(width / 2f, height / 2f, width / 2f, p)
    }

    /** The bright rim of the glass while it opens (its own is at its full size). */
    private class Edge(c: Context, private val cut: android.graphics.Rect) : View(c) {
        private val d = c.resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * d; color = 0xb3ffffff.toInt() }
        init { outlineProvider = null }
        override fun onDraw(canvas: Canvas) {
            val i = 0.6f * d
            canvas.drawRoundRect(cut.left + i, cut.top + i, cut.right - i, cut.bottom - i, CARD_R * d - i, CARD_R * d - i, p)
        }
    }

    /** Two rings running out from the card at the pop. */
    private class Wave(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private var t = -1f; private var cx = 0f; private var cy = 0f; private var reach = 0f
        private val d = c.resources.displayMetrics.density
        fun fire(x: Float, y: Float, r: Float) {
            cx = x; cy = y; reach = r
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 760L
                interpolator = DecelerateInterpolator(1.8f)
                addUpdateListener { t = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        override fun onDraw(canvas: Canvas) {
            if (t < 0f) return
            for ((k, lag) in listOf(0f, 0.16f).withIndex()) {
                val q = ((t - lag) / (1f - lag)).coerceIn(0f, 1f)
                if (q <= 0f || q >= 1f) continue
                p.strokeWidth = (10f * (1f - q) + 1f) * d
                p.color = if (k == 0) 0xffffffff.toInt() else 0xffffd9a6.toInt()
                p.alpha = ((1f - q) * if (k == 0) 230 else 170).toInt()
                canvas.drawCircle(cx, cy, reach * (0.35f + 0.65f * q), p)
            }
        }
    }

    /** Droplets thrown out from the card's edge at the pop. */
    private class Sparks(c: Context) : View(c) {
        private class Drop(val angle: Float, val speed: Float, val size: Float, val warm: Boolean)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val d = c.resources.displayMetrics.density
        private var drops = emptyList<Drop>()
        private var t = -1f; private var cx = 0f; private var cy = 0f; private var rx = 0f; private var ry = 0f; private var reach = 0f
        fun fire(x: Float, y: Float, halfW: Float, halfH: Float, r: Float) {
            cx = x; cy = y; rx = halfW; ry = halfH; reach = r
            drops = List(16) { i ->
                Drop((i / 16f * 2f * PI.toFloat()) + Random.nextFloat() * 0.3f, 0.6f + Random.nextFloat() * 0.6f,
                    (2.5f + Random.nextFloat() * 4.5f) * d, Random.nextFloat() < 0.4f)
            }
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 820L
                interpolator = null
                addUpdateListener { t = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        override fun onDraw(canvas: Canvas) {
            if (t < 0f || t >= 1f) return
            val out = 1f - (1f - t) * (1f - t) * (1f - t)
            for (dr in drops) {
                val ex = cos(dr.angle); val ey = sin(dr.angle)
                val x = cx + ex * (rx + reach * dr.speed * out)
                val y = cy + ey * (ry + reach * dr.speed * out) + 40f * d * t * t
                val s = dr.size * (1f - 0.6f * t)
                p.color = if (dr.warm) 0xffffd9a6.toInt() else 0xffffffff.toInt()
                p.alpha = ((1f - t) * 255).toInt()
                canvas.drawCircle(x, y, s, p)
                rim.strokeWidth = 1f * d
                rim.color = 0x330a1428
                rim.alpha = ((1f - t) * 90).toInt()
                canvas.drawCircle(x, y, s, rim)
            }
        }
    }

    /**
     * 啵: a short bubble pop, made here (a rising blip with a soft click), quiet unless the
     * phone's ringer is on.
     */
    private class PopSound(context: Context) {
        private var track: AudioTrack? = null
        init {
            runCatching {
                val am = context.getSystemService(AudioManager::class.java)
                if (am == null || am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return@runCatching
                val rate = 44100
                val n = (rate * 0.18).toInt()
                val pcm = ShortArray(n)
                var ph = 0.0
                for (i in 0 until n) {
                    val t = i / rate.toDouble()
                    val f = 380.0 + 1050.0 * (1.0 - exp(-t * 45.0))
                    ph += 2.0 * PI * f / rate
                    val env = min(1.0, t * 1500.0) * exp(-t * 30.0)
                    var s = sin(ph) * env * 0.55
                    if (t < 0.003) s += (Random.nextDouble() - 0.5) * 0.25 * (1.0 - t / 0.003)
                    pcm[i] = (s.coerceIn(-1.0, 1.0) * 32767).toInt().toShort()
                }
                track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(n * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build().also { it.write(pcm, 0, n) }
            }
        }
        fun play() { runCatching { track?.play() } }
        fun release() { runCatching { track?.release() }; track = null }
    }
}
