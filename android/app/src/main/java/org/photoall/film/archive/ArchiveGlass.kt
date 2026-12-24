package org.photoall.film.archive

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.photoall.film.settings.FilmLab
import org.photoall.film.settings.Recipe
import org.photoall.film.settings.Settings
import org.photoall.film.settings.SettingsStore
import org.photoall.film.ui.Style
import kotlin.math.roundToInt

/**
 * Isolated Liquid Glass & Motion primitives for 暗房志 (Darkroom Archive).
 *
 * Hooks cleanly into Photo All's existing AGSL [Style.LiquidGlass] shader on API 33+
 * with a refined frosted obsidian fallback on older devices — zero changes to global themes
 * or camera pipelines.
 */
object ArchiveGlass {
    val EASE_EMPHASIZED = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)
    val EASE_SPRING_SOFT = PathInterpolator(0.20f, 1.18f, 0.32f, 1.0f)
    val EASE_DECEL = DecelerateInterpolator(2.2f)

    /**
     * A LinearLayout rendered through Photo All's native AGSL Liquid Glass shader
     * ([Style.LiquidGlass.draw]) plus a crisp specular hairline and subtle accent tint.
     */
    class GlassCard(
        context: Context,
        private val radiusDp: Float = 20f,
        private val accentColor: Int = 0,
        private val accentAlpha: Float = 0.08f,
        private val glassKind: Style.Lens.Kind = Style.Lens.Kind.CLEAR,
    ) : LinearLayout(context) {
        private val d = context.resources.displayMetrics.density
        private val rect = RectF()
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * d }
        private var touchDown = false

        init {
            setWillNotDraw(false)
            orientation = VERTICAL
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (isClickable) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { touchDown = true; invalidate() }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { touchDown = false; invalidate() }
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 2f || h <= 2f) return
            val rad = radiusDp * d
            rect.set(0.5f * d, 0.5f * d, w - 0.5f * d, h - 0.5f * d)

            val drewGlass = runCatching {
                Style.Lens.draw(canvas, this, rect, rad, d, glassKind, dark = true, pressed = touchDown)
            }.getOrDefault(false)

            if (!drewGlass) {
                fillP.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(0xee1c1917.toInt(), 0xf2131110.toInt()),
                    null, Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(rect, rad, rad, fillP)
                fillP.shader = null
            } else {
                // Darken glass slightly so ivory text keeps crisp WCAG contrast over refracted grid
                fillP.color = if (touchDown) 0x80151210.toInt() else 0x6b110f0d.toInt()
                canvas.drawRoundRect(rect, rad, rad, fillP)
            }

            if (accentColor != 0 && accentAlpha > 0f) {
                fillP.shader = LinearGradient(
                    0f, 0f, w * 0.7f, h,
                    intArrayOf(ArchiveTheme.withAlpha(accentColor, accentAlpha), 0x00000000),
                    null, Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(rect, rad, rad, fillP)
                fillP.shader = null
            }

            // Specular top-edge liquid rim + subtle accent border
            rimP.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    if (accentColor != 0) ArchiveTheme.withAlpha(accentColor, 0.42f) else 0x36ffffff,
                    0x14ffffff,
                    0x08ffffff,
                ),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(rect, rad, rad, rimP)
            rimP.shader = null
        }
    }

    /** Creates a Liquid Glass bottom sheet container with window blur-behind on Android 12+ and spring entrance. */
    fun showGlassSheet(context: Context, content: View, onDismiss: (() -> Unit)? = null): Dialog {
        val d = context.resources.displayMetrics.density
        val sheet = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(0xf6110f0d.toInt())
                cornerRadii = floatArrayOf(28 * d, 28 * d, 28 * d, 28 * d, 0f, 0f, 0f, 0f)
                setStroke((1f * d).roundToInt(), 0x2cffffff)
            }
            addView(content, FrameLayout.LayoutParams(-1, -2))
            // Subtle top grab handle bar
            addView(View(context).apply {
                background = GradientDrawable().apply { setColor(0x3affffff); cornerRadius = 99f * d }
            }, FrameLayout.LayoutParams((38 * d).roundToInt(), (4 * d).roundToInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = (9 * d).roundToInt()
            })
        }
        val dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(sheet)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.BOTTOM)
                setDimAmount(0.54f)
                if (Build.VERSION.SDK_INT >= 31) {
                    runCatching {
                        addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        attributes = attributes.apply { blurBehindRadius = (24 * d).roundToInt() }
                    }
                }
                attributes = attributes.apply { windowAnimations = 0 }
            }
            if (onDismiss != null) setOnDismissListener { onDismiss() }
        }
        sheet.translationY = 108f * d
        sheet.scaleX = 0.945f
        sheet.scaleY = 0.945f
        sheet.alpha = 0f
        dialog.show()
        sheet.animate()
            .translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(330L)
            .setInterpolator(EASE_SPRING_SOFT)
            .withLayer()
            .start()
        return dialog
    }

    /** Smooth staggered entrance for a column of cards (cheap GPU alpha + translationY only). */
    fun staggerIn(views: List<View>, startDelayMs: Long = 0L, stepMs: Long = 38L) {
        val d = views.firstOrNull()?.resources?.displayMetrics?.density ?: return
        views.forEachIndexed { idx, v ->
            v.animate().cancel()
            v.alpha = 0f
            v.translationY = 16f * d
            v.animate()
                .alpha(1f).translationY(0f)
                .setStartDelay(startDelayMs + idx * stepMs)
                .setDuration(280L)
                .setInterpolator(EASE_EMPHASIZED)
                .start()
        }
    }

    /** Smooth height accordion expand/collapse for progressive disclosure sections. */
    fun toggleAccordion(container: View, chevron: View?, expand: Boolean, animate: Boolean = true) {
        container.clearAnimation()
        fun ensureLp(): ViewGroup.LayoutParams = container.layoutParams ?: LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).also { container.layoutParams = it }
        if (!animate) {
            container.visibility = if (expand) View.VISIBLE else View.GONE
            container.alpha = if (expand) 1f else 0f
            container.layoutParams = ensureLp().apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
            chevron?.rotation = if (expand) 180f else 0f
            return
        }
        chevron?.animate()?.rotation(if (expand) 180f else 0f)?.setDuration(240L)?.setInterpolator(EASE_EMPHASIZED)?.start()
        if (expand) {
            container.visibility = View.VISIBLE
            val parentW = (container.parent as? View)?.width?.takeIf { it > 0 }
                ?: container.resources.displayMetrics.widthPixels
            container.measure(
                View.MeasureSpec.makeMeasureSpec(parentW, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val targetH = container.measuredHeight.coerceAtLeast(1)
            ensureLp().height = 0
            container.alpha = 0f
            ValueAnimator.ofInt(0, targetH).apply {
                duration = 280L
                interpolator = EASE_EMPHASIZED
                addUpdateListener { anim ->
                    val h = anim.animatedValue as Int
                    container.layoutParams = ensureLp().apply { height = h }
                    container.alpha = (h.toFloat() / targetH).coerceIn(0f, 1f)
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        container.layoutParams = ensureLp().apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
                        container.alpha = 1f
                    }
                })
                start()
            }
        } else {
            val startH = container.height.takeIf { it > 0 } ?: run {
                container.visibility = View.GONE
                return
            }
            ValueAnimator.ofInt(startH, 0).apply {
                duration = 240L
                interpolator = EASE_EMPHASIZED
                addUpdateListener { anim ->
                    val h = anim.animatedValue as Int
                    container.layoutParams = ensureLp().apply { height = h }
                    container.alpha = (h.toFloat() / startH).coerceIn(0f, 1f)
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        container.visibility = View.GONE
                        container.layoutParams = ensureLp().apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
                    }
                })
                start()
            }
        }
    }

    /**
     * Loads any [FilmDossier] (legendary or built-in) into [store].
     * Legendary recipes use stable negative IDs (-101..-112).
     */
    fun loadDossierIntoCamera(store: SettingsStore, dossier: FilmDossier): String {
        return if (dossier.isLegendary) {
            val legFilm = ArchiveCatalog.legendaryFilmFor(dossier) ?: return "无法加载 ${dossier.displayName}"
            val kept = Recipe.loadFilm(store, legFilm)
            "已装入「${legFilm.name} ${legFilm.iso}」" + (if (kept > 0) "（保留调参 $kept 项）" else "")
        } else {
            val idx = dossier.builtInIndex
            if (idx < 0) return "未找到胶卷 ${dossier.displayName}"
            val kept = Recipe.switchFilm(store) {
                store[Settings.FILM_ON] = 1f
                store["film"] = idx.toFloat()
                store[Settings.LAB] = 0f
                store[Settings.PRINT_ON] = if (dossier.isSlide || FilmLab.isPositive(idx)) 0f else 1f
            }
            "已装入「${dossier.displayName}」" + (if (kept > 0) "（保留调参 $kept 项）" else "")
        }
    }

    /** Builds engine parameter map for any [FilmDossier] so DualFilmCompareTool can develop real previews safely. */
    /**
     * [overridePaper]: null keeps the film's own paper (or 直扫 for a slide), -1 直扫, else that paper.
     */
    fun engineParamsFor(dossier: FilmDossier, overrideEvFilm: Float? = null, overridePrintOn: Boolean? = null,
                        overridePaper: Int? = null): Map<String, Float> {
        val params = Settings.all.filter { !it.key.startsWith("app.") }.associate { it.key to it.default }.toMutableMap()
        if (dossier.isLegendary) {
            val film = dossier.toCustomFilm(id = 0)
            if (film != null) {
                params["film"] = film.base.toFloat()
                for ((k, v) in film.look) if (!k.startsWith("app.")) params[k] = v
                val balance = (film.look[Settings.BALANCE] ?: 1f).toInt()
                params["filter c"] = if (balance == 0) -2f else -1f
                val printOn = overridePrintOn ?: ((film.look[Settings.PRINT_ON] ?: 1f) >= 0.5f && !FilmLab.isPositive(film.base))
                params["stage film"] = 1f
                params["stage print"] = if (printOn) 1f else 0f
                params.putAll(FilmLab.engineKeys(film))
            }
        } else {
            val idx = dossier.builtInIndex.coerceAtLeast(0)
            val isPos = dossier.isSlide || FilmLab.isPositive(idx)
            params["film"] = idx.toFloat()
            params["paper"] = when {
                dossier.family == "黑白" -> 8f
                dossier.family == "电影" -> 6f
                else -> 3f
            }
            params["filter c"] = -1f
            params["stage film"] = 1f
            params["stage print"] = if (overridePrintOn ?: !isPos) 1f else 0f
        }
        if (overrideEvFilm != null) params["ev film"] = overrideEvFilm
        when {
            overridePaper == null -> Unit
            overridePaper < 0 -> params["stage print"] = 0f
            else -> { params["paper"] = overridePaper.toFloat(); params["stage print"] = 1f }
        }
        // Keep illuminant sentinel off below 2000K just like SettingValues.filmParams()
        for (key in listOf("scne ill", "film ill")) if ((params[key] ?: 0f) < 2000f) params[key] = 0f
        params["frame mm"] = 35f
        return params
    }

    /** Safe helper to launch another Activity without crashing if unavailable. */
    fun openActivity(activity: Activity, target: Class<out Activity>, finishCurrent: Boolean = false) {
        runCatching {
            val intent = android.content.Intent(activity, target)
            if (target.simpleName == "CameraActivity") org.photoall.film.ui.PageMotion.startCamera(activity, intent)
            else org.photoall.film.ui.PageMotion.start(activity, intent)
            if (finishCurrent) activity.finish()
        }
    }
}
