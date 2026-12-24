package org.photoall.film.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The tools page (opened from StudioEntry): 调参台 large on top, the other tools as tiles two
 * by two (each its icon, its name, a line of what it does), then the Photo All series and
 * who made it. 经典: every card is liquid glass (Style.Glass, put on the library's glass by
 * the sheet); the other themes their own cards. Colours from the theme in use.
 */
object StudioPanel {
    fun build(context: Context, version: String, onPresets: () -> Unit, onEngine: () -> Unit, onShutterSound: () -> Unit, onFocal: () -> Unit, onLightbox: () -> Unit, onShelf: () -> Unit, open: (String) -> Unit): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val bold = Typeface.create("sans-serif", Typeface.BOLD)
        fun text(s: String, size: Float, color: Int, face: Typeface? = null) = TextView(context).apply {
            text = s; textSize = size; setTextColor(color); face?.let { typeface = it }
        }
        // a card: liquid glass in 经典 (stronger for the one that leads), else the theme's own
        fun card(strong: Boolean, radiusDp: Float = 20f): Drawable =
            if (Style.glass) Style.Glass(d, if (strong) 0x2effffff else 0x17ffffff, radiusDp * d)
            else GradientDrawable().apply {
                setColor(if (strong) Style.SURFACE_2 else Style.SURFACE); cornerRadius = radiusDp * d; setStroke(dp(1f), Style.HAIRLINE)
            }
        // the tool's icon on a small round of the accent
        fun badge(kind: Icon.Kind, sizeDp: Float) = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor((Style.ACCENT and 0x00ffffff) or (if (Style.glass) 0x40000000 else 0x2e000000))
            }
            addView(ImageView(context).apply { setImageDrawable(Icon(kind, Style.ACCENT, 1.8f)) },
                FrameLayout.LayoutParams((sizeDp * 0.56f * d).toInt(), (sizeDp * 0.56f * d).toInt(), Gravity.CENTER))
        }
        fun section(title: String) = text(title, 13f, Style.TEXT_3, bold).apply {
            letterSpacing = 0.06f; setPadding(dp(4f), dp(22f), 0, dp(10f))
        }
        val gap = { LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) } }

        // 调参台: wide, first
        fun hero(kind: Icon.Kind, title: String, onClick: () -> Unit) = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(18f), dp(16f), dp(18f))
            background = card(true, 24f)
            Style.pressable(this)
            isClickable = true
            addView(badge(kind, 48f), LinearLayout.LayoutParams(dp(48f), dp(48f)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14f), 0, dp(8f), 0)
                addView(text(title, 18f, Style.TEXT, bold))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(text("›", 22f, Style.TEXT_3))
            setOnClickListener { onClick() }
        }
        // a tile: icon, name, one line
        fun tile(kind: Icon.Kind, title: String, onClick: () -> Unit) = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(12f), dp(14f))
            background = card(false)
            Style.pressable(this)
            isClickable = true
            addView(badge(kind, 38f), LinearLayout.LayoutParams(dp(38f), dp(38f)))
            addView(text(title, 16f, Style.TEXT, bold).apply { setPadding(0, dp(12f), 0, 0); maxLines = 1 })
            setOnClickListener { onClick() }
        }
        fun pair(a: View, b: View?) = LinearLayout(context).apply {
            addView(a, LinearLayout.LayoutParams(0, -1, 1f))
            if (b != null) addView(b, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8f) })
            else addView(View(context), LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8f) })
        }
        fun row(title: String, detail: String? = null, strong: Boolean = false, onClick: () -> Unit) = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = card(strong, 18f)
            Style.pressable(this)
            isClickable = true
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 16f, Style.TEXT, bold))
                detail?.let { addView(text(it, 13f, Style.TEXT_2).apply { setPadding(0, dp(3f), 0, 0) }) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(text("›", 20f, Style.TEXT_3))
            setOnClickListener { onClick() }
        }

        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18f), dp(2f), dp(18f), dp(22f)) }
        root.addView(LinearLayout(context).apply {
            gravity = Gravity.BOTTOM
            setPadding(dp(4f), 0, dp(4f), dp(12f))
            // the sheet says 工具 already: only which Photo All this is
            if (version.isNotEmpty()) addView(text("Photo All $version", 12f, Style.TEXT_3))
        })

        // names only: what each does shows the moment it opens
        root.addView(hero(Icon.Kind.TUNE, "调参台", onEngine), gap())
        root.addView(pair(tile(Icon.Kind.SHARE, "预设", onPresets), tile(Icon.Kind.LIGHTBOX, "观片台", onLightbox)), gap())
        root.addView(pair(tile(Icon.Kind.FRAME, "胶卷架", onShelf), tile(Icon.Kind.LOUPE, "焦段", onFocal)), gap())
        root.addView(pair(tile(Icon.Kind.PLAY, "快门声", onShutterSound), null), gap())

        root.addView(section("PHOTO ALL 系列"))
        for ((name, repo) in listOf("电脑版" to "Photo-All", "安卓版 · 当前" to "Photo-All-Android", "相机版" to "Photo-All-Tether")) {
            root.addView(row(name, strong = repo == "Photo-All-Android") { open("https://github.com/YZH2006517/$repo") }, gap())
        }

        root.addView(section("关于"))
        root.addView(row("YZH2006517") { open("https://github.com/YZH2006517") })
        return root
    }
}
