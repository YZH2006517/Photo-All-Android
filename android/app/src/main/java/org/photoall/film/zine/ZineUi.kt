package org.photoall.film.zine

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import org.photoall.film.collage.Glassy
import org.photoall.film.collage.Glassy.dp
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.OneMoreGlass
import org.photoall.film.ui.Space

internal fun Context.space(step: Int) = (step * resources.displayMetrics.density + 0.5f).toInt()

object ZineUi {
    const val TEXT = 0xff0b0b0c.toInt()
    const val TEXT_2 = 0xff5a5a62.toInt()
    const val TEXT_3 = 0xff8a8a92.toInt()
    const val ACCENT = 0xffc2780e.toInt()

    fun iconKey(c: Context, kind: Icon.Kind, label: String, tintAlpha: Float = 0.08f, onClick: () -> Unit): View =
        OneMoreGlass.clearPill(c, pill = true, tintAlpha = tintAlpha, pullable = true).apply {
            isClickable = true; contentDescription = label
            setOnClickListener { Haptics.tick(this); onClick() }
            addView(ImageView(c).apply { setImageDrawable(Icon(kind, TEXT, 1.9f)) },
                FrameLayout.LayoutParams(dp(c, 20f), dp(c, 20f), Gravity.CENTER))
        }

    fun glassPill(c: Context, s: String, tintAlpha: Float = 0.08f, onClick: () -> Unit): View =
        OneMoreGlass.clearPill(c, pill = true, tintAlpha = tintAlpha, pullable = true).apply {
            isClickable = true; contentDescription = s
            setOnClickListener { Haptics.tick(this); onClick() }
            addView(Glassy.text(c, s, 14.5f, TEXT, Glassy.semibold).apply {
                gravity = Gravity.CENTER
                setPadding(c.space(Space.L), 0, c.space(Space.L), 0)
            }, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        }
}
