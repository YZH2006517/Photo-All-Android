package studio.photoall.folio

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.*
import android.view.animation.PathInterpolator
import android.widget.*
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.OneMoreGlass
import kotlin.math.roundToInt

/**
 * Unified Liquid Glass UI component kit for Folio Photo Book & LetterSectionPanel.
 * Eliminates all raw Android AlertDialogs / Spinners and applies consistent frosted glass,
 * specular rims, spacing rhythm, and smooth deceleration animations across every surface.
 */
object FolioGlass {
    val EASE = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    const val INK = 0xff14171f.toInt()
    const val MUTED = 0xff626877.toInt()
    const val ACCENT = 0xffd97706.toInt()
    const val DANGER = 0xffdc2626.toInt()
    const val SHEET_BG = 0xf6fbfbfd.toInt()
    const val GLASS_FILL = 0xebffffff.toInt()
    const val GLASS_STROKE = 0x1c12161e
    const val CHIP_BG = 0x0f12161e

    fun dp(c: Context, v: Float): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    fun text(c: Context, s: String, sp: Float = 14.5f, color: Int = INK, bold: Boolean = false) =
        TextView(c).apply {
            text = s; textSize = sp; setTextColor(color)
            includeFontPadding = false
            if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        }

    fun rounded(c: Context, fill: Int, radiusDp: Float, stroke: Int = 0, strokeDp: Float = 1f) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(c, radiusDp).toFloat()
            if (stroke != 0) setStroke(dp(c, strokeDp).coerceAtLeast(1), stroke)
        }

    fun glassCardBg(c: Context, radiusDp: Float = 20f) =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xf2ffffff.toInt(), 0xe4f7f8fc.toInt())).apply {
            cornerRadius = dp(c, radiusDp).toFloat()
            setStroke(dp(c, 1f).coerceAtLeast(1), 0x2212161e)
        }

    fun obsidianBg(c: Context, radiusDp: Float = 22f, danger: Boolean = false) =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (danger) intArrayOf(0xffef4444.toInt(), 0xffdc2626.toInt())
            else intArrayOf(0xff262b36.toInt(), 0xff14171f.toInt())
        ).apply {
            cornerRadius = dp(c, radiusDp).toFloat()
            setStroke(dp(c, 1f).coerceAtLeast(1), 0x2effffff)
        }

    fun pressBounce(v: View) {
        v.animate().cancel()
        v.scaleX = 0.94f; v.scaleY = 0.94f
        v.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(EASE).start()
    }

    fun pillBtn(
        c: Context,
        label: String,
        solid: Boolean = false,
        danger: Boolean = false,
        heightDp: Float = 42f,
        onClick: () -> Unit,
    ): TextView = text(c, label, 14f, if (solid || danger) Color.WHITE else INK, true).apply {
        gravity = Gravity.CENTER
        setSingleLine(true)
        setPadding(dp(c, 16f), 0, dp(c, 16f), 0)
        minHeight = dp(c, heightDp)
        val bg = if (solid || danger) obsidianBg(c, heightDp / 2f, danger) else glassCardBg(c, heightDp / 2f)
        background = RippleDrawable(ColorStateList.valueOf(if (solid || danger) 0x38ffffff else 0x16000000), bg, null)
        elevation = dp(c, if (solid || danger) 3f else 2f).toFloat()
        isClickable = true; isFocusable = true; contentDescription = label
        setOnClickListener { Haptics.tick(this); pressBounce(this); onClick() }
    }

    fun glassCircleIcon(c: Context, kind: Icon.Kind, desc: String, onClick: () -> Unit): View =
        OneMoreGlass.clearPill(c, pill = true, tintAlpha = 0.10f, pullable = true).apply {
            isClickable = true; contentDescription = desc
            setOnClickListener { Haptics.tick(this); onClick() }
            addView(
                ImageView(c).apply { setImageDrawable(Icon(kind, INK, 1.9f)) },
                FrameLayout.LayoutParams(dp(c, 19f), dp(c, 19f), Gravity.CENTER)
            )
        }

    fun inputBox(c: Context, hint: String, initial: String = "", multiLine: Boolean = false) =
        EditText(c).apply {
            this.hint = hint
            setText(initial)
            setTextColor(INK)
            setHintTextColor(0xff8c92a0.toInt())
            textSize = 15f
            setSingleLine(!multiLine)
            if (multiLine) {
                gravity = Gravity.TOP or Gravity.START
                minLines = 3
            } else {
                gravity = Gravity.CENTER_VERTICAL
            }
            setPadding(dp(c, 14f), dp(c, 12f), dp(c, 14f), dp(c, 12f))
            background = rounded(c, 0x0d12161e, 16f, 0x1812161e)
        }

    fun segmented(c: Context, labels: List<String>, initial: Int, onPick: (Int) -> Unit): View {
        val bar = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(c, 4f), dp(c, 4f), dp(c, 4f), dp(c, 4f))
            background = rounded(c, 0x0e12161e, 20f, 0x1212161e)
        }
        var cur = initial.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
        val btns = ArrayList<TextView>()
        fun refresh() {
            btns.forEachIndexed { idx, tv ->
                val on = idx == cur
                tv.setTextColor(if (on) INK else MUTED)
                tv.background = if (on) rounded(c, Color.WHITE, 16f, 0x1412161e) else null
                tv.elevation = if (on) dp(c, 1.5f).toFloat() else 0f
            }
        }
        labels.forEachIndexed { idx, s ->
            val tv = text(c, s, 13f, MUTED, true).apply {
                gravity = Gravity.CENTER
                setSingleLine(true)
                setOnClickListener { Haptics.tick(this); cur = idx; refresh(); onPick(idx) }
            }
            btns.add(tv)
            bar.addView(tv, LinearLayout.LayoutParams(0, dp(c, 34f), 1f))
        }
        refresh()
        return bar
    }

    /** Presents an animated Liquid Glass bottom sheet replacing Android AlertDialog. */
    fun sheet(
        c: Context,
        title: String,
        body: View,
        footer: View? = null,
        maxHeightRatio: Float = 0.80f,
    ): Pair<Dialog, () -> Unit> {
        val dialog = Dialog(c, android.R.style.Theme_Translucent_NoTitleBar)
        val scrim = FrameLayout(c).apply {
            setBackgroundColor(0x520a0d14)
            alpha = 0f
        }
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(c, 18f), dp(c, 10f), dp(c, 18f), dp(c, 22f))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xfafdfdfe.toInt(), 0xf2f4f5f9.toInt())).apply {
                val r = dp(c, 28f).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(c, 1f).coerceAtLeast(1), 0x26ffffff)
            }
            elevation = dp(c, 18f).toFloat()
            isClickable = true
            translationY = dp(c, 140f).toFloat()
            alpha = 0f
        }

        var closing = false
        fun dismissSmooth() {
            if (closing) return
            closing = true
            scrim.animate().alpha(0f).setDuration(200).setInterpolator(EASE).start()
            card.animate().alpha(0f).translationY(dp(c, 110f).toFloat()).setDuration(220).setInterpolator(EASE)
                .withEndAction { runCatching { dialog.dismiss() } }.start()
        }
        scrim.setOnClickListener { dismissSmooth() }

        // Handle bar
        val grip = View(c).apply { background = rounded(c, 0x2812161e, 3f) }
        card.addView(grip, LinearLayout.LayoutParams(dp(c, 38f), dp(c, 4.5f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(c, 12f)
        })

        // Header
        val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(c, title, 18f, INK, true), LinearLayout.LayoutParams(0, -2, 1f))
        val close = text(c, "关闭", 13.5f, ACCENT, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(c, 14f), 0, dp(c, 14f), 0)
            background = rounded(c, 0x0f12161e, 18f)
            setOnClickListener { Haptics.tick(this); dismissSmooth() }
        }
        head.addView(close, LinearLayout.LayoutParams(-2, dp(c, 34f)))
        card.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(c, 14f) })

        val maxH = (c.resources.displayMetrics.heightPixels * maxHeightRatio).roundToInt()
        val scroll = object : ScrollView(c) {
            override fun onMeasure(wSpec: Int, hSpec: Int) {
                val cap = MeasureSpec.makeMeasureSpec(maxH - dp(c, 140f), MeasureSpec.AT_MOST)
                super.onMeasure(wSpec, cap)
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(body, FrameLayout.LayoutParams(-1, -2))
        }
        card.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        if (footer != null) {
            card.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 14f) })
        }

        scrim.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        dialog.setContentView(scrim)
        dialog.setOnCancelListener { dismissSmooth() }
        dialog.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            if (Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
        }
        dialog.show()
        scrim.animate().alpha(1f).setDuration(240).setInterpolator(EASE).start()
        card.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(EASE).start()
        return dialog to ::dismissSmooth
    }

    fun menuSheet(
        c: Context,
        title: String,
        items: List<String>,
        activeIndex: Int = -1,
        destructiveIndices: Set<Int> = emptySet(),
        onPick: (Int) -> Unit,
    ) {
        val list = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(c, Color.WHITE, 20f, 0x1412161e)
            setPadding(dp(c, 4f), dp(c, 4f), dp(c, 4f), dp(c, 4f))
        }
        var closeRef: (() -> Unit)? = null
        items.forEachIndexed { idx, label ->
            val isDanger = idx in destructiveIndices
            val isOn = idx == activeIndex
            val row = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(c, 16f), 0, dp(c, 16f), 0)
                background = RippleDrawable(
                    ColorStateList.valueOf(0x16000000),
                    if (isOn) rounded(c, 0x14d97706, 14f) else null,
                    rounded(c, Color.WHITE, 14f)
                )
                isClickable = true
                setOnClickListener {
                    Haptics.tick(this)
                    closeRef?.invoke()
                    onPick(idx)
                }
            }
            row.addView(
                text(c, label, 15.5f, if (isDanger) DANGER else if (isOn) ACCENT else INK, isOn || isDanger),
                LinearLayout.LayoutParams(0, dp(c, 48f), 1f).apply { gravity = Gravity.CENTER_VERTICAL }
            )
            (row.getChildAt(0) as TextView).gravity = Gravity.CENTER_VERTICAL
            if (isOn) {
                row.addView(text(c, "✓", 16f, ACCENT, true))
            }
            list.addView(row, LinearLayout.LayoutParams(-1, dp(c, 48f)))
            if (idx < items.lastIndex) {
                list.addView(View(c).apply { setBackgroundColor(0x0f12161e) },
                    LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(c, 16f); marginEnd = dp(c, 16f) })
            }
        }
        val (_, dismiss) = sheet(c, title, list)
        closeRef = dismiss
    }

    fun inputSheet(
        c: Context,
        title: String,
        hint: String,
        initial: String,
        onDone: (String) -> Unit,
    ) {
        val field = inputBox(c, hint, initial, false)
        var closeRef: (() -> Unit)? = null
        val footer = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(pillBtn(c, "取消", false) { closeRef?.invoke() }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f).apply { marginEnd = dp(c, 10f) })
            addView(pillBtn(c, "确定", true) { closeRef?.invoke(); onDone(field.text.toString()) }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f))
        }
        val (_, dismiss) = sheet(c, title, field, footer)
        closeRef = dismiss
        field.post { field.requestFocus(); field.setSelection(field.text.length) }
    }

    fun confirmSheet(
        c: Context,
        title: String,
        message: String,
        confirmLabel: String,
        destructive: Boolean = true,
        onConfirm: () -> Unit,
    ) {
        val msg = text(c, message, 14.5f, MUTED).apply { setPadding(dp(c, 4f), dp(c, 4f), dp(c, 4f), dp(c, 8f)) }
        var closeRef: (() -> Unit)? = null
        val footer = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(pillBtn(c, "取消", false) { closeRef?.invoke() }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f).apply { marginEnd = dp(c, 10f) })
            addView(pillBtn(c, confirmLabel, !destructive, destructive) { closeRef?.invoke(); onConfirm() }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f))
        }
        val (_, dismiss) = sheet(c, title, msg, footer)
        closeRef = dismiss
    }

    data class SliderSpec(val label: String, val low: Float, val high: Float, val value: Float, val fmt: (Float) -> String = { String.format(java.util.Locale.ROOT, "%.2f", it) })

    fun sliderSheet(
        c: Context,
        title: String,
        specs: List<SliderSpec>,
        onLive: ((List<Float>) -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        onApply: (List<Float>) -> Unit,
    ) {
        val values = specs.map { it.value }.toMutableList()
        val body = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(c, Color.WHITE, 20f, 0x1412161e)
            setPadding(dp(c, 16f), dp(c, 10f), dp(c, 16f), dp(c, 12f))
        }
        specs.forEachIndexed { idx, spec ->
            val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(text(c, spec.label, 14f, INK, true), LinearLayout.LayoutParams(0, -2, 1f))
            val readout = text(c, spec.fmt(spec.value), 13.5f, ACCENT, true)
            head.addView(readout)
            body.addView(head, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (idx > 0) dp(c, 10f) else 0 })
            val bar = SeekBar(c).apply {
                max = 1000
                progress = (((spec.value - spec.low) / (spec.high - spec.low)).coerceIn(0f, 1f) * 1000f).roundToInt()
                progressTintList = ColorStateList.valueOf(ACCENT)
                thumbTintList = ColorStateList.valueOf(ACCENT)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(b: SeekBar?) {}
                    override fun onStopTrackingTouch(b: SeekBar?) {}
                    override fun onProgressChanged(b: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = spec.low + (spec.high - spec.low) * p / 1000f
                        values[idx] = v
                        readout.text = spec.fmt(v)
                        if (fromUser) onLive?.invoke(values.toList())
                    }
                })
            }
            body.addView(bar, LinearLayout.LayoutParams(-1, dp(c, 40f)))
        }
        var closeRef: (() -> Unit)? = null
        val footer = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(pillBtn(c, "取消", false) { closeRef?.invoke(); onCancel?.invoke() }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f).apply { marginEnd = dp(c, 10f) })
            addView(pillBtn(c, "应用", true) { closeRef?.invoke(); onApply(values.toList()) }, LinearLayout.LayoutParams(0, dp(c, 44f), 1f))
        }
        val (_, dismiss) = sheet(c, title, body, footer)
        closeRef = dismiss
    }

    fun busyDialog(c: Context, label: String): Dialog {
        val d = Dialog(c, android.R.style.Theme_Translucent_NoTitleBar)
        val root = FrameLayout(c).apply { setBackgroundColor(0x3a0a0d14) }
        val pill = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(c, 22f), dp(c, 14f), dp(c, 24f), dp(c, 14f))
            background = glassCardBg(c, 26f)
            elevation = dp(c, 12f).toFloat()
            addView(ProgressBar(c).apply {
                indeterminateTintList = ColorStateList.valueOf(ACCENT)
            }, LinearLayout.LayoutParams(dp(c, 24f), dp(c, 24f)).apply { marginEnd = dp(c, 12f) })
            addView(text(c, label, 15f, INK, true))
        }
        root.addView(pill, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        d.setContentView(root)
        d.setCancelable(false)
        d.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        return d
    }
}
