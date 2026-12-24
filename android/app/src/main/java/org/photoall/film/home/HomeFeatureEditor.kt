package org.photoall.film.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.photoall.film.R
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.OneMoreGlass

internal fun HomeActivity.editHomeFeatures(index: Int = 0, holding: Boolean = false) {
    if (homeEditing != null || sheetProgress > 0.001f || launchingCamera) return
    val edit = HomeEdit(this, index)
    homeEditing = edit
    edit.start(holding)
}

/** Drag-and-drop home shortcut grid editor (pencil button & long-press). */
internal class HomeEdit(private val host: HomeActivity, private var selected: Int) {
    val draft = MutableList<HomeActivity.Feature?>(4) { host.featureOrder.getOrNull(it) }
    private val normalTop = host.topActions
    private val topRow = normalTop.parent as LinearLayout
    private val actions = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
    private val dock = OneMoreGlass.clearPill(host, 31f, pill = false, tintAlpha = .58f, pullable = false)
    private val dockRow = LinearLayout(host).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(host.dp(6), host.dp(5), host.dp(6), host.dp(5))
    }
    private val slots = arrayOfNulls<OneMoreGlass.GlassView>(4)
    private val tools = mutableMapOf<HomeActivity.Feature, TextView>()
    private val shelf = HorizontalScrollView(host).apply {
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(host.dp(14))
        overScrollMode = View.OVER_SCROLL_NEVER
    }
    private val items = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL }
    private var pendingTool: HomeActivity.Feature? = null
    private var cancelNative = false
    private lateinit var remove: TextView
    private val frozen = mutableListOf<View>()
    private val inactive = listOf((host.column.getChildAt(0) as LinearLayout).getChildAt(1),
        host.column.getChildAt(1), host.column.getChildAt(3))
    private val back = object : androidx.activity.OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = finish(false)
    }
    private val motion get() = android.animation.ValueAnimator.areAnimatorsEnabled()
    private var from = -1
    val touching get() = from >= 0
    private var source: HomeActivity.Feature? = null
    private var shadow: View? = null
    private var over = -1
    private var interrupted = false
    private val loc = IntArray(2)
    private val slop = android.view.ViewConfiguration.get(host).scaledTouchSlop

    fun start(holding: Boolean) {
        host.sheetAnim?.cancel()
        host.studioSheet.visibility = View.INVISIBLE
        normalTop.visibility = View.GONE
        host.techTitle?.apply { sweep = false; selection = false; draggable = false; clickKick = false }
        host.onBackPressedDispatcher.addCallback(host, back)
        fun command(label: String, save: Boolean): View {
            val pill = if (save) OneMoreGlass.tintedPill(host)
                else OneMoreGlass.clearPill(host, tintAlpha = .4f, pullable = false)
            return pill.apply {
                contentDescription = label
                isFocusable = true
                addView(host.text(label, 15f, if (save) host.cOnAccent else host.cTextPrimary, host.mediumFace).apply {
                    gravity = Gravity.CENTER; maxLines = 1
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(-1, -1))
                setOnClickListener { finish(save) }
            }
        }
        actions.addView(command(host.getString(R.string.common_cancel), false), LinearLayout.LayoutParams(host.dp(62), host.dp(44)))
        actions.addView(command(host.getString(R.string.common_done), true), LinearLayout.LayoutParams(host.dp(62), host.dp(44)).apply { marginStart = host.dp(7) })
        topRow.addView(actions, LinearLayout.LayoutParams(-2, host.dp(44)))
        fun freeze(view: View) {
            if (view.isEnabled && (view.isClickable || view.isLongClickable)) {
                frozen.add(view)
                view.isEnabled = false
            }
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) freeze(view.getChildAt(i))
            }
        }
        inactive.forEach {
            freeze(it)
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            it.alpha = .64f
        }
        shelf.addView(items, FrameLayout.LayoutParams(-2, -1))
        dockRow.addView(shelf, LinearLayout.LayoutParams(0, -1, 1f))
        HomeActivity.Feature.entries.forEach { f ->
            val fName = host.featureLabel(f)
            tools[f] = tool(fName, f.icon, "添加$fName", inShelf = true) { place(f, selected) }.apply {
                setOnLongClickListener {
                    if (pendingTool != f) false else {
                        lift(f)
                        true
                    }
                }
            }
        }
        dockRow.addView(View(host).apply { setBackgroundColor(0x21000000) },
            LinearLayout.LayoutParams(host.dp(1), host.dp(26)))
        remove = tool(host.getString(R.string.common_remove), Icon.Kind.TRASH, host.getString(R.string.home_edit_remove_desc)) {
            if (draft[selected] != null && draft.count { it != null } > 1) {
                draft[selected] = null
                redraw()
            }
        }
        tool(host.getString(R.string.common_reset), Icon.Kind.ROTATE, host.getString(R.string.home_edit_reset_desc)) {
            for (i in draft.indices) draft[i] = HomeActivity.DEFAULT_FEATURES.getOrNull(i)
            selected = 0
            redraw()
        }
        dock.addView(dockRow, FrameLayout.LayoutParams(-1, -1))
        host.pagerHost.addView(dock, FrameLayout.LayoutParams(-1, host.dp(64), Gravity.BOTTOM).apply {
            leftMargin = host.dp(12); rightMargin = host.dp(12); bottomMargin = host.navBarBottomPx + host.dp(9)
        })
        val pad = host.pageHome
        pad.setPadding(pad.paddingLeft, pad.paddingTop, pad.paddingRight, host.navBarBottomPx + host.dp(86))
        host.bindHomeFeatures()
        refresh()
        if (holding) {
            host.recentMotion?.pause()
            from = selected
            source = draft[selected]
        }
        if (motion) {
            dock.alpha = 0f
            dock.translationY = host.dp(24).toFloat()
            dock.animate().translationY(0f).alpha(1f).setDuration(210L).start()
        }
        Haptics.tick(host.featureHost)
    }

    private fun tool(label: String, kind: Icon.Kind, desc: String, inShelf: Boolean = false, click: () -> Unit): TextView {
        val button = host.text(label, 11.5f, host.cTextPrimary, host.mediumFace).apply {
            maxLines = 1
            contentDescription = desc
            setPadding(0, host.dp(6), 0, host.dp(2))
            includeFontPadding = false
            setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            gravity = Gravity.CENTER
            isFocusable = true
            val icon = Icon(kind, host.cTextPrimary, 1.75f)
            icon.setBounds(0, 0, host.dp(21), host.dp(21))
            setCompoundDrawables(null, icon, null, null)
            compoundDrawablePadding = host.dp(3)
            setOnClickListener { click() }
        }
        if (inShelf) {
            val width = when (label.length) { 2 -> 50; 3 -> 57; 4 -> 66; else -> 77 }
            items.addView(button, LinearLayout.LayoutParams(host.dp(width), -1))
        } else dockRow.addView(button, LinearLayout.LayoutParams(host.dp(46), -1))
        return button
    }

    fun attach(cell: OneMoreGlass.GlassView, index: Int) {
        slots[index] = cell
        cell.contentDescription = "位置${index + 1}·${draft[index]?.let { host.featureLabel(it) } ?: "空位"}"
        cell.isFocusable = true
        cell.setOnClickListener {
            selected = index
            refresh()
            Haptics.tick(cell)
        }
        val mark = object : View(host) {
            private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                val active = if (shadow == null) selected == index else over == index
                val empty = draft[index] == null
                val radius = minOf(host.dp(24f).toFloat(), height / 2f)
                if (active || empty) {
                    ink.style = Paint.Style.STROKE
                    ink.strokeWidth = host.dp(if (active) 1.7f else 1f).toFloat()
                    ink.color = if (active) host.cAccent else 0x566c6b70
                    if (empty && !active) ink.pathEffect = android.graphics.DashPathEffect(floatArrayOf(5 * host.d, 4 * host.d), 0f)
                    val p = ink.strokeWidth / 2
                    c.drawRoundRect(p, p, width - p, height - p, radius, radius, ink)
                    ink.pathEffect = null
                }
                if (!empty) {
                    ink.style = Paint.Style.FILL
                    ink.color = if (active) host.cAccent else 0x8e73747c.toInt()
                    for (x in 0..1) for (y in -1..1)
                        c.drawCircle(width - (20f - 5f * x) * host.d, height / 2f + y * 5f * host.d, 1.28f * host.d, ink)
                }
            }
        }
        mark.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        cell.addView(mark, FrameLayout.LayoutParams(-1, -1))
    }

    fun refresh() {
        slots.forEachIndexed { i, cell ->
            cell ?: return@forEachIndexed
            cell.isSelected = selected == i
            cell.alpha = if (shadow != null && from == i) .33f else 1f
            cell.getChildAt(cell.childCount - 1).invalidate()
        }
        tools.forEach { (feature, button) ->
            val active = draft[selected] == feature
            button.isSelected = active
            button.background = if (!active) null else GradientDrawable().apply {
                cornerRadius = host.dp(26).toFloat(); setColor(0x25d48c1c)
            }
        }
        remove.isEnabled = draft[selected] != null && draft.count { it != null } > 1
        remove.alpha = if (remove.isEnabled) 1f else .36f
    }

    private fun redraw() {
        host.bindHomeFeatures()
        refresh()
        Haptics.tick(host.featureHost)
        val cell = slots[selected] ?: return
        if (motion) {
            cell.scaleX = .95f; cell.scaleY = .95f
            cell.animate().scaleX(1f).scaleY(1f).setDuration(175L).start()
        }
        cell.announceForAccessibility(cell.contentDescription)
    }

    private fun place(feature: HomeActivity.Feature, target: Int) {
        if (target !in draft.indices) return
        val old = draft.indexOf(feature)
        if (old >= 0) java.util.Collections.swap(draft, old, target) else draft[target] = feature
        selected = target
        redraw()
        if (motion && old >= 0 && old != target && draft[old] != null) {
            val peer = slots[old] ?: return
            peer.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    v.removeOnLayoutChangeListener(this)
                    v.translationX = ((target % 2) - (old % 2)) * (v.width + host.dp(10)).toFloat()
                    v.translationY = ((target / 2) - (old / 2)) *
                        (v.height + host.dp(if (host.featureBand?.short == true) 6 else 10)).toFloat()
                    v.animate().translationX(0f).translationY(0f).setDuration(175L).start()
                }
            })
        }
    }

    private fun View.containsPoint(x: Float, y: Float): Boolean {
        getLocationOnScreen(loc)
        return x >= loc[0] && x < loc[0] + width && y >= loc[1] && y < loc[1] + height
    }

    private fun targetAt(x: Float, y: Float): Int =
        if (dock.containsPoint(x, y)) -1 else slots.indexOfFirst { it?.containsPoint(x, y) == true }

    private fun moveShadow(f: HomeActivity.Feature, x: Float, y: Float) {
        val floating = shadow ?: OneMoreGlass.card(host, 24f, tintAlpha = .9f).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            val line = LinearLayout(host).apply {
                gravity = Gravity.CENTER
                addView(host.homeArt(f, 26f))
                addView(host.text(host.featureLabel(f), 15f, host.cTextPrimary, host.boldFace), LinearLayout.LayoutParams(-2, -2).apply {
                    marginStart = host.dp(6)
                })
            }
            addView(line, FrameLayout.LayoutParams(-1, -1))
            host.pagerHost.addView(this, FrameLayout.LayoutParams(host.dp(139), host.dp(58)))
            shadow = this
            refresh()
        }
        host.pagerHost.getLocationOnScreen(loc)
        floating.translationX = x - loc[0] - host.dp(69.5f)
        floating.translationY = y - loc[1] - host.dp(43)
        val next = targetAt(x, y)
        if (next != over) {
            over = next
            if (next >= 0) Haptics.tick(host.featureHost)
            refresh()
        }
    }

    private fun lift(feature: HomeActivity.Feature) {
        pendingTool = null
        cancelNative = true
        from = draft.size + feature.ordinal
        source = feature
        host.recentMotion?.pause()
        Haptics.tick(host.featureHost)
        moveShadow(feature, host.downScreenX, host.downScreenY)
    }

    fun dispatch(ev: MotionEvent): Boolean {
        val x = ev.rawX; val y = ev.rawY
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            cancelDrag()
            interrupted = false
            val slot = targetAt(x, y)
            if (slot >= 0) {
                from = slot
                source = draft[slot]
            } else {
                if (!shelf.containsPoint(x, y)) return false
                pendingTool = tools.entries.firstOrNull { it.value.containsPoint(x, y) }?.key
                return false
            }
            host.recentMotion?.pause()
            return true
        }
        pendingTool?.let { feature ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val dx = kotlin.math.abs(x - host.downScreenX)
                    val dy = y - host.downScreenY
                    if (dy < -slop && -dy > dx) lift(feature)
                    else if (dx > slop || dy > slop) pendingTool = null
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN ->
                    pendingTool = null
            }
        }
        if (cancelNative) {
            cancelNative = false
            host.cancelShelfTouch(ev)
        }
        if (interrupted) return true
        if (from == -1) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                interrupted = true
                cancelDrag()
            }
            MotionEvent.ACTION_MOVE -> {
                val f = source
                if (f != null && (shadow != null || kotlin.math.hypot(x - host.downScreenX, y - host.downScreenY) > slop))
                    moveShadow(f, x, y)
            }
            MotionEvent.ACTION_UP -> {
                val f = source
                val dragged = shadow != null
                val origin = from
                val to = targetAt(x, y)
                cancelDrag()
                if (dragged && f != null) {
                    if (to >= 0) place(f, to)
                } else if (origin in draft.indices) {
                    if (to == origin) slots[origin]?.performClick()
                } else if (f != null && tools[f]?.containsPoint(x, y) == true) {
                    tools[f]?.performClick()
                }
            }
        }
        return true
    }

    fun cancelDrag() {
        pendingTool = null
        cancelNative = false
        if (from == -1 && shadow == null) return
        shadow?.let { host.pagerHost.removeView(it) }
        shadow = null; source = null; from = -1; over = -1
        host.recentMotion?.resume()
        host.featureHost.post { host.updateRecentFit() }
        refresh()
    }

    private fun finish(save: Boolean) {
        if (host.homeEditing !== this) return
        cancelDrag()
        back.remove()
        host.homeEditing = null
        if (save) {
            val order = draft.take(if (draft[2] == null && draft[3] == null) 2 else 4)
            if (order != host.featureOrder) {
                host.featureOrder = order
                host.getSharedPreferences(HomeActivity.PREFS, Context.MODE_PRIVATE).edit()
                    .putString(HomeActivity.KEY_HOME_FEATURES, order.joinToString(",") { it?.key ?: "-" }).apply()
            }
            Haptics.confirm(host.featureHost)
        }
        dock.animate().cancel()
        host.pagerHost.removeView(dock)
        topRow.removeView(actions)
        normalTop.visibility = View.VISIBLE
        host.techTitle?.apply {
            selection = true; draggable = true; clickKick = true; sweep = true
            onHostResume()
        }
        frozen.forEach { it.isEnabled = true }
        inactive.forEach {
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            it.alpha = 1f
        }
        host.studioSheet.visibility = View.VISIBLE
        host.pageHome.setPadding(host.pageHome.paddingLeft, host.pageHome.paddingTop, host.pageHome.paddingRight, host.peekHeightPx() + host.dp(8))
        host.bindHomeFeatures()
        host.rebuildStudioGrid()
        host.updateHomeBook()
    }
}
