package org.photoall.tether.ui

import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.photoall.film.ui.OneMoreGlass
import org.photoall.tether.develop.Preview
import org.photoall.tether.engine.Recipe
import kotlin.math.roundToInt

/**
 * Full-height Photo All Liquid Glass tuning desk overlay hosting [TuneBench] inside [MainActivity]
 * (replaces the standalone Tether TuneActivity).
 */
object TuneDeskSheet {
    private val ease = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    fun show(activity: AdaptiveActivity, onClosed: () -> Unit = {}) {
        val d = activity.resources.displayMetrics.density
        var aliveFlag = true
        lateinit var bench: TuneBench

        val scrim = FrameLayout(activity).apply {
            setBackgroundColor(0x520B0B0C)
            alpha = 0f
            isClickable = true
        }
        val surfaceBg = GradientDrawable().apply {
            setColor(Ui.BG)
            val r = 24f * d
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        val sheet = FrameLayout(activity).apply {
            background = surfaceBg
            elevation = 16f * d
            isClickable = true
            translationY = activity.resources.displayMetrics.heightPixels.toFloat()
        }

        fun displayName(uri: Uri): String? = runCatching {
            activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()

        fun pickFile() {
            activity.pickDocuments(multiple = false) { uris ->
                val uri = uris.firstOrNull() ?: return@pickDocuments
                if (aliveFlag) bench.loadUri(uri, displayName(uri) ?: "picked")
            }
        }

        fun chooseSource() {
            val latest = Preview.source(activity)
            if (latest == null) { pickFile(); return }
            OneMoreGlass.showAlertDialog(
                activity,
                title = "更换调参素材",
                message = "使用相机最近一张 RAW，或从手机相册/文件选取？",
                confirmLabel = "从手机选取",
                cancelLabel = "相机最近一张",
                onConfirm = { pickFile() },
                onCancel = { if (aliveFlag) bench.load(latest, latest.name) },
            )
        }

        fun closeNow() {
            if (!aliveFlag) return
            aliveFlag = false
            bench.destroy()
            scrim.animate().alpha(0f).setDuration(190).start()
            sheet.animate().translationY(sheet.height.coerceAtLeast(activity.resources.displayMetrics.heightPixels).toFloat())
                .setDuration(220).setInterpolator(ease)
                .withEndAction {
                    activity.removeOverlay(scrim)
                    onClosed()
                }.start()
        }

        fun leave(): Boolean {
            if (!aliveFlag) return false
            if (!bench.dirty) { closeNow(); return true }
            OneMoreGlass.showAlertDialog(
                activity,
                title = "调整尚未应用到配方",
                message = "是否将当前参数应用到联机配方后再退出？",
                confirmLabel = "应用并退出",
                cancelLabel = "放弃修改",
                onConfirm = { bench.apply(); closeNow() },
                onCancel = { closeNow() },
            )
            return true
        }

        bench = TuneBench(activity, Recipe.load(activity), object : TuneBench.Host {
            override val pickSource: (() -> Unit) = { pickFile() }
            override val alive: Boolean get() = aliveFlag && !activity.isFinishing && !activity.isDestroyed
        })

        val wide = activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(activity.iconButton(Glyph.CHEVRON_LEFT, Ui.TEXT, 38, filled = true, description = "返回") { leave() })
            addView(activity.label("调参台", Ui.TITLE, Ui.TEXT, bold = true).single(),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = activity.dp(10) })
            addView(activity.button("换素材", glyph = Glyph.PHOTO) { chooseSource() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        if (!wide) {
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(activity.dp(14), activity.dp(8), activity.dp(14), activity.dp(12))
                addView(bar, matchWrap())
                addView(bench.frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    (activity.resources.displayMetrics.heightPixels * 0.36f).roundToInt()).apply { topMargin = activity.dp(8) })
                val modeRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(bench.recipeLine, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(bench.modes, LinearLayout.LayoutParams(activity.dp(170), activity.dp(36)).apply { marginStart = activity.dp(10) })
                }
                addView(modeRow, matchWrap().apply { topMargin = activity.dp(8); bottomMargin = activity.dp(4) })
                addView(bench.scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(bench.actions, matchWrap().apply { topMargin = activity.dp(8) })
            }
            sheet.addView(column, frameMatch())
        } else {
            val left = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(activity.dp(14), activity.dp(10), activity.dp(8), activity.dp(10))
                addView(bench.frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(bench.recipeLine, matchWrap().apply { topMargin = activity.dp(6) })
            }
            val wideBar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(activity.iconButton(Glyph.CHEVRON_LEFT, Ui.TEXT, 36, filled = true, description = "返回") { leave() })
                addView(bench.modes, LinearLayout.LayoutParams(0, activity.dp(34), 1f).apply { marginStart = activity.dp(8); marginEnd = activity.dp(8) })
                addView(activity.iconButton(Glyph.PHOTO, Ui.TEXT, 36, filled = true, description = "换素材") { chooseSource() })
            }
            val right = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(activity.dp(6), activity.dp(6), activity.dp(14), activity.dp(10))
                addView(wideBar, matchWrap().apply { bottomMargin = activity.dp(8) })
                addView(bench.scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(bench.actions, matchWrap().apply { topMargin = activity.dp(8) })
            }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.55f))
                addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
            sheet.addView(row, frameMatch())
        }

        activity.padForSystemBars(sheet)
        scrim.addView(sheet, frameMatch())
        activity.pushOverlay(scrim) { leave() }
        scrim.animate().alpha(1f).setDuration(200).start()
        sheet.animate().translationY(0f).setDuration(280).setInterpolator(ease).start()
        Preview.source(activity)?.let { bench.load(it, it.name) }
    }
}
