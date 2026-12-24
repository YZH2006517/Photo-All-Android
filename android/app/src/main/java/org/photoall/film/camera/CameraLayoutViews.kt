@file:OptIn(ExperimentalCamera2Interop::class)

package org.photoall.film.camera

import org.photoall.film.ui.Space
import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.view.OrientationEventListener
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.graphics.ImageFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionStrategy
import android.util.Size
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import org.photoall.film.MainActivity
import org.photoall.film.engine.DevelopOptions
import org.photoall.film.engine.Developed
import org.photoall.film.engine.FilmEngine
import org.photoall.film.engine.REFERENCE_EXPOSURE
import org.photoall.film.gallery.GalleryActivity
import org.photoall.film.gallery.Photos
import org.photoall.film.settings.LutLibrary
import org.photoall.film.settings.Setting
import org.photoall.film.gallery.Frames
import org.photoall.film.ui.CanisterView
import org.photoall.film.ui.LensWell
import org.photoall.film.ui.Roller
import org.photoall.film.ui.SlideSwitch
import org.photoall.film.ui.SoftKey
import org.photoall.film.ui.Toy
import org.photoall.film.ui.swapText
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.LensButton
import org.photoall.film.ui.LookPicker
import org.photoall.film.ui.Swatch
import org.photoall.film.ui.RulerDial
import org.photoall.film.ui.Segmented
import org.photoall.film.ui.Sheet
import org.photoall.film.ui.Style
import org.photoall.film.settings.Settings
import org.photoall.film.settings.SettingsStore
import org.photoall.film.settings.Presets
import java.io.File
import org.photoall.film.gallery.ShotInfo
import org.photoall.film.gallery.later
import org.photoall.film.gallery.ShotLog
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.random.Random

import org.photoall.film.camera.CameraActivity.Companion.BLACKOUT
import org.photoall.film.camera.CameraActivity.Companion.CURTAIN_SHUT
import org.photoall.film.camera.CameraActivity.Companion.EXTRA_BLIND_BOX_TITLE
import org.photoall.film.camera.CameraActivity.Companion.EXTRA_FROM_BLIND_BOX
import org.photoall.film.camera.CameraActivity.Companion.EXTRA_OPEN_PRESETS
import org.photoall.film.camera.CameraActivity.Companion.EXTRA_RAW_FOR
import org.photoall.film.camera.CameraActivity.Companion.FINDER_RAW_UNDER
import org.photoall.film.camera.CameraActivity.Companion.FORMAT_KEY
import org.photoall.film.camera.CameraActivity.Companion.LAB_KEY
import org.photoall.film.camera.CameraActivity.Companion.LANDSCAPE_RAIL_DP
import org.photoall.film.camera.CameraActivity.Companion.LUT_KEY
import org.photoall.film.camera.CameraActivity.Companion.LUT_STRENGTH_KEY
import org.photoall.film.camera.CameraActivity.Companion.MAX_STILL_PIXELS
import org.photoall.film.camera.CameraActivity.Companion.MIRROR_KEY
import org.photoall.film.camera.CameraActivity.Companion.RAW_FOR_TUNE
import org.photoall.film.camera.CameraActivity.Companion.ROLL_LENGTH
import org.photoall.film.camera.CameraActivity.Companion.STACK_FRAMES
import org.photoall.film.camera.CameraActivity.Companion.TAG
import org.photoall.film.camera.CameraActivity.Companion.TELE_FROM
import org.photoall.film.camera.CameraActivity.Companion.TURN_IN
import org.photoall.film.camera.CameraActivity.Companion.TURN_OUT

/** Custom viewfinder/grid layout containers (Cell, FinderColumn, FitColumn) and core view builders. */

internal fun CameraActivity.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

internal fun CameraActivity.label(size: Float) = TextView(this).apply {
    textSize = size
    setTextColor(Style.TEXT)
    gravity = Gravity.CENTER_VERTICAL
    Style.numeric(this)
}

/** A step arrow: a bare glyph, no fill. */
internal fun CameraActivity.arrow(text: String, onClick: () -> Unit) = button(text, onClick).apply {
    Style.textButton(this, 18f)
    setTextColor(Style.TEXT_2)
}

// Compact buttons: the platform default (48dp tall, 88dp wide) overflows the controls.
internal fun CameraActivity.button(text: String, onClick: () -> Unit) = Button(this).apply {
    this.text = text
    textSize = 13f
    isAllCaps = false
    isSingleLine = true // wide system fonts (Samsung) must not wrap "AF-C" into two lines
    minHeight = 0
    minimumHeight = 0
    minWidth = 0
    minimumWidth = 0
    setPadding(0, 0, 0, 0)
    Style.button(this)
    setOnClickListener { onClick() }
}

/** A view in a grid row: [weight] share of the width; fixed [w] x [h] centred, or fill when 0. */
internal class Cell(val view: View, val weight: Float, val w: Int, val h: Int)

internal fun CameraActivity.cell(view: View, weight: Float, size: Int = 0, height: Int = size) = Cell(view, weight, size, height)

/** A row of equal-height cells; each view fills its cell (or is centred at a fixed size). */
internal fun CameraActivity.gridRow(vararg cells: Cell, height: Int = dp(42)) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    for (c in cells) addView(FrameLayout(this@gridRow).apply {
        setPadding(dp(Space.XS), dp(Space.XXS), dp(Space.XS), dp(Space.XXS))
        (c.view as? TextView)?.takeIf { it !is Button }?.apply { maxLines = 1; isSingleLine = true }
        addView(c.view, if (c.w > 0) FrameLayout.LayoutParams(c.w, c.h, Gravity.CENTER)
        else FrameLayout.LayoutParams(-1, -1))
    }, LinearLayout.LayoutParams(0, height, c.weight))
    layoutParams = LinearLayout.LayoutParams(-1, -2)
}

/**
 * Portrait: the viewfinder at the top (as large as fits, 3:4) with the control rows
 * right under it; whatever height is left stays empty below them. The controls are
 * measured first, so on a short screen the viewfinder gives way, not the controls.
 */
internal class FinderColumn(context: android.content.Context, private val finder: View, private val rows: View) :
    android.view.ViewGroup(context) {
    /** Told the height left empty under the rows, and the viewfinder's, after each layout. */
    var onSpare: (Int, Int) -> Unit = { _, _ -> }
    init {
        addView(finder)
        addView(rows)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = View.MeasureSpec.getSize(widthMeasureSpec)
        val h = View.MeasureSpec.getSize(heightMeasureSpec)
        rows.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        finder.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(maxOf(0, h - rows.measuredHeight), View.MeasureSpec.AT_MOST))
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val left = (width - finder.measuredWidth) / 2
        finder.layout(left, 0, left + finder.measuredWidth, finder.measuredHeight)
        rows.layout(0, finder.measuredHeight, width, finder.measuredHeight + rows.measuredHeight)
        onSpare(height - finder.measuredHeight - rows.measuredHeight, finder.measuredHeight)
    }
}

/**
 * A landscape control column that always fits the screen's height. The keys are sized
 * in dp, and a phone set to a large display size (or a short screen) has fewer dp
 * across: there the whole column is scaled down evenly instead of losing its last rows.
 */
internal class FitColumn(context: android.content.Context, private val column: View) : android.view.ViewGroup(context) {
    init {
        clipChildren = false
        clipToPadding = false
        addView(column)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = View.MeasureSpec.getSize(widthMeasureSpec)
        val h = View.MeasureSpec.getSize(heightMeasureSpec)
        val exact = View.MeasureSpec.EXACTLY
        column.measure(View.MeasureSpec.makeMeasureSpec(w, exact), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val natural = column.measuredHeight
        val scale = if (h > 0 && natural > h) (h.toFloat() / natural).coerceAtLeast(0.6f) else 1f
        column.measure(View.MeasureSpec.makeMeasureSpec((w / scale).toInt(), exact),
            View.MeasureSpec.makeMeasureSpec((h / scale).toInt(), exact))
        column.pivotX = 0f
        column.pivotY = 0f
        column.scaleX = scale
        column.scaleY = scale
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        column.layout(0, 0, column.measuredWidth, column.measuredHeight)
    }
}

/** Resolves the exact film name frozen into [recipe] (legendary / built-in stock). */
internal fun CameraActivity.shotFilmLabel(recipe: Map<String, Float>): String {
    val labId = (recipe[LAB_KEY] ?: 0f).toInt()
    if (labId < 0) {
        org.photoall.film.archive.ArchiveCatalog.legendaryDossiers
            .firstOrNull { org.photoall.film.archive.ArchiveCatalog.legendaryId(it) == labId }
            ?.let { return it.displayName }
    }
    if (labId != 0) {
        org.photoall.film.settings.FilmLab[labId]?.let { f ->
            return if (f.name.contains(f.iso.toString())) f.name else "${f.name} ${f.iso}"
        }
    }
    return FilmEngine.filmStocks[recipe.getValue("film").toInt().coerceIn(0, FilmEngine.filmStocks.lastIndex)]
}
