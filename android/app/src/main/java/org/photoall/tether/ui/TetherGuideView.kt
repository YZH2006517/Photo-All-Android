package org.photoall.tether.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.photoall.tether.camera.CameraHub
import org.photoall.tether.camera.Vendors

/**
 * Minimal pre-connection Tether landing view:
 * - Clean centered connection card (icon, title, concise status, Connect + Local RAW)
 * - Compact error banner only when connection fails
 * - Optional per-brand USB guide opened on demand in a modal sheet (keeps home uncluttered)
 */
@SuppressLint("ViewConstructor")
class TetherGuideView(
    private val activity: AdaptiveActivity,
    private val onConnect: () -> Unit,
    private val onPickLocal: () -> Unit,
) : FrameLayout(activity) {

    private val errorCard: LinearLayout
    private val errorText: TextView
    private val statusLabel: TextView
    private val heroCard: LinearLayout

    init {
        setBackgroundColor(Color.TRANSPARENT)
        val dp = { v: Int -> activity.dp(v) }

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(12), dp(20), dp(24))
        }

        // Compact error card (shown only on CameraHub.State.ERROR)
        errorText = activity.label("", Ui.FOOTNOTE, Ui.RED).apply { setLineSpacing(0f, 1.3f) }
        errorCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Ui.RED_SOFT, dp(18).toFloat(), 1, 0x33D93829)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            visibility = View.GONE
            addView(activity.label("连接失败", Ui.SUBHEAD, Ui.RED, bold = true))
            addView(errorText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                addView(activity.button("重试", primary = true, glyph = Glyph.REFRESH) { onConnect() })
            }
            addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        container.addView(errorCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        statusLabel = activity.label("USB-C 直连相机", Ui.FOOTNOTE, Ui.SUB).apply {
            gravity = Gravity.CENTER
        }

        heroCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = activity.surfaceCard(24f)
            setPadding(dp(24), dp(28), dp(24), dp(22))

            val badge = FrameLayout(activity).apply {
                background = oval(Ui.ACCENT_DEEP)
                addView(IconView(activity, Glyph.CAMERA, Ui.ACCENT, 30), LayoutParams(dp(30), dp(30), Gravity.CENTER))
            }
            addView(badge, LinearLayout.LayoutParams(dp(64), dp(64)))
            addView(activity.label("连接相机", Ui.TITLE2, Ui.TEXT, bold = true).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            addView(statusLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

            val ctaRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(activity.button("连接相机", primary = true, glyph = Glyph.CABLE) { onConnect() },
                    LinearLayout.LayoutParams(0, -2, 1f))
                addView(activity.button("导入 RAW", primary = false, glyph = Glyph.FOLDER_PLUS) { onPickLocal() },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            }
            addView(ctaRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })

            val usbHelp = activity.label("相机 USB 设置 ›", Ui.CAPTION, Ui.SUB, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), dp(12), dp(2))
                setOnClickListener {
                    Haptic.tick(this)
                    showBrandGuideSheet()
                }
            }
            addView(usbHelp, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        }
        container.addView(heroCard, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            addView(container, LayoutParams(-1, -2))
        }
        addView(scroll, LayoutParams(-1, -1))
        arrange(activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        syncState()
    }

    fun arrange(wide: Boolean) {
        val dp = { v: Int -> activity.dp(v) }
        val maxW = if (wide) dp(420) else LinearLayout.LayoutParams.MATCH_PARENT
        heroCard.layoutParams = LinearLayout.LayoutParams(maxW, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        errorCard.layoutParams = LinearLayout.LayoutParams(maxW, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(14)
        }
    }

    fun syncState() {
        val err = CameraHub.state == CameraHub.State.ERROR
        errorCard.visibility = if (err) View.VISIBLE else View.GONE
        if (err) errorText.text = CameraHub.message
        statusLabel.text = when (CameraHub.state) {
            CameraHub.State.WAITING_PERMISSION -> "请允许系统 USB 权限"
            CameraHub.State.CONNECTING -> CameraHub.message.ifEmpty { "正在连接…" }
            else -> "USB-C 直连相机"
        }
    }

    private fun showBrandGuideSheet() {
        val dp = { v: Int -> activity.dp(v) }
        var selected = 0
        val chips = mutableListOf<TextView>()
        val badge = activity.label("", Ui.CAPTION, Ui.ACCENT, bold = true).apply {
            background = rounded(Ui.ACCENT_DEEP, dp(999).toFloat())
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        val menu = activity.label("", Ui.SUBHEAD, Ui.TEXT, bold = true).apply { setLineSpacing(0f, 1.3f) }
        val tip = activity.label("", Ui.FOOTNOTE, Ui.SUB).apply { setLineSpacing(0f, 1.35f) }

        fun select(i: Int) {
            selected = i.coerceIn(0, Vendors.brandGuides.lastIndex)
            chips.forEachIndexed { idx, tv ->
                val on = idx == selected
                tv.setTextColor(if (on) Ui.ON_CTA else Ui.SUB)
                tv.background = rounded(if (on) Ui.CTA else Ui.FILL, dp(999).toFloat())
            }
            val g = Vendors.brandGuides[selected]
            badge.text = g.modeBadge
            menu.text = g.menuPath
            tip.text = g.tip
        }

        lateinit var scrim: FrameLayout
        fun dismiss() {
            scrim.animate().alpha(0f).setDuration(160).withEndAction { activity.removeOverlay(scrim) }.start()
        }

        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Ui.SURFACE_SOLID, dp(22).toFloat(), 1, Ui.GLASS_RIM)
            setPadding(dp(18), dp(16), dp(18), dp(18))
            isClickable = true

            val head = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(activity.label("相机 USB 设置", Ui.TITLE3, Ui.TEXT, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
                addView(activity.iconButton(Glyph.CLOSE, Ui.SUB, 32, description = "关闭") { dismiss() })
            }
            addView(head)

            val chipRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            Vendors.brandGuides.forEachIndexed { idx, g ->
                val chip = activity.label(g.brand.label.substringBefore(" /"), Ui.FOOTNOTE, Ui.SUB, bold = true).apply {
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    setOnClickListener { Haptic.tick(this); select(idx) }
                }
                chips += chip
                chipRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { if (idx > 0) marginStart = dp(6) })
            }
            addView(HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(chipRow)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

            val detail = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(Ui.FILL, dp(14).toFloat())
                setPadding(dp(14), dp(12), dp(14), dp(12))
                addView(badge, LinearLayout.LayoutParams(-2, -2))
                addView(menu, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                addView(tip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            }
            addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }

        select(0)
        scrim = FrameLayout(activity).apply {
            setBackgroundColor(0x550B0B0C)
            alpha = 0f
            isClickable = true
            setOnClickListener { dismiss() }
            addView(sheet, LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                setMargins(dp(12), dp(12), dp(12), dp(16))
            })
        }
        activity.pushOverlay(scrim) { dismiss(); true }
        scrim.animate().alpha(1f).setDuration(180).start()
    }
}
