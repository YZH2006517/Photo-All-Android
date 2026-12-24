package org.photoall.film.settings

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.photoall.film.ui.Skin
import org.photoall.film.ui.Style
import kotlin.math.roundToInt
import org.photoall.film.ui.hapticFeedback

/**
 * Unified darkroom/liquid-glass animated bottom sheets for Level-2 & Level-3
 * settings pickers, confirmations, and inputs (replacing unstyled system
 * Spinners and stock AlertDialogs).
 */
object SettingsSheets {
    private val EASE_OUT = PathInterpolator(0.18f, 0.92f, 0.2f, 1f)
    private val EASE_IN = PathInterpolator(0.4f, 0f, 1f, 1f)

    private fun isDarkGlass() = Style.glass && !Style.palette.light

    private class SheetHandle(
        val dialog: Dialog,
        val scrim: View,
        val card: View,
        val content: LinearLayout,
        private val onDismissed: (() -> Unit)? = null,
    ) {
        private var closing = false

        fun dismiss(after: (() -> Unit)? = null) {
            if (closing) return
            closing = true
            if (Skin.calm) {
                dialog.dismiss()
                after?.invoke()
                onDismissed?.invoke()
                return
            }
            val dy = Style.dp(card.context, 44f).toFloat()
            scrim.animate().cancel()
            card.animate().cancel()
            scrim.animate().alpha(0f).setDuration(155).setInterpolator(EASE_IN).start()
            card.animate()
                .translationY(dy)
                .scaleX(0.975f)
                .scaleY(0.975f)
                .alpha(0f)
                .setDuration(165)
                .setInterpolator(EASE_IN)
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        runCatching { dialog.dismiss() }
                        after?.invoke()
                        onDismissed?.invoke()
                    }
                })
                .start()
        }
    }

    private fun createSheet(
        context: Context,
        title: String,
        subtitle: String? = null,
        headerActionLabel: String? = null,
        onHeaderAction: ((SheetHandle) -> Unit)? = null,
        resizeForIme: Boolean = false,
        onCancel: (() -> Unit)? = null,
    ): SheetHandle {
        val dialog = object : Dialog(context, android.R.style.Theme_Translucent_NoTitleBar) {
            override fun onBackPressed() {
                (window?.decorView?.tag as? SheetHandle)?.let { h ->
                    h.dismiss { onCancel?.invoke() }
                } ?: run {
                    super.onBackPressed()
                    onCancel?.invoke()
                }
            }
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(true)

        fun dp(v: Float) = Style.dp(context, v)
        val dm = context.resources.displayMetrics

        val root = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val scrim = View(context).apply {
            setBackgroundColor(Color.argb(148, 0, 0, 0))
            alpha = 0f
        }
        root.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val darkGlass = isDarkGlass()
        val cardBg = GradientDrawable().apply {
            cornerRadius = dp(28f).toFloat()
            setColor(when {
                darkGlass -> 0xf4191b20.toInt()
                Style.palette.light -> 0xffffffff.toInt()
                else -> Style.SURFACE
            })
            setStroke(dp(1f).coerceAtLeast(1), if (darkGlass) 0x22ffffff else if (Style.palette.light) 0x14121826 else Style.HAIRLINE)
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            elevation = dp(22f).toFloat()
            clipToOutline = true
            isClickable = true
            setPadding(dp(16f), dp(10f), dp(16f), dp(16f))
        }

        // Top drag handle pill
        card.addView(View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(2f).toFloat()
                setColor(withAlpha(Style.TEXT_3, 150))
            }
        }, LinearLayout.LayoutParams(dp(38f), dp(4f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12f)
        })

        // Header row
        val headerRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(2f), dp(6f))
        }
        val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(context).apply {
            text = title
            textSize = 17f
            typeface = Style.medium
            setTextColor(Style.TEXT)
        })
        if (!subtitle.isNullOrEmpty()) {
            titleCol.addView(TextView(context).apply {
                text = subtitle
                textSize = 12f
                setTextColor(Style.TEXT_2)
                setPadding(0, dp(3f), 0, 0)
            })
        }
        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val handle = SheetHandle(dialog, scrim, card, content)

        if (!headerActionLabel.isNullOrEmpty() && onHeaderAction != null) {
            val actionBtn = TextView(context).apply {
                text = headerActionLabel
                textSize = 12.5f
                typeface = Style.medium
                setTextColor(Style.ACCENT)
                setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12f).toFloat()
                    setColor(withAlpha(Style.ACCENT, 26))
                    setStroke(dp(1f).coerceAtLeast(1), withAlpha(Style.ACCENT, 90))
                }
                Style.pressable(this)
                setOnClickListener {
                    hapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onHeaderAction(handle)
                }
            }
            headerRow.addView(actionBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8f)
            })
        }

        val closeBtn = TextView(context).apply {
            text = "✕"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Style.TEXT_2)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                // the dark glass's second surface is white at a few percent: made solid, it hid the cross
                setColor(if (Style.glass && !Style.palette.light) 0x2effffff else withAlpha(Style.SURFACE_2, 220))
            }
            Style.pressable(this)
            setOnClickListener {
                hapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                handle.dismiss { onCancel?.invoke() }
            }
        }
        headerRow.addView(closeBtn, LinearLayout.LayoutParams(dp(30f), dp(30f)).apply { marginStart = dp(8f) })
        card.addView(headerRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(Style.hairline(context), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
            topMargin = dp(4f)
            bottomMargin = dp(10f)
        })
        card.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val cardLp = FrameLayout.LayoutParams(
            minOf(dm.widthPixels - dp(20f), dp(500f)),
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply {
            bottomMargin = dp(12f)
        }
        root.addView(card, cardLp)

        root.setOnApplyWindowInsetsListener { v, insets ->
            val nav = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            v.setPadding(nav.left, nav.top, nav.right, nav.bottom)
            insets
        }
        scrim.setOnClickListener { handle.dismiss { onCancel?.invoke() } }

        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            @Suppress("DEPRECATION")
            setSoftInputMode(
                if (resizeForIme) WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                else WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            )
            decorView.tag = handle
        }

        return handle
    }

    private fun present(handle: SheetHandle, staggerRows: List<View> = emptyList()) {
        handle.dialog.show()
        if (Skin.calm) {
            handle.scrim.alpha = 1f
            return
        }
        val dy = Style.dp(handle.card.context, 62f).toFloat()
        handle.card.translationY = dy
        handle.card.scaleX = 0.965f
        handle.card.scaleY = 0.965f
        handle.card.alpha = 0f
        handle.scrim.animate().alpha(1f).setDuration(200).setInterpolator(EASE_OUT).start()
        handle.card.animate()
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(245)
            .setInterpolator(EASE_OUT)
            .start()

        val rowDy = Style.dp(handle.card.context, 10f).toFloat()
        staggerRows.take(8).forEachIndexed { idx, row ->
            row.alpha = 0f
            row.translationY = rowDy
            row.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(35L + idx * 18L)
                .setDuration(190)
                .setInterpolator(EASE_OUT)
                .start()
        }
    }

    /**
     * Level-3 option selection bottom sheet with active pill highlight, checkmark badge,
     * default badge, optional "恢复默认" action, and staggered enter/exit animations.
     */
    fun showChoiceSheet(
        context: Context,
        title: String,
        options: List<String>,
        selectedIndex: Int,
        defaultIndex: Int = -1,
        subtitle: String? = null,
        onSelect: (Int) -> Unit,
    ) {
        fun dp(v: Float) = Style.dp(context, v)
        val canReset = defaultIndex in options.indices && selectedIndex != defaultIndex
        val handle = createSheet(
            context = context,
            title = title,
            subtitle = subtitle,
            headerActionLabel = if (canReset) "恢复默认" else null,
            onHeaderAction = if (canReset) { h -> h.dismiss { onSelect(defaultIndex) } } else null,
        )

        val rows = mutableListOf<LinearLayout>()
        val badges = mutableListOf<View>()
        val labels = mutableListOf<TextView>()

        val isActionMenu = selectedIndex < 0
        val darkGlass = isDarkGlass()

        fun styleRow(i: Int, active: Boolean) {
            val row = rows[i]
            row.background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                if (active) {
                    setColor(if (darkGlass) withAlpha(Style.ACCENT, 34) else mixColor(Style.SURFACE_2, Style.ACCENT, 0.16f))
                    setStroke(dp(1.25f).coerceAtLeast(1), withAlpha(Style.ACCENT, 190))
                } else {
                    setColor(when {
                        darkGlass -> 0x12ffffff
                        Style.palette.light -> 0xfff3f4f7.toInt()
                        else -> withAlpha(Style.SURFACE_2, 175)
                    })
                    setStroke(dp(0.75f).coerceAtLeast(1), when {
                        darkGlass -> 0x16ffffff
                        Style.palette.light -> 0x10121826
                        else -> Style.HAIRLINE
                    })
                }
            }
            labels[i].setTextColor(if (active) Style.ACCENT else Style.TEXT)
            labels[i].typeface = if (active) Style.medium else Style.regular
            badges[i].visibility = when {
                isActionMenu -> View.VISIBLE
                active -> View.VISIBLE
                else -> View.INVISIBLE
            }
        }

        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var picked = false
        options.forEachIndexed { idx, label ->
            val isSelected = idx == selectedIndex
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(50f)
                setPadding(dp(14f), dp(11f), dp(12f), dp(11f))
                Style.pressable(this)
            }
            val tv = TextView(context).apply {
                text = label
                textSize = 15f
                setLineSpacing(dp(2f).toFloat(), 1f)
            }
            row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (idx == defaultIndex) {
                row.addView(TextView(context).apply {
                    text = "默认"
                    textSize = 11f
                    setTextColor(Style.TEXT_3)
                    setPadding(dp(7f), dp(2f), dp(7f), dp(2f))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(8f).toFloat()
                        setColor(withAlpha(Style.TEXT_3, 30))
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8f)
                })
            }
            val check = TextView(context).apply {
                if (isActionMenu) {
                    text = "›"
                    textSize = 18f
                    gravity = Gravity.CENTER
                    setTextColor(Style.TEXT_3)
                } else {
                    text = "✓"
                    textSize = 13f
                    typeface = Style.medium
                    gravity = Gravity.CENTER
                    setTextColor(Style.ON_ACCENT)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Style.ACCENT)
                    }
                }
            }
            row.addView(check, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { marginStart = dp(10f) })

            rows += row
            labels += tv
            badges += check
            styleRow(idx, isSelected)

            row.setOnClickListener {
                if (picked) return@setOnClickListener
                picked = true
                row.hapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                rows.indices.forEach { k -> styleRow(k, k == idx) }
                if (!Skin.calm) {
                    check.scaleX = 0.6f; check.scaleY = 0.6f
                    check.animate().scaleX(1f).scaleY(1f).setDuration(150).setInterpolator(EASE_OUT).start()
                    row.postDelayed({ handle.dismiss { onSelect(idx) } }, 90L)
                } else {
                    handle.dismiss { onSelect(idx) }
                }
            }
            list.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            })
        }

        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.56f).roundToInt()
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxScrollH, MeasureSpec.AT_MOST))
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        handle.content.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        if (selectedIndex in rows.indices) {
            scroll.post {
                val target = rows[selectedIndex]
                val y = (target.top - dp(80f)).coerceAtLeast(0)
                scroll.scrollTo(0, y)
            }
        }
        present(handle, rows)
    }

    /** A sheet with a content of its own; [build] fills it and is given the way to close it. */
    fun showCustomSheet(context: Context, title: String, subtitle: String? = null, onClosed: () -> Unit = {},
                        build: (LinearLayout, close: () -> Unit) -> Unit) {
        val handle = createSheet(context = context, title = title, subtitle = subtitle, onCancel = onClosed)
        build(handle.content) { handle.dismiss(onClosed) }
        present(handle)
    }

    /**
     * Level-3 styled confirmation bottom sheet (e.g. HDR+ warning).
     */
    fun showConfirmSheet(
        context: Context,
        title: String,
        message: String,
        confirmLabel: String,
        cancelLabel: String = "取消",
        onConfirm: () -> Unit,
        onCancel: () -> Unit = {},
    ) {
        fun dp(v: Float) = Style.dp(context, v)
        val handle = createSheet(context = context, title = title, onCancel = onCancel)
        handle.content.addView(TextView(context).apply {
            text = message
            textSize = 14f
            setTextColor(Style.TEXT_2)
            setLineSpacing(dp(4f).toFloat(), 1f)
            setPadding(dp(4f), dp(2f), dp(4f), dp(16f))
        })
        val btnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val cancelBtn = pillButton(context, cancelLabel, accent = false) {
            handle.dismiss { onCancel() }
        }
        val okBtn = pillButton(context, confirmLabel, accent = true) {
            handle.dismiss { onConfirm() }
        }
        btnRow.addView(cancelBtn, LinearLayout.LayoutParams(0, dp(46f), 1f).apply { marginEnd = dp(8f) })
        btnRow.addView(okBtn, LinearLayout.LayoutParams(0, dp(46f), 1f))
        handle.content.addView(btnRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        present(handle)
    }

    /**
     * Level-3 styled text input bottom sheet (e.g. 存为预设).
     */
    fun showInputSheet(
        context: Context,
        title: String,
        message: String,
        initialText: String,
        hint: String,
        confirmLabel: String = "保存",
        cancelLabel: String = "取消",
        onConfirm: (String) -> Unit,
    ) {
        fun dp(v: Float) = Style.dp(context, v)
        val handle = createSheet(context = context, title = title, resizeForIme = true)
        handle.content.addView(TextView(context).apply {
            text = message
            textSize = 13.5f
            setTextColor(Style.TEXT_2)
            setLineSpacing(dp(3f).toFloat(), 1f)
            setPadding(dp(4f), 0, dp(4f), dp(12f))
        })
        val field = EditText(context).apply {
            setText(initialText)
            selectAll()
            setSingleLine(true)
            textSize = 15.5f
            setTextColor(Style.TEXT)
            setHintTextColor(Style.TEXT_3)
            this.hint = hint
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(Style.SURFACE_2)
                setStroke(dp(1.2f).coerceAtLeast(1), withAlpha(Style.ACCENT, 160))
            }
        }
        handle.content.addView(field, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14f)
        })
        val btnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(pillButton(context, cancelLabel, accent = false) { handle.dismiss() },
            LinearLayout.LayoutParams(0, dp(46f), 1f).apply { marginEnd = dp(8f) })
        btnRow.addView(pillButton(context, confirmLabel, accent = true) {
            val v = field.text.toString()
            handle.dismiss { onConfirm(v) }
        }, LinearLayout.LayoutParams(0, dp(46f), 1f))
        handle.content.addView(btnRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        present(handle)
        field.post { field.requestFocus() }
    }

    private fun pillButton(context: Context, label: String, accent: Boolean, onClick: () -> Unit): TextView {
        fun dp(v: Float) = Style.dp(context, v)
        return TextView(context).apply {
            text = label
            textSize = 15f
            typeface = Style.medium
            gravity = Gravity.CENTER
            setTextColor(if (accent) Style.ON_ACCENT else Style.TEXT)
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                if (accent) {
                    setColor(Style.ACCENT)
                } else if (isDarkGlass()) {
                    setColor(0x16ffffff)
                    setStroke(dp(1f).coerceAtLeast(1), 0x1cffffff)
                } else {
                    setColor(Style.SURFACE_2)
                    setStroke(dp(1f).coerceAtLeast(1), Style.HAIRLINE)
                }
            }
            Style.pressable(this)
            setOnClickListener {
                hapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    private fun mixColor(a: Int, b: Int, t: Float): Int {
        val inv = 1f - t
        val aa = (Color.alpha(a) * inv + Color.alpha(b) * t).roundToInt().coerceIn(0, 255)
        val r = (Color.red(a) * inv + Color.red(b) * t).roundToInt().coerceIn(0, 255)
        val g = (Color.green(a) * inv + Color.green(b) * t).roundToInt().coerceIn(0, 255)
        val bl = (Color.blue(a) * inv + Color.blue(b) * t).roundToInt().coerceIn(0, 255)
        return Color.argb(aa, r, g, bl)
    }
}
