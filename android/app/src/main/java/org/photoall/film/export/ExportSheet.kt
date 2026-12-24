package org.photoall.film.export

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.photoall.film.settings.SettingsSheets
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Segmented
import org.photoall.film.ui.Space
import org.photoall.film.ui.Style

/** 导出格式: the file's format, its colour space, and a TIFF's JPEG; each choice said in a line. */
object ExportSheet {
    /** [megapixels] of the picture shown, for how large the file comes out (0: not known). */
    fun show(context: Context, now: ExportSpec, megapixels: Float, onChange: (ExportSpec) -> Unit) {
        fun dp(v: Int) = Style.dp(context, v.toFloat())
        var spec = now
        SettingsSheets.showCustomSheet(context, "导出格式") { content, close ->
            fun caption(text: String) = TextView(context).apply {
                this.text = text; textSize = 13f; setTextColor(Style.TEXT_2); setPadding(dp(Space.XS), 0, 0, dp(Space.S))
            }
            fun about() = TextView(context).apply {
                textSize = 12.5f; setTextColor(Style.TEXT_2); setLineSpacing(0f, 1.25f)
                setPadding(dp(Space.XS), dp(Space.S), dp(Space.XS), 0)
                minLines = 2 // the sheet keeps its height as the words change
            }
            val formatAbout = about()
            val spaceAbout = about()
            // where the file goes; for a TIFF, whether a JPEG goes beside it
            val placeTitle = TextView(context).apply { textSize = 15f; setTextColor(Style.TEXT) }
            val placeAbout = TextView(context).apply { textSize = 12.5f; setTextColor(Style.TEXT_2) }
            val box = TextView(context).apply { textSize = 13f; gravity = Gravity.CENTER; typeface = Style.medium }
            val jpegRow = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(Space.TAP)
                setPadding(dp(Space.XS), 0, dp(Space.XS), 0)
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(placeTitle)
                    addView(placeAbout)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(box, LinearLayout.LayoutParams(dp(26), dp(26)))
                Style.pressable(this)
            }
            fun sync() {
                val size = if (megapixels > 0f && spec.format == ExportSpec.Format.TIFF) "，这张约 ${(megapixels * 6).toInt()} MB" else ""
                formatAbout.text = spec.format.about + size
                spaceAbout.text = spec.space.about
                val on = spec.withJpeg
                box.text = if (on) "✓" else ""
                box.setTextColor(Style.ON_ACCENT)
                box.background = GradientDrawable().apply {
                    cornerRadius = dp(13).toFloat()
                    if (on) setColor(Style.ACCENT) else setStroke(dp(1), Style.TEXT_3)
                }
                val tiff = spec.format == ExportSpec.Format.TIFF
                placeTitle.text = if (tiff) "同时存一份 JPEG" else "存进相册"
                placeAbout.text = if (tiff) "给手机相册看；TIFF 另存 TIFF 文件夹" else "Pictures/PhotoAll Film"
                box.visibility = if (tiff) View.VISIBLE else View.INVISIBLE
                jpegRow.isClickable = tiff
                jpegRow.contentDescription = if (tiff) "同时存一份 JPEG，" + (if (on) "已开" else "已关") else null
                if (spec != now) onChange(spec)
            }
            val formats = Segmented(context, ExportSpec.Format.entries.map { it.label })
            formats.select(spec.format.ordinal, animate = false)
            formats.onPick = { i ->
                if (i != spec.format.ordinal) { Haptics.tick(formats); spec = spec.copy(format = ExportSpec.Format.entries[i]); sync(); onChange(spec) }
            }
            val spaces = Segmented(context, ExportSpec.Space.entries.map { it.label })
            spaces.select(spec.space.ordinal, animate = false)
            spaces.onPick = { i ->
                if (i != spec.space.ordinal) { Haptics.tick(spaces); spec = spec.copy(space = ExportSpec.Space.entries[i]); sync(); onChange(spec) }
            }
            jpegRow.setOnClickListener { Haptics.tick(it); spec = spec.copy(withJpeg = !spec.withJpeg); sync(); onChange(spec) }
            content.addView(caption("文件格式"))
            content.addView(formats, LinearLayout.LayoutParams(-1, dp(Space.TAP)))
            content.addView(formatAbout, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(Space.L) })
            content.addView(caption("色彩空间"))
            content.addView(spaces, LinearLayout.LayoutParams(-1, dp(Space.TAP)))
            content.addView(spaceAbout, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(Space.S) })
            content.addView(jpegRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(Space.M) })
            content.addView(TextView(context).apply {
                text = "完成"; textSize = 15f; typeface = Style.medium; gravity = Gravity.CENTER
                setTextColor(Style.ON_ACCENT)
                background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Style.ACCENT) }
                Style.pressable(this)
                setOnClickListener { close() }
            }, LinearLayout.LayoutParams(-1, dp(Space.BUTTON)))
            sync()
        }
    }
}
