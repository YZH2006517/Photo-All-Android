package org.photoall.film.settings

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import org.photoall.film.ui.Icon
import org.photoall.film.ui.Skin
import org.photoall.film.ui.Style
import org.photoall.film.ui.Slider
import org.photoall.film.ui.hapticFeedback

/**
 * Scrolling list of the settings, grouped, separated by hairlines. Long-press a row to reset it.
 * By default every setting of the device; [only] narrows it (an import's engine parameters,
 * kept in [store] of its own), [onBench] null leaves the test bench out.
 */
class SettingsPanel(
    context: Context,
    private val store: SettingValues,
    onBench: (() -> Unit)?,
    onClose: () -> Unit,
    title: String = "参数",
    only: (Setting) -> Boolean = { true },
    private val open: MutableSet<String> = openOnDevice,
    /** Film engine tuning bench entry replacing raw engine parameter sections in device settings. */
    onTune: (() -> Unit)? = null,
    /** Diagnostics to copy when something does not work (the device's settings only). */
    /** 日志, the last entry (the device's settings only): what to send when something goes wrong. */
    onLog: (() -> Unit)? = null,
    /** 更新内容 (the device's settings only): what this version brought, tagged NEW until seen. */
    onWhatsNew: (() -> Unit)? = null,
    /** Tabs across the top, one group to a tab (an import's parameters), instead of folding sections. */
    private val tabbed: Boolean = false,
    /** Groups in this order first (the rest after, as listed); empty: the list's own order. */
    groupOrder: List<String> = emptyList(),
    /** The title row (title, 恢复默认, 完成); off where the panel sits inside another screen. */
    showHeader: Boolean = true,
) : LinearLayout(context) {
    private var tabBar: View? = null
    private val refreshers = mutableListOf<() -> Unit>()

    init {
        orientation = VERTICAL
        setBackgroundColor(Style.BG) // opaque: nothing underneath to blend
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(10), dp(8), dp(10))
            addView(text(title, 20f).apply { typeface = Style.medium }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (onBench != null) addView(action("测试台", Style.TEXT_2) { onBench() })
            // only what this panel shows goes back to its defaults (a page of the film engine
            // must not reset the theme, the camera and the rest)
            addView(action("恢复默认", Style.TEXT_2) {
                val shown = Settings.all.filter { it.group.isNotEmpty() && only(it) }
                if (shown.size == Settings.all.count { it.group.isNotEmpty() }) store.resetAll()
                else shown.forEach { store[it.key] = it.default }
                refresh()
            })
            addView(action("完成", Style.ACCENT) { onClose() })
        }
        val list = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(40))
            // no LayoutTransition: it laid the whole list out again every frame of the 200 ms
            // (~80 ms a frame with a section of 18 opened, measured 2026-12-08); a section fades in
        }
        if (onTune != null) list.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(54)
            setPadding(dp(14), dp(10), dp(10), dp(10))
            background = Style.surface(context, fill = Style.SURFACE, radiusDp = 14f, stroke = Style.ACCENT)
            addView(android.widget.ImageView(context).apply {
                setImageDrawable(org.photoall.film.ui.Icon(org.photoall.film.ui.Icon.Kind.TUNE, Style.ACCENT, 1.8f))
            }, LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) })
            addView(text("调参台", 16f).apply { typeface = Style.medium; setTextColor(Style.ACCENT) },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(android.widget.ImageView(context).apply {
                setImageDrawable(org.photoall.film.ui.Icon(org.photoall.film.ui.Icon.Kind.CHEVRON, Style.ACCENT, 1.8f))
            }, LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
            Style.pressable(this)
            setOnClickListener { onTune() }
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        // One section per topic, folded until opened (the list was long and mixed). A topic's
        // settings are together even where the list interleaves them.
        val groups = LinkedHashMap<String, MutableList<Setting>>()
        for (setting in Settings.all) {
            if (setting.group.isEmpty()) continue // set elsewhere (e.g. the camera's LUT picker)
            if (!only(setting)) continue
            groups.getOrPut(setting.group) { mutableListOf() } += setting
        }
        if (groupOrder.isNotEmpty()) {
            val ordered = groups.entries.sortedBy { (name, _) -> groupOrder.indexOf(name).let { if (it < 0) groupOrder.size else it } }
            groups.clear()
            ordered.forEach { (k, v) -> groups[k] = v }
        }
        if (tabbed) {
            // one group shown at a time, chosen from styled capsule tabs with smooth slide+fade
            val bodies = groups.map { (_, items) ->
                LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPadding(dp(14), dp(4), dp(14), dp(6))
                    background = Style.surface(context, fill = Style.SURFACE, radiusDp = 14f)
                    items.forEachIndexed { i, setting ->
                        if (i > 0) addView(Style.hairline(context), LayoutParams(LayoutParams.MATCH_PARENT, 1))
                        addView(row(setting))
                    }
                }
            }
            bodies.forEach { list.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
            val names = groups.keys.toList()
            val labels = mutableListOf<TextView>()
            var activeTab = -1
            var tabScroll: android.widget.HorizontalScrollView? = null
            // Shared GPU-composited sliding highlight pill behind the active tab (zero layout thrash)
            val slidingPill = View(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor((Style.ACCENT and 0x00FFFFFF) or 0x22000000)
                    setStroke(dp(1).coerceAtLeast(1), (Style.ACCENT and 0x00FFFFFF) or 0x99000000.toInt())
                }
                visibility = INVISIBLE
            }
            var pillBaseW = 0
            fun movePillTo(i: Int, animate: Boolean) {
                val target = labels.getOrNull(i) ?: return
                val apply: () -> Unit = {
                    if (target.width > 0) {
                        if (pillBaseW <= 0) {
                            pillBaseW = target.width
                            slidingPill.layoutParams = android.widget.FrameLayout.LayoutParams(pillBaseW, dp(32)).apply {
                                gravity = Gravity.CENTER_VERTICAL
                            }
                            slidingPill.pivotX = 0f
                            slidingPill.pivotY = dp(16).toFloat()
                        }
                        val tx = target.left.toFloat()
                        val sx = target.width.toFloat() / pillBaseW.toFloat()
                        slidingPill.visibility = VISIBLE
                        slidingPill.animate().cancel()
                        if (animate && !Skin.calm) {
                            slidingPill.animate()
                                .translationX(tx)
                                .scaleX(sx)
                                .setDuration(235L)
                                .setInterpolator(ACCORDION_EASE)
                                .withLayer()
                                .start()
                        } else {
                            slidingPill.translationX = tx
                            slidingPill.scaleX = sx
                        }
                    }
                }
                if (target.width > 0) apply() else target.post(apply)
            }
            fun styleTab(t: TextView, selected: Boolean) {
                t.setTextColor(if (selected) Style.ACCENT else Style.TEXT_2)
                t.typeface = if (selected) Style.medium else Style.regular
            }
            fun show(i: Int, animate: Boolean) {
                if (i == activeTab) return
                val prev = activeTab
                activeTab = i
                val dir = if (prev < 0 || i > prev) 1f else -1f
                bodies.forEachIndexed { k, b ->
                    b.animate().cancel()
                    if (k == i) {
                        b.visibility = VISIBLE
                        if (animate && !Skin.calm) {
                            b.alpha = 0f
                            b.translationX = dir * dp(14).toFloat()
                            b.animate().alpha(1f).translationX(0f).setDuration(185)
                                .setInterpolator(ACCORDION_EASE).withLayer().start()
                        } else {
                            b.alpha = 1f; b.translationX = 0f
                        }
                    } else {
                        b.visibility = GONE
                        b.alpha = 1f; b.translationX = 0f
                    }
                }
                labels.forEachIndexed { k, t -> styleTab(t, k == i) }
                movePillTo(i, animate)
                tabScroll?.let { sv ->
                    val target = labels.getOrNull(i) ?: return@let
                    sv.post {
                        val cx = target.left + target.width / 2 - sv.width / 2
                        sv.smoothScrollTo(cx.coerceAtLeast(0), 0)
                    }
                }
                open.clear(); open += names[i]
            }
            tabBar = android.widget.HorizontalScrollView(context).apply {
                tabScroll = this
                isHorizontalScrollBarEnabled = false
                isHorizontalFadingEdgeEnabled = true
                setFadingEdgeLength(dp(24))
                val tabRow = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    names.forEachIndexed { i, name ->
                        addView(text(name, 14f).apply {
                            gravity = Gravity.CENTER
                            setPadding(dp(13), dp(5), dp(13), dp(5))
                            Style.pressable(this)
                            setOnClickListener {
                                hapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                show(i, animate = true)
                            }
                            labels += this
                        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(6) })
                    }
                }
                val track = android.widget.FrameLayout(context).apply {
                    addView(slidingPill, android.widget.FrameLayout.LayoutParams(dp(48), dp(32), Gravity.CENTER_VERTICAL))
                    addView(tabRow, android.widget.FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
                }
                addView(track)
            }
            show(names.indexOfFirst { it in open }.coerceAtLeast(0), animate = false)
        } else for ((name, items) in groups) {
            val isOpen = name in open
            val divider = Style.hairline(context).apply {
                visibility = if (isOpen) VISIBLE else GONE
            }
            val body = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(14), 0, dp(14), dp(8))
                visibility = if (isOpen) VISIBLE else GONE
                items.forEachIndexed { i, setting ->
                    if (i > 0) addView(Style.hairline(context), LayoutParams(LayoutParams.MATCH_PARENT, 1))
                    addView(row(setting))
                }
            }
            val titleView = text(name, 16f).apply {
                typeface = Style.medium
                setTextColor(if (isOpen) Style.ACCENT else Style.TEXT)
            }
            // the count reads on the card (it was grey on grey): the ink at a soft wash, numerals even
            val countPill = text("${items.size} 项", 11.5f).apply {
                setTextColor(Style.TEXT_2)
                Style.numeric(this)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = GradientDrawable().apply {
                    cornerRadius = dp(9).toFloat()
                    setColor((Style.TEXT and 0x00FFFFFF) or 0x14000000)
                }
            }
            val chevron = ImageView(context).apply {
                setImageDrawable(Icon(Icon.Kind.CHEVRON, if (isOpen) Style.ACCENT else Style.TEXT_2, 1.8f))
                rotation = if (isOpen) 90f else 0f
            }
            var anim: ValueAnimator? = null
            val card = LinearLayout(context).apply {
                orientation = VERTICAL
                background = Style.surface(context, fill = Style.SURFACE, radiusDp = 14f)
            }
            val head = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(54)
                setPadding(dp(14), 0, dp(12), 0)
                Style.pressable(this)
                addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(countPill)
                addView(chevron, LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
                setOnClickListener {
                    hapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    val opening = name !in open
                    if (opening) open += name else open -= name
                    titleView.setTextColor(if (opening) Style.ACCENT else Style.TEXT)
                    chevron.setImageDrawable(Icon(Icon.Kind.CHEVRON, if (opening) Style.ACCENT else Style.TEXT_2, 1.8f))
                    chevron.animate().rotation(if (opening) 90f else 0f).setDuration(200)
                        .setInterpolator(ACCORDION_EASE).start()

                    anim?.cancel()
                    if (Skin.calm) {
                        divider.visibility = if (opening) VISIBLE else GONE
                        body.visibility = if (opening) VISIBLE else GONE
                        body.alpha = 1f; body.translationY = 0f
                        body.layoutParams = body.layoutParams.apply { height = LayoutParams.WRAP_CONTENT }
                        return@setOnClickListener
                    }

                    val targetW = (card.width).takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels - dp(32))
                    if (opening) {
                        divider.visibility = VISIBLE
                        divider.alpha = 0f
                        divider.animate().alpha(1f).setDuration(180).start()
                        body.visibility = VISIBLE
                        body.measure(
                            MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                        )
                        val targetH = body.measuredHeight.coerceAtLeast(1)
                        val startH = if (body.layoutParams.height > 0) body.layoutParams.height else 0
                        body.layoutParams = body.layoutParams.apply { height = startH }
                        body.alpha = 0f
                        body.translationY = -dp(6).toFloat()
                        body.setLayerType(LAYER_TYPE_HARDWARE, null)
                        anim = ValueAnimator.ofFloat(0f, 1f).apply {
                            duration = 225
                            interpolator = ACCORDION_EASE
                            addUpdateListener { a ->
                                val t = a.animatedValue as Float
                                body.layoutParams.height = (startH + (targetH - startH) * t).toInt()
                                body.alpha = (t * 1.25f).coerceAtMost(1f)
                                body.translationY = -dp(6) * (1f - t)
                                body.requestLayout()
                            }
                            addListener(object : AnimatorListenerAdapter() {
                                override fun onAnimationEnd(animation: Animator) {
                                    body.setLayerType(LAYER_TYPE_NONE, null)
                                    body.layoutParams.height = LayoutParams.WRAP_CONTENT
                                    body.alpha = 1f; body.translationY = 0f
                                    body.requestLayout()
                                }
                                override fun onAnimationCancel(animation: Animator) {
                                    body.setLayerType(LAYER_TYPE_NONE, null)
                                }
                            })
                            start()
                        }
                    } else {
                        val startH = body.height.takeIf { it > 0 } ?: body.measuredHeight
                        if (startH <= 0) {
                            divider.visibility = GONE
                            body.visibility = GONE
                            return@setOnClickListener
                        }
                        divider.animate().alpha(0f).setDuration(130).start()
                        body.setLayerType(LAYER_TYPE_HARDWARE, null)
                        anim = ValueAnimator.ofFloat(1f, 0f).apply {
                            duration = 175
                            interpolator = ACCORDION_EASE
                            addUpdateListener { a ->
                                val t = a.animatedValue as Float
                                body.layoutParams.height = (startH * t).toInt()
                                body.alpha = t
                                body.translationY = -dp(5) * (1f - t)
                                body.requestLayout()
                            }
                            addListener(object : AnimatorListenerAdapter() {
                                override fun onAnimationEnd(animation: Animator) {
                                    body.setLayerType(LAYER_TYPE_NONE, null)
                                    body.visibility = GONE
                                    divider.visibility = GONE
                                    body.layoutParams.height = LayoutParams.WRAP_CONTENT
                                    body.alpha = 1f; body.translationY = 0f
                                    body.requestLayout()
                                }
                                override fun onAnimationCancel(animation: Animator) {
                                    body.setLayerType(LAYER_TYPE_NONE, null)
                                }
                            })
                            start()
                        }
                    }
                }
            }
            card.addView(head)
            card.addView(divider, LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                marginStart = dp(14); marginEnd = dp(14)
            })
            card.addView(body)
            list.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        // 更新内容: this version's changes, an accent card above 日志
        if (onWhatsNew != null) list.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(54)
            setPadding(dp(14), dp(10), dp(10), dp(10))
            background = Style.surface(context, fill = Style.SURFACE, radiusDp = 14f, stroke = Style.ACCENT)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text("V${WhatsNewActivity.VERSION} 更新内容", 16f).apply { typeface = Style.medium; setTextColor(Style.ACCENT) })
                if (!WhatsNewActivity.seen(context)) addView(WhatsNewActivity.newTag(context).apply { tag = "new" },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(android.widget.ImageView(context).apply {
                setImageDrawable(org.photoall.film.ui.Icon(org.photoall.film.ui.Icon.Kind.CHEVRON, Style.ACCENT, 1.8f))
            }, LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
            Style.pressable(this)
            setOnClickListener {
                findViewWithTag<View>("new")?.visibility = View.GONE
                onWhatsNew()
            }
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        // 日志: the diagnostics and the errors handled, to send to the developer
        if (onLog != null) list.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(54)
            setPadding(dp(14), dp(10), dp(10), dp(10))
            background = Style.surface(context, fill = Style.SURFACE, radiusDp = 14f)
            addView(text("日志", 16f).apply { typeface = Style.medium }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(android.widget.ImageView(context).apply {
                setImageDrawable(org.photoall.film.ui.Icon(org.photoall.film.ui.Icon.Kind.CHEVRON, Style.TEXT_2, 1.8f))
            }, LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
            Style.pressable(this)
            setOnClickListener { onLog() }
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8); bottomMargin = dp(8) })
        // the last thing on the full settings screen: who made it, on what terms, where it lives
        if (onLog != null) list.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(24), dp(18), dp(28))
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
            addView(text("Photo All" + (version?.let { " · $it" } ?: "") + " · YZH2006517", 12.5f).apply { typeface = Style.medium; setTextColor(Style.TEXT_2) })
            addView(text("CC BY-NC 4.0", 11.5f).apply {
                setTextColor(Style.TEXT_3); gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0)
            })
            addView(text("github.com/YZH2006517", 12.5f).apply {
                setTextColor(Style.ACCENT); typeface = Style.medium
                setPadding(dp(12), dp(8), dp(12), dp(8))
                Style.pressable(this)
                setOnClickListener {
                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/YZH2006517"))) }
                }
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        if (showHeader) addView(header)
        tabBar?.let { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, dp(44))) }
        addView(Style.hairline(context), LayoutParams(LayoutParams.MATCH_PARENT, 1))
        addView(ScrollView(context).apply { addView(list) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun refresh() = refreshers.forEach { it() }

    private companion object {
        /** Sections open, kept while the app runs (the screen is rebuilt on a theme change). */
        val openOnDevice = mutableSetOf<String>()
        val ACCORDION_EASE = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    }

    private fun row(setting: Setting): View = when (setting) {
        is Setting.Slider -> sliderRow(setting)
        is Setting.Toggle -> Switch(context).apply {
            text = setting.label
            textSize = 15f
            setTextColor(Style.TEXT)
            minHeight = dp(52)
            setPadding(0, dp(6), 0, dp(6))
            Style.switch(this)
            val sync = { isChecked = store.flag(setting.key) }
            sync()
            refreshers += sync
            setOnCheckedChangeListener { _, on ->
                if (on == store.flag(setting.key)) return@setOnCheckedChangeListener
                store[setting.key] = if (on) 1f else 0f
            }
            resettable(setting)
        }
        is Setting.Choice -> choiceRow(setting)
    }

    /**
     * Level-2 choice trigger row with styled value capsule + Level-3 animated choice sheet.
     */
    private fun choiceRow(setting: Setting.Choice): View {
        val valueText = text("", 13.5f).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        val arrow = ImageView(context).apply {
            setImageDrawable(Icon(Icon.Kind.CHEVRON, Style.TEXT_3, 1.7f))
        }
        val pill = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11), dp(6), dp(8), dp(6))
            addView(valueText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(arrow, LayoutParams(dp(14), dp(14)).apply { marginStart = dp(5) })
        }
        val defaultIdx = setting.default.toInt().coerceIn(0, setting.options.lastIndex)
        if (setting.key == Settings.WHITE_MODE) {
            val seg = org.photoall.film.ui.Segmented(context, setting.options)
            val sync = {
                val idx = store[setting.key].toInt().coerceIn(0, setting.options.lastIndex)
                seg.select(idx, animate = false)
            }
            seg.onPick = { picked ->
                hapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (picked != store[setting.key].toInt()) store[setting.key] = picked.toFloat()
            }
            sync()
            refreshers += sync
            return LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(0, dp(10), 0, dp(10))
                addView(text(setting.label, 15f).apply { typeface = Style.medium })
                addView(seg, LayoutParams(LayoutParams.MATCH_PARENT, dp(36)).apply { topMargin = dp(8) })
                resettable(setting)
            }
        }
        fun stylePill(idx: Int, pulse: Boolean) {
            val changed = idx != defaultIdx
            valueText.text = setting.options[idx]
            valueText.setTextColor(if (changed) Style.ACCENT else Style.TEXT_2)
            valueText.typeface = if (changed) Style.medium else Style.regular
            arrow.setImageDrawable(Icon(Icon.Kind.CHEVRON, if (changed) Style.ACCENT else Style.TEXT_3, 1.7f))
            pill.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                if (changed) {
                    setColor((Style.ACCENT and 0x00FFFFFF) or 0x1A000000)
                    setStroke(dp(1).coerceAtLeast(1), (Style.ACCENT and 0x00FFFFFF) or 0x77000000)
                } else {
                    setColor(Style.SURFACE_2)
                    setStroke(dp(1).coerceAtLeast(1), Style.HAIRLINE)
                }
            }
            if (pulse && !Skin.calm) {
                pill.scaleX = 0.94f; pill.scaleY = 0.94f
                pill.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(ACCORDION_EASE).start()
            }
        }
        val sync = {
            val idx = store[setting.key].toInt().coerceIn(0, setting.options.lastIndex)
            stylePill(idx, pulse = false)
        }
        sync()
        refreshers += sync
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(54)
            setPadding(0, dp(6), 0, dp(6))
            Style.pressable(this)
            addView(text(setting.label, 15f), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.05f).apply { marginEnd = dp(10) })
            addView(pill, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.25f))
            setOnClickListener {
                hapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                val cur = store[setting.key].toInt().coerceIn(0, setting.options.lastIndex)
                SettingsSheets.showChoiceSheet(
                    context = context,
                    title = setting.label,
                    options = setting.options,
                    selectedIndex = cur,
                    defaultIndex = defaultIdx,
                    onSelect = { picked ->
                        if (picked != store[setting.key].toInt()) {
                            store[setting.key] = picked.toFloat()
                        }
                        stylePill(picked, pulse = true)
                    },
                )
            }
            resettable(setting)
        }
    }

    private fun sliderRow(setting: Setting.Slider): View {
        val steps = if (setting.integer) (setting.max - setting.min).toInt() else 1000
        val value = org.photoall.film.ui.SlidingNumberView(context).apply {
            textSize = 14f
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            minimumWidth = dp(64)
            setTextColor(Style.TEXT_2)
        }
        // Not a SeekBar: see Slider (dozens of them scrolling flooded the main thread).
        val seek = Slider(context).apply { max = steps }
        fun label(v: Float) = when (setting.key) {
            Settings.SHUTTER -> Settings.shutterLabel(v)
            Settings.ISO -> Settings.iso(v).toString()
            else -> setting.format.format(v)
        }
        fun toValue(progress: Int) = setting.min + (setting.max - setting.min) * progress / steps
        // a value moved off its default shows in the accent, as a changed choice does
        fun tint(v: Float) = value.setTextColor(if (Math.abs(v - setting.default) > 1e-4f) Style.ACCENT else Style.TEXT_2)
        var syncedOnce = false
        val sync = {
            val v = store[setting.key]
            seek.progress = Math.round((v - setting.min) / (setting.max - setting.min) * steps)
            value.setTextAnimated(label(v), animate = syncedOnce)
            syncedOnce = true
            tint(v)
        }
        sync()
        refreshers += sync
        seek.onChange = { progress ->
            val v = toValue(progress)
            value.setTextAnimated(label(v), animate = false)
            tint(v)
            store[setting.key] = v
        }
        return LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, dp(12), 0, dp(8))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text(setting.label, 15f), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(value)
            })
            addView(seek)
            resettable(setting)
        }
    }

    private fun View.resettable(setting: Setting) = setOnLongClickListener {
        store[setting.key] = setting.default
        refresh()
        true
    }

    private fun action(label: String, colour: Int, onClick: () -> Unit) = Button(context).apply {
        text = label
        Style.textButton(this)
        setTextColor(colour)
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setOnClickListener { onClick() }
    }

    private fun text(s: String, size: Float) = TextView(context).apply {
        text = s
        textSize = size
        setTextColor(Style.TEXT)
    }

    private fun dp(v: Int) = Style.dp(context, v.toFloat())
}
