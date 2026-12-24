package org.photoall.film.archive

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.Style
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Local storage kept for Blind Box quest metadata (used by `ArchiveTools`).
 * Strictly isolated in its own SharedPreferences ("archive-academy").
 */
object ArchiveProgress {
    private const val PREFS = "archive-academy"
    private const val KEY_QUEST_FILM = "quest_film_id"
    private const val KEY_QUEST_NAME = "quest_film_name"
    private const val KEY_QUEST_THEME = "quest_theme"
    private const val KEY_QUEST_COUNT = "quest_count"

    data class ActiveQuest(
        val filmId: String,
        val filmName: String,
        val theme: String,
        val count: Int,
    )

    fun activeQuest(context: Context): ActiveQuest? {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = sp.getString(KEY_QUEST_FILM, null) ?: return null
        val name = sp.getString(KEY_QUEST_NAME, null) ?: return null
        val theme = sp.getString(KEY_QUEST_THEME, null) ?: return null
        val count = sp.getInt(KEY_QUEST_COUNT, 6)
        return ActiveQuest(id, name, theme, count)
    }

    fun saveQuest(context: Context, quest: ActiveQuest?) {
        val ed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (quest == null) {
            ed.remove(KEY_QUEST_FILM).remove(KEY_QUEST_NAME).remove(KEY_QUEST_THEME).remove(KEY_QUEST_COUNT)
        } else {
            ed.putString(KEY_QUEST_FILM, quest.filmId)
                .putString(KEY_QUEST_NAME, quest.filmName)
                .putString(KEY_QUEST_THEME, quest.theme)
                .putInt(KEY_QUEST_COUNT, quest.count)
        }
        ed.apply()
    }
}

/**
 * Renders the three inline marks preserved verbatim from `docs/PhotoAll_暗房志_课堂与指南大纲.html`:
 *   `<span class="em-big">…</span>` -> enlarged bold red (#FCA5A5)
 *   `<sub>…</sub>` -> subscript 0.72x
 *   `<sup>…</sup>` -> superscript 0.72x
 */
object OutlineRichText {
    private val MARKS = arrayOf(
        "<span class=\"em-big\">" to "</span>",
        "<sub>" to "</sub>",
        "<sup>" to "</sup>",
    )

    fun format(source: String, baseSp: Float): CharSequence {
        if ('<' !in source) return source
        val out = SpannableStringBuilder()
        var pos = 0
        val len = source.length
        while (pos < len) {
            var hitIdx = -1
            var hitMark = -1
            for (m in MARKS.indices) {
                val i = source.indexOf(MARKS[m].first, pos)
                if (i >= 0 && (hitIdx < 0 || i < hitIdx)) {
                    hitIdx = i
                    hitMark = m
                }
            }
            if (hitIdx < 0) {
                out.append(source, pos, len)
                break
            }
            val openLen = MARKS[hitMark].first.length
            val closeIdx = source.indexOf(MARKS[hitMark].second, hitIdx + openLen)
            if (closeIdx < 0) {
                out.append(source, pos, len)
                break
            }
            if (hitIdx > pos) out.append(source, pos, hitIdx)
            val start = out.length
            out.append(source, hitIdx + openLen, closeIdx)
            val end = out.length
            when (hitMark) {
                0 -> {
                    out.setSpan(RelativeSizeSpan((baseSp + 1.5f) / baseSp), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(ForegroundColorSpan(0xfffca5a5.toInt()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                1 -> {
                    out.setSpan(SubscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(RelativeSizeSpan(0.72f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                else -> {
                    out.setSpan(SuperscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(RelativeSizeSpan(0.72f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            pos = closeIdx + MARKS[hitMark].second.length
        }
        return out
    }
}

/**
 * Shared chapter index view for 03 课堂 (`ArchiveOutline.academy`) and 04 指南 (`ArchiveOutline.guide`).
 * Mirrors iOS `FilmArchiveView.outlineIndexView` / `outlineChapterCard`.
 * Note: `OutlineItem.action` and `route` are preserved in data but intentionally hidden and NOT searched.
 */
object ArchiveOutlineIndex {
    class State {
        var query: String = ""
        val openKeys = linkedSetOf<String>()
        var allOpen: Boolean = false
    }

    fun filter(stages: List<OutlineStage>, query: String): List<OutlineStage> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return stages
        return stages.mapNotNull { s ->
            val matched = s.items.filter { it ->
                val sb = StringBuilder()
                sb.append(s.title).append(' ').append(it.idx).append(' ').append(it.title)
                for (p in it.points) sb.append(' ').append(p.key).append(' ').append(p.text)
                for (sub in it.subItems) {
                    sb.append(' ').append(sub.idx).append(' ').append(sub.title)
                    for (p in sub.points) sb.append(' ').append(p.key).append(' ').append(p.text)
                    for (g in sub.groups) {
                        sb.append(' ').append(g.title)
                        for (p in g.points) sb.append(' ').append(p.key).append(' ').append(p.text)
                    }
                }
                sb.toString().lowercase().contains(q)
            }
            if (matched.isEmpty()) null else OutlineStage(s.num, s.title, s.note, matched)
        }
    }

    fun build(
        context: Context,
        stages: List<OutlineStage>,
        tabKey: String,
        state: State,
        animateEntrance: Boolean,
    ): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).roundToInt()
        fun dp(v: Int) = (v * d).roundToInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), 0, dp(18), 0)
        }

        val itemCount = stages.sumOf { it.items.size }
        val cardsHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // Top search bar + expand/collapse all button
        val clearBtn = TextView(context).apply {
            text = "✕"; textSize = 12f; gravity = Gravity.CENTER
            setTextColor(ArchiveTheme.BG_OBSIDIAN)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ArchiveTheme.INK_FAINT) }
            visibility = if (state.query.isNotBlank()) View.VISIBLE else View.GONE
        }
        val searchInput = EditText(context).apply {
            setText(state.query)
            hint = "搜索关键词…"
            setHintTextColor(ArchiveTheme.INK_FAINT)
            setTextColor(ArchiveTheme.INK_IVORY)
            textSize = 14f
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(0, 0, 0, 0)
        }
        val toggleAllBtn = TextView(context).apply {
            text = if (state.allOpen) "全部折叠" else "全部展开"
            textSize = 12.5f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(ArchiveTheme.INK_MUTED)
            setPadding(dp(14), 0, dp(14), 0)
            background = GradientDrawable().apply { setColor(0x0fffffff); cornerRadius = 999f * d }
            isClickable = true; Style.pressable(this)
        }

        fun rebuildCards(animate: Boolean) {
            cardsHost.removeAllViews()
            val shown = filter(stages, state.query)
            val searching = state.query.trim().isNotEmpty()
            clearBtn.visibility = if (searching) View.VISIBLE else View.GONE

            if (shown.isEmpty()) {
                cardsHost.addView(TextView(context).apply {
                    text = "没有找到匹配的内容"
                    textSize = 14f; gravity = Gravity.CENTER
                    setTextColor(ArchiveTheme.INK_FAINT)
                    setPadding(0, dp(48), 0, dp(48))
                }, LinearLayout.LayoutParams(-1, -2))
                return
            }

            val stagger = mutableListOf<View>()
            for ((idx, stage) in shown.withIndex()) {
                val card = buildChapterCard(context, stage, tabKey, state, forceOpen = searching)
                cardsHost.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                    if (idx > 0) topMargin = dp(10)
                })
                stagger += card
            }
            if (animate) ArchiveGlass.staggerIn(stagger)
        }

        clearBtn.setOnClickListener {
            Haptics.tick(it)
            searchInput.setText("")
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val next = s?.toString().orEmpty()
                if (state.query != next) {
                    state.query = next
                    rebuildCards(animate = false)
                }
            }
        })
        toggleAllBtn.setOnClickListener {
            Haptics.tick(it)
            state.allOpen = !state.allOpen
            state.openKeys.clear()
            if (state.allOpen) {
                for (s in stages) state.openKeys.add("$tabKey|${s.num}")
            }
            toggleAllBtn.text = if (state.allOpen) "全部折叠" else "全部展开"
            rebuildCards(animate = false)
        }

        val searchPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), 0, dp(11), 0)
            background = GradientDrawable().apply { setColor(0x0fffffff); cornerRadius = 999f * d }
            addView(TextView(context).apply {
                text = "⌕"; textSize = 16f; setTextColor(ArchiveTheme.INK_FAINT)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(7) })
            addView(searchInput, LinearLayout.LayoutParams(0, -1, 1f))
            addView(clearBtn, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(6) })
        }

        root.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(searchPill, LinearLayout.LayoutParams(0, dp(40), 1f))
            addView(toggleAllBtn, LinearLayout.LayoutParams(-2, dp(40)).apply { marginStart = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        root.addView(TextView(context).apply {
            text = "${stages.size}章 ${itemCount}节"
            textSize = 11.5f; typeface = Typeface.MONOSPACE; setTextColor(ArchiveTheme.INK_FAINT)
            setPadding(dp(4), 0, 0, 0)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        root.addView(cardsHost, LinearLayout.LayoutParams(-1, -2))
        rebuildCards(animate = animateEntrance)
        return root
    }

    private fun buildChapterCard(
        context: Context,
        stage: OutlineStage,
        tabKey: String,
        state: State,
        forceOpen: Boolean,
    ): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).roundToInt()
        fun dp(v: Int) = (v * d).roundToInt()

        val key = "$tabKey|${stage.num}"
        var isOpen = forceOpen || key in state.openKeys

        val cardBg = GradientDrawable().apply { cornerRadius = 20f * d }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            clipToOutline = true
        }

        val numBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        val numTv = TextView(context).apply {
            text = stage.num; textSize = 13f; gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            background = numBg
        }
        val chevTv = TextView(context).apply {
            text = "⌄"; textSize = 15f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(6))
        }

        stage.note?.let { note ->
            val noteRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(18), 0, dp(18), dp(10))
                addView(View(context).apply {
                    background = GradientDrawable().apply {
                        setColor(ArchiveTheme.withAlpha(ArchiveTheme.AMBER_GOLD, 0.7f))
                        cornerRadius = 99f * d
                    }
                }, LinearLayout.LayoutParams(dp(2), -1).apply { marginEnd = dp(10) })
                addView(TextView(context).apply {
                    text = note; textSize = 13f; setTextColor(ArchiveTheme.INK_MUTED)
                    setLineSpacing(5f * d, 1.02f)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            body.addView(noteRow, LinearLayout.LayoutParams(-1, -2))
        }

        for ((i, item) in stage.items.withIndex()) {
            // Hairline divider above each section row (indented 62dp on left, 16dp on right)
            body.addView(View(context).apply { setBackgroundColor(ArchiveTheme.HAIRLINE) },
                LinearLayout.LayoutParams(-1, dp(0.8f).coerceAtLeast(1)).apply {
                    marginStart = dp(62); marginEnd = dp(16)
                })
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                isClickable = true
                Style.pressable(this)
                addView(TextView(context).apply {
                    text = item.idx; textSize = 12.5f; typeface = Typeface.MONOSPACE
                    setTextColor(ArchiveTheme.INK_FAINT)
                }, LinearLayout.LayoutParams(dp(34), -2).apply { marginEnd = dp(12) })
                addView(TextView(context).apply {
                    text = item.title; textSize = 15f; setTextColor(ArchiveTheme.INK_IVORY)
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
                addView(TextView(context).apply {
                    text = "›"; textSize = 16f; setTextColor(ArchiveTheme.INK_FAINT)
                })
                setOnClickListener {
                    Haptics.tick(this)
                    ArchiveOutlineReaderSheet.show(context, stage, i)
                }
            }
            body.addView(row, LinearLayout.LayoutParams(-1, -2))
        }

        fun paintHeader(open: Boolean) {
            cardBg.setColor(if (open) ArchiveTheme.SURFACE_HI else ArchiveTheme.SURFACE)
            cardBg.setStroke(
                dp(1),
                if (open) ArchiveTheme.withAlpha(ArchiveTheme.AMBER_GOLD, 0.22f) else ArchiveTheme.HAIRLINE,
            )
            numBg.setColor(if (open) ArchiveTheme.AMBER_GOLD else ArchiveTheme.withAlpha(ArchiveTheme.AMBER_GOLD, 0.12f))
            numTv.setTextColor(if (open) ArchiveTheme.BG_OBSIDIAN else ArchiveTheme.AMBER_GOLD)
            chevTv.setTextColor(if (open) ArchiveTheme.AMBER_GOLD else ArchiveTheme.INK_FAINT)
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            addView(numTv, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(14) })
            addView(TextView(context).apply {
                text = stage.title; textSize = 17f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(ArchiveTheme.INK_IVORY)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            addView(TextView(context).apply {
                text = "${stage.items.size} 项"; textSize = 12f; setTextColor(ArchiveTheme.INK_FAINT)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
            addView(chevTv, LinearLayout.LayoutParams(dp(18), dp(18)))
            setOnClickListener {
                Haptics.tick(this)
                if (key in state.openKeys) state.openKeys.remove(key) else state.openKeys.add(key)
                isOpen = forceOpen || key in state.openKeys
                paintHeader(isOpen)
                ArchiveGlass.toggleAccordion(body, chevTv, isOpen, animate = true)
            }
        }

        card.addView(header)
        card.addView(body)
        paintHeader(isOpen)
        ArchiveGlass.toggleAccordion(body, chevTv, isOpen, animate = false)
        return card
    }
}

/**
 * Full-screen bottom-sheet reader for 03 课堂 / 04 指南 sections, mirroring iOS `PAOutlineReaderSheet`:
 *   - Top drag handle, chapter number + title, circular close button
 *   - Segmented chapter progress bar (active segment expands, tappable to jump)
 *   - Smooth horizontal swipe between sections of the chapter with light haptic tick
 *   - Sub-item jump chips when a section has multiple sub-items
 *   - Structured points + red-tinted `warn` cards + inline markup (`em-big` / `sub` / `sup`)
 *   - Footer「下一节」card when not on the last section
 */
object ArchiveOutlineReaderSheet {
    private const val BG = 0xff0c0b0a.toInt()
    private const val INK = 0xfff4efe6.toInt()
    private const val BODY_INK = 0xbdf4efe6.toInt()
    private const val FAINT = 0xff6e675e.toInt()
    private const val AMBER = 0xffe6a82e.toInt()
    private const val WARN_RED = 0xfff87171.toInt()

    fun show(context: Context, stage: OutlineStage, startIndex: Int) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).roundToInt()
        fun dp(v: Int) = (v * d).roundToInt()

        val dm = context.resources.displayMetrics
        val sheetW = dm.widthPixels
        val sheetH = (dm.heightPixels * 0.92f).roundToInt()
        val count = stage.items.size
        var currentPage = startIndex.coerceIn(0, (count - 1).coerceAtLeast(0))
        lateinit var dialog: Dialog

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(BG)
                cornerRadii = floatArrayOf(28f * d, 28f * d, 28f * d, 28f * d, 0f, 0f, 0f, 0f)
                setStroke(dp(0.8f), 0x1affffff)
            }
        }

        // Top drag indicator
        root.addView(View(context).apply {
            background = GradientDrawable().apply { setColor(0x38ffffff); cornerRadius = 99f * d }
        }, LinearLayout.LayoutParams(dp(36), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(10)
        })

        // Header: chapter num + title + close button
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(14), dp(22), dp(8))
        }
        header.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = stage.num; textSize = 12f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(AMBER)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
            addView(TextView(context).apply {
                text = stage.title; textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(ArchiveTheme.withAlpha(INK, 0.80f))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(FrameLayout(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x14ffffff) }
                addView(ImageView(context).apply {
                    setImageDrawable(Icon(Icon.Kind.CROSS, ArchiveTheme.withAlpha(INK, 0.75f), 2f))
                }, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
                isClickable = true; Style.pressable(this)
                setOnClickListener { Haptics.tick(this); dialog.dismiss() }
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
        })

        // Segmented chapter progress bar
        val segViews = mutableListOf<View>()
        val segBgs = mutableListOf<GradientDrawable>()
        lateinit var goToPage: (Int, Boolean) -> Unit

        if (count > 1) {
            val segRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (i in 0 until count) {
                val bg = GradientDrawable().apply { cornerRadius = 99f * d }
                val seg = View(context).apply {
                    background = bg
                    isClickable = true
                    setOnClickListener {
                        Haptics.tick(this)
                        goToPage(i, true)
                    }
                }
                segViews += seg
                segBgs += bg
                segRow.addView(seg, LinearLayout.LayoutParams(dp(26), dp(3)).apply {
                    if (i > 0) marginStart = dp(4)
                })
            }
            header.addView(segRow, LinearLayout.LayoutParams(-1, dp(12)).apply { topMargin = dp(10) })
        }
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        fun paintSegments(active: Int) {
            for (i in segViews.indices) {
                val isCur = i == active
                segBgs[i].setColor(when {
                    isCur -> AMBER
                    i < active -> ArchiveTheme.withAlpha(AMBER, 0.35f)
                    else -> 0x1fffffff
                })
                val lp = segViews[i].layoutParams as LinearLayout.LayoutParams
                if (isCur) {
                    lp.width = 0; lp.weight = 1f
                } else {
                    lp.width = dp(26).coerceAtMost(((sheetW - dp(80)) / (count + 1)).coerceAtLeast(dp(10)))
                    lp.weight = 0f
                }
                segViews[i].layoutParams = lp
            }
        }

        // Horizontal swipe pager across chapter sections
        val pagesRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var pager: HorizontalScrollView? = null

        goToPage = { idx, smooth ->
            val target = idx.coerceIn(0, (count - 1).coerceAtLeast(0))
            val changed = target != currentPage
            currentPage = target
            paintSegments(target)
            if (changed) pager?.let { Haptics.tick(it) }
            val tx = target * sheetW
            if (smooth) pager?.smoothScrollTo(tx, 0) else pager?.scrollTo(tx, 0)
        }

        for ((index, item) in stage.items.withIndex()) {
            val pageView = buildArticlePage(context, stage, item, index) { nextIdx ->
                goToPage(nextIdx, true)
            }
            pagesRow.addView(pageView, LinearLayout.LayoutParams(sheetW, -1))
        }

        pager = object : HorizontalScrollView(context) {
            private var startX = 0f
            private var startY = 0f
            private var draggingH = false
            private var vt: VelocityTracker? = null

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = ev.x; startY = ev.y; draggingH = false
                        super.onInterceptTouchEvent(ev)
                        return false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = abs(ev.x - startX)
                        val dy = abs(ev.y - startY)
                        if (dx > touchSlop && dx > dy * 1.25f) {
                            draggingH = true
                            return true
                        }
                        return false
                    }
                }
                return super.onInterceptTouchEvent(ev)
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                if (vt == null) vt = VelocityTracker.obtain()
                vt?.addMovement(ev)
                when (ev.actionMasked) {
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        vt?.computeCurrentVelocity(1000)
                        val vx = vt?.xVelocity ?: 0f
                        vt?.recycle(); vt = null
                        val dx = ev.x - startX
                        val target = when {
                            vx < -480f || dx < -sheetW * 0.22f -> currentPage + 1
                            vx > 480f || dx > sheetW * 0.22f -> currentPage - 1
                            else -> ((scrollX + sheetW * 0.5f) / sheetW).toInt()
                        }
                        post { goToPage(target, true) }
                        return true
                    }
                }
                return super.onTouchEvent(ev)
            }
        }.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(pagesRow, ViewGroup.LayoutParams(-2, -1))
        }

        root.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))
        paintSegments(currentPage)
        pager.post { pager.scrollTo(currentPage * sheetW, 0) }

        dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, sheetH)
                setGravity(Gravity.BOTTOM)
                setDimAmount(0.55f)
            }
        }
        root.translationY = sheetH * 0.14f
        root.alpha = 0f
        dialog.show()
        root.animate().translationY(0f).alpha(1f).setDuration(260L)
            .setInterpolator(DecelerateInterpolator(2.2f)).start()
    }

    private fun buildArticlePage(
        context: Context,
        stage: OutlineStage,
        item: OutlineItem,
        index: Int,
        onNext: (Int) -> Unit,
    ): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).roundToInt()
        fun dp(v: Int) = (v * d).roundToInt()

        lateinit var scroll: ScrollView
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(18), dp(24), dp(56))
        }

        // Section idx + 26sp bold title
        col.addView(TextView(context).apply {
            text = item.idx; textSize = 13f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(AMBER)
        })
        col.addView(TextView(context).apply {
            text = item.title; textSize = 26f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(INK)
            setLineSpacing(3f * d, 1.04f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // Sub-item jump chips when multiple subItems exist
        val subTargets = mutableMapOf<String, View>()
        if (item.subItems.size > 1) {
            val chipRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(24), 0, dp(24), 0)
            }
            for ((i, sub) in item.subItems.withIndex()) {
                chipRow.addView(TextView(context).apply {
                    text = sub.title; textSize = 12.5f; gravity = Gravity.CENTER
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(ArchiveTheme.withAlpha(INK, 0.78f))
                    setPadding(dp(12), 0, dp(12), 0)
                    background = GradientDrawable().apply { setColor(0x12ffffff); cornerRadius = 999f * d }
                    isClickable = true; Style.pressable(this)
                    setOnClickListener {
                        Haptics.tick(this)
                        subTargets[sub.idx]?.let { target ->
                            scroll.smoothScrollTo(0, (target.top - dp(12)).coerceAtLeast(0))
                        }
                    }
                }, LinearLayout.LayoutParams(-2, dp(30)).apply { if (i > 0) marginStart = dp(8) })
            }
            col.addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(chipRow)
            }, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(16); marginStart = -dp(24); marginEnd = -dp(24)
            })
        }

        // Top-level points
        if (item.points.isNotEmpty()) {
            col.addView(buildPointsColumn(context, item.points), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(22)
            })
        }

        // Sub-items & groups
        for (sub in item.subItems) {
            val subBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(30), 0, 0)
            }
            subTargets[sub.idx] = subBox

            subBox.addView(View(context).apply { setBackgroundColor(0x14ffffff) },
                LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(22) })

            subBox.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
                addView(TextView(context).apply {
                    text = sub.idx; textSize = 12f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    setTextColor(AMBER)
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
                addView(TextView(context).apply {
                    text = sub.title; textSize = 19f
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setTextColor(INK)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            })

            if (sub.points.isNotEmpty()) {
                subBox.addView(buildPointsColumn(context, sub.points), LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(18)
                })
            }

            for (g in sub.groups) {
                subBox.addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(View(context).apply {
                        background = GradientDrawable().apply { setColor(AMBER); cornerRadius = 99f * d }
                    }, LinearLayout.LayoutParams(dp(3), dp(15)).apply { marginEnd = dp(9) })
                    addView(TextView(context).apply {
                        text = g.title; textSize = 16f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(INK)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(26) })
                subBox.addView(buildPointsColumn(context, g.points), LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(14)
                })
            }
            col.addView(subBox, LinearLayout.LayoutParams(-1, -2))
        }

        // Footer「下一节」card when another section follows in this chapter
        if (index + 1 < stage.items.size) {
            val next = stage.items[index + 1]
            val nextCard = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(15), dp(16), dp(15))
                background = GradientDrawable().apply { setColor(0x0dffffff); cornerRadius = 16f * d }
                isClickable = true; Style.pressable(this)
                addView(TextView(context).apply {
                    text = next.idx; textSize = 12.5f; typeface = Typeface.MONOSPACE
                    setTextColor(FAINT)
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })
                addView(TextView(context).apply {
                    text = next.title; textSize = 15f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(ArchiveTheme.withAlpha(INK, 0.85f))
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
                addView(TextView(context).apply {
                    text = "→"; textSize = 15f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setTextColor(AMBER)
                })
                setOnClickListener { Haptics.tick(this); onNext(index + 1) }
            }
            col.addView(nextCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(36) })
        }

        scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(col, FrameLayout.LayoutParams(-1, -2))
        }
        return scroll
    }

    private fun buildPointsColumn(context: Context, pts: List<OutlinePoint>): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).roundToInt()
        fun dp(v: Int) = (v * d).roundToInt()

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            for ((i, p) in pts.withIndex()) {
                val block = if (p.warn) {
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(16), dp(16), dp(16), dp(16))
                        background = GradientDrawable().apply {
                            setColor(ArchiveTheme.withAlpha(WARN_RED, 0.11f))
                            cornerRadius = 14f * d
                        }
                        addView(TextView(context).apply {
                            text = p.key; textSize = 14f
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                            setTextColor(WARN_RED)
                        })
                        addView(TextView(context).apply {
                            text = OutlineRichText.format(p.text, 16.5f)
                            textSize = 16.5f
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            setTextColor(0xfffca5a5.toInt())
                            setLineSpacing(6f * d, 1.04f)
                        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                    }
                } else {
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(TextView(context).apply {
                            text = p.key; textSize = 15.5f
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            setTextColor(INK)
                        })
                        addView(TextView(context).apply {
                            text = OutlineRichText.format(p.text, 16f)
                            textSize = 16f
                            setTextColor(BODY_INK)
                            setLineSpacing(7f * d, 1.05f)
                        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
                    }
                }
                addView(block, LinearLayout.LayoutParams(-1, -2).apply {
                    if (i > 0) topMargin = dp(22)
                })
            }
        }
    }
}
