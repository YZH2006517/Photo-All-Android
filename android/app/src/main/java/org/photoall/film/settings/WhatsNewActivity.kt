package org.photoall.film.settings

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.photoall.film.ui.OneMoreGlass
import org.photoall.film.ui.Style

/**
 * 更新内容: what this version brought, as a unified Liquid Glass upgrade sheet.
 * Shown directly from Settings ("V0.5.1 更新内容") or when cold-starting straight into Camera.
 * Home cold-start presents the exact same [CHANGES] through [org.photoall.film.home.LaunchIntro].
 */
class WhatsNewActivity : Activity() {
    private fun dp(v: Int) = Style.dp(this, v.toFloat())

    class Change(
        val title: String,
        val text: String,
        val new: Boolean,
        val marks: List<String> = emptyList(),
        /** The author and the site under the words (the licence). */
        val link: Boolean = false,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        Style.apply(this)
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        markSeen(this)
        org.photoall.film.ui.Christmas.warm()

        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(16), dp(14), dp(16), dp(28))
        }
        list.addView(banner(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        for ((i, c) in CHANGES.withIndex()) {
            list.addView(card(i + 1, c), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        list.addView(TextView(this).apply {
            text = "完整功能说明见 暗房志 › 04 指南"
            textSize = 12f
            setTextColor(Style.TEXT_3)
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })

        val go = TextView(this).apply {
            text = "开始使用"
            textSize = 15.5f
            gravity = Gravity.CENTER
            typeface = Style.medium
            setTextColor(Style.ON_ACCENT)
            background = Style.surface(this@WhatsNewActivity, fill = Style.ACCENT, radiusDp = 24f)
            Style.pressable(this)
            setOnClickListener { leave(list, this) }
        }
        goButton = go
        setContentView(LinearLayout(this).apply {
            root = this
            orientation = LinearLayout.VERTICAL
            background = ground
            addView(LinearLayout(this@WhatsNewActivity).apply {
                header = this
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20), dp(10), dp(8), dp(6))
                addView(TextView(this@WhatsNewActivity).apply {
                    text = "更新内容"
                    textSize = 20f
                    typeface = Style.medium
                    setTextColor(Style.TEXT)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(this@WhatsNewActivity).apply {
                    text = "完成"
                    textSize = 15f
                    setTextColor(Style.ACCENT)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    Style.pressable(this)
                    setOnClickListener { leave(list, null) }
                })
            })
            addView(Style.hairline(this@WhatsNewActivity), LinearLayout.LayoutParams(-1, 1))
            addView(ScrollView(this@WhatsNewActivity).apply {
                isVerticalScrollBarEnabled = false
                addView(list)
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(FrameLayout(this@WhatsNewActivity).apply {
                setPadding(dp(16), dp(10), dp(16), dp(12))
                addView(go, FrameLayout.LayoutParams(-1, dp(48)))
            })
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        })
        if (savedInstanceState == null) arrive(list, go) else ground.alpha = 255
        if (org.photoall.film.ui.Christmas.plays) {
            tree = org.photoall.film.ui.Christmas.Tree(this) { close() }.apply { visibility = View.INVISIBLE }
            addContentView(tree, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private var root: View? = null
    private var header: View? = null
    private val ground = android.graphics.drawable.ColorDrawable(Style.BG).apply { alpha = 0 }
    private var goButton: View? = null
    private var leaving = false
    /** 圣诞: the film that follows the notes, waiting over them. */
    private var tree: org.photoall.film.ui.Christmas.Tree? = null

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (leaving) { tree?.leave(); return }
        val list = (root as? LinearLayout)?.let { r -> ((r.getChildAt(2) as? ScrollView)?.getChildAt(0)) as? LinearLayout }
        if (list != null) leave(list, null) else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private val calm = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private fun arrive(list: LinearLayout, go: View) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) { ground.alpha = 255; return }
        android.animation.ValueAnimator.ofInt(0, 255).apply {
            duration = 420
            interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener { ground.alpha = it.animatedValue as Int }
            start()
        }
        header?.let { h ->
            h.alpha = 0f; h.translationY = -dp(10).toFloat()
            h.animate().alpha(1f).translationY(0f).setStartDelay(120).setDuration(460).setInterpolator(calm).start()
        }
        for (i in 0 until list.childCount) {
            val v = list.getChildAt(i)
            v.alpha = 0f
            v.translationY = dp(if (i == 0) 44 else 32).toFloat()
            if (i == 0) { v.scaleX = 0.94f; v.scaleY = 0.94f }
            v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(if (i == 0) 140L else 240L + minOf(i - 1, 8) * 65L)
                .setDuration(if (i == 0) 640 else 560)
                .setInterpolator(calm).start()
        }
        go.alpha = 0f
        go.translationY = dp(28).toFloat()
        go.animate().alpha(1f).translationY(0f).setStartDelay(520).setDuration(520).setInterpolator(calm).start()
    }

    private fun leave(list: LinearLayout, button: View?) {
        if (leaving) return
        leaving = true
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) { close(); return }
        val away = android.view.animation.PathInterpolator(0.45f, 0f, 0.75f, 0.35f)
        if (button != null) {
            button.animate().scaleX(0.92f).scaleY(0.92f).setDuration(110)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).withEndAction {
                    button.animate().scaleX(1.04f).scaleY(1.04f).alpha(0f).translationY(-dp(8).toFloat())
                        .setDuration(300).setInterpolator(calm).start()
                }.start()
        } else goButton?.animate()?.alpha(0f)?.setDuration(260)?.start()
        val n = list.childCount
        for (i in 0 until n) {
            val v = list.getChildAt(i)
            v.animate().cancel()
            v.animate().alpha(0f).translationY(-dp(48).toFloat()).scaleX(if (i == 0) 0.97f else 1f).scaleY(if (i == 0) 0.97f else 1f)
                .setStartDelay(60L + minOf(n - 1 - i, 8) * 32L).setDuration(380)
                .setInterpolator(away).start()
        }
        tree?.let { film ->
            // the notes fly up and off, and the cartridge stands in the snow where they were
            header?.animate()?.alpha(0f)?.translationY(-dp(8).toFloat())?.setStartDelay(160)?.setDuration(300)?.start()
            film.visibility = View.VISIBLE
            film.enter(260, 560)
            film.postDelayed({ root?.visibility = View.GONE }, 900)
            return
        }
        header?.animate()?.alpha(0f)?.translationY(-dp(8).toFloat())?.setStartDelay(220)?.setDuration(300)?.start()
        android.animation.ValueAnimator.ofInt(ground.alpha, 0).apply {
            startDelay = 300
            duration = 360
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { ground.alpha = it.animatedValue as Int }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { close() }
            })
            start()
        }
    }

    private fun close() {
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    /** Hero version banner with Liquid Glass container and 3 headline highlight pills. */
    private fun banner(): View {
        val isLight = Style.palette.light
        val accent = Style.ACCENT
        val shell = if (isLight) {
            OneMoreGlass.card(this, radiusDp = 24f, tintAlpha = 0.84f, interactive = false, pullable = false)
        } else {
            OneMoreGlass.darkCard(this, radiusDp = 24f, tintAlpha = 0.54f, interactive = false)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            addView(LinearLayout(this@WhatsNewActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@WhatsNewActivity).apply {
                    text = "Photo All"
                    textSize = 26f
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    letterSpacing = -0.02f
                    setTextColor(Style.TEXT)
                })
                addView(TextView(this@WhatsNewActivity).apply {
                    text = "V $VERSION"
                    textSize = 11.5f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    letterSpacing = 0.10f
                    setTextColor(Style.ON_ACCENT)
                    setPadding(dp(10), dp(3), dp(10), dp(3))
                    background = GradientDrawable().apply { cornerRadius = dp(99).toFloat(); setColor(accent) }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
            })
        }
        shell.addView(content, FrameLayout.LayoutParams(-1, -2))
        return shell
    }

    private fun card(n: Int, c: Change): View {
        val isLight = Style.palette.light
        val shell = if (isLight) {
            OneMoreGlass.card(this, radiusDp = 18f, tintAlpha = 0.78f, interactive = false, pullable = false)
        } else {
            OneMoreGlass.darkCard(this, radiusDp = 18f, tintAlpha = 0.44f, interactive = false)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(TextView(this@WhatsNewActivity).apply {
                text = "%02d".format(n)
                textSize = 17f
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                setTextColor(Style.ACCENT)
                includeFontPadding = false
                gravity = Gravity.CENTER_HORIZONTAL
            }, LinearLayout.LayoutParams(dp(34), -2).apply { topMargin = dp(1) })
            addView(LinearLayout(this@WhatsNewActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(this@WhatsNewActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(this@WhatsNewActivity).apply {
                        text = c.title
                        textSize = 15.5f
                        typeface = Style.medium
                        setTextColor(Style.TEXT)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    if (c.new) addView(newTag(this@WhatsNewActivity), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
                })
                addView(TextView(this@WhatsNewActivity).apply {
                    text = marked(c.text, c.marks)
                    textSize = 13.2f
                    setTextColor(Style.TEXT_2)
                    setLineSpacing(0f, 1.38f)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
                if (c.link) {
                    addView(TextView(this@WhatsNewActivity).apply {
                        text = "作者  $AUTHOR"
                        textSize = 13f
                        typeface = Style.medium
                        setTextColor(Style.TEXT)
                    }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
                    addView(TextView(this@WhatsNewActivity).apply {
                        text = SITE
                        textSize = 13f
                        typeface = Style.medium
                        setTextColor(Style.ACCENT)
                        setPadding(0, dp(4), dp(12), dp(4))
                        Style.pressable(this)
                        setOnClickListener {
                            runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://$SITE"))) }
                        }
                    }, LinearLayout.LayoutParams(-2, -2))
                }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4) })
        }
        shell.addView(row, FrameLayout.LayoutParams(-1, -2))
        return shell
    }

    /** The key words in the primary ink, heavier. */
    private fun marked(s: String, marks: List<String>): CharSequence {
        val b = SpannableStringBuilder(s)
        for (m in marks) {
            val at = s.indexOf(m)
            if (at < 0) continue
            b.setSpan(ForegroundColorSpan(Style.TEXT), at, at + m.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            b.setSpan(StyleSpan(Typeface.BOLD), at, at + m.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return b
    }

    companion object {
        const val VERSION = "0.5.1"

        /** Opened with no window animation: the page makes its own entrance over the screen it opens on. */
        fun open(from: Activity) {
            from.startActivity(
                android.content.Intent(from, WhatsNewActivity::class.java),
                android.app.ActivityOptions.makeCustomAnimation(from, 0, 0).toBundle(),
            )
        }

        private const val PREFS = "whats_new"

        fun seen(context: Context) = context.getSharedPreferences(PREFS, MODE_PRIVATE).getString("seen", null) == VERSION
        /** To be shown at the start: a new version's, or 圣诞's in its week. */
        fun due(context: Context) = !seen(context) || org.photoall.film.ui.Christmas.due(context)
        fun markSeen(context: Context) {
            context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("seen", VERSION).apply()
            org.photoall.film.ui.Christmas.shown(context)
        }
        fun clearSeen(context: Context) = context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove("seen").apply()

        /** The small NEW tag, in the accent. */
        fun newTag(context: Context) = TextView(context).apply {
            text = "NEW"
            textSize = 9.5f
            maxLines = 1
            isSingleLine = true
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(Style.ON_ACCENT)
            val d = context.resources.displayMetrics.density
            setPadding((6 * d).toInt(), (1.5f * d).toInt(), (6 * d).toInt(), (1.5f * d).toInt())
            background = GradientDrawable().apply { cornerRadius = 8 * d; setColor(Style.ACCENT) }
        }

        private const val AUTHOR = "YZH2006517"
        private const val SITE = "github.com/YZH2006517"

        private val CHRISTMAS = Change(
            "圣诞限时主题",
            "首页、拍摄与观片台换上雪夜 · 12 月 31 日后自动换回经典",
            true,
            listOf("雪夜", "自动换回经典"),
        )

        val CHANGES get() = if (org.photoall.film.ui.Christmas.open) listOf(CHRISTMAS) + ALL else ALL

        private val ALL = listOf(
            Change(
                "0.5.1 边框、LUT 与导出",
                "主题边框与胶卷暗盒回归 · 修图预设可用 LUT · 16 位导出",
                true,
                listOf("主题边框", "修图 LUT", "16 位导出"),
            ),
            Change(
                "全新液态玻璃暗房主页",
                "Liquid Glass 视觉重构 · 自定义首页与暗房工作台",
                true,
                listOf("Liquid Glass", "暗房工作台"),
            ),
            Change(
                "修图 & LUT 编辑器",
                "16-bit 调色与实时线性蒙版 · 节点式 LUT 与示波器",
                true,
                listOf("16-bit", "节点式 LUT", "示波器"),
            ),
            Change(
                "3D 照片书 & 文字板块",
                "44 套模板与 3D 实体翻页 · 跨模块统一文字编辑器",
                true,
                listOf("3D 实体翻页", "统一文字编辑器"),
            ),
            Change(
                "相机联机模式",
                "USB-C 直连微单单反 · 即拍即冲与批量导出",
                true,
                listOf("USB-C 直连", "即拍即冲"),
            ),
            Change(
                "暗房志 & 双卷对比台",
                "11 卷传奇配方一键装卷 · 同屏对照胶卷与相纸",
                true,
                listOf("11 卷传奇配方", "同屏对照"),
            ),
            Change(
                "白位模式 & LUT 批量导入",
                "原始白位 / 完整扩展 · 多选 .cube 与 .zip 导入",
                true,
                listOf("原始白位 / 完整扩展", ".cube / .zip"),
            ),
            Change(
                "3D 预设二维码与扫码",
                "3D 立体扫码卡片 · 首页扫码一键套用",
                true,
                listOf("3D 立体扫码", "一键套用"),
            ),
            Change(
                "修复已知问题",
                "修复横竖屏方向、超大照片导出与交互流畅度",
                false,
                listOf("方向修复", "超大照片导出", "交互流畅度"),
            ),
        )
    }
}
