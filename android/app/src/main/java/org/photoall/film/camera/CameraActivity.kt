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

/**
 * Film camera. The viewfinder shows the film's per-pixel response live; the shutter
 * captures JPEG or RAW (DNG), develops it with the full spectral model and saves it.
 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraActivity : ComponentActivity() {

    internal val engineThread = Executors.newSingleThreadExecutor()

    internal val main = Handler(Looper.getMainLooper())

    internal lateinit var store: SettingsStore

    internal var engine: FilmEngine? = null

    internal lateinit var viewfinder: FilmViewfinder

    internal lateinit var overlay: ViewfinderOverlay

    internal lateinit var status: TextView

    internal lateinit var modeLabel: TextView

    internal lateinit var recipeSummary: TextView // the film card's title

    internal lateinit var recipeSub: TextView     // paper / LUT under it

    internal lateinit var canister: CanisterView

    internal lateinit var recipeCard: LinearLayout

    // Landscape: the toy camera body around the viewfinder.
    internal lateinit var exposureRoller: Roller

    // landscape, manual exposure: two upright engraved wheels, ISO and shutter
    internal lateinit var isoWheel: org.photoall.film.ui.ScaleWheel

    internal lateinit var shutterWheel: org.photoall.film.ui.ScaleWheel

    internal var exposureBlock: View? = null

    internal var manualBlock: View? = null

    internal var blocksManual: Boolean? = null

    internal lateinit var lookRoller: Roller

    internal lateinit var lensWell: LensWell

    internal lateinit var amPill: TextView

    internal lateinit var exposureReadout: TextView

    internal lateinit var lookReadout: TextView

    internal lateinit var counterReadout: TextView

    internal val lookCaption by lazy { TextView(this) }

    // The look card pages through film, paper and LUT; a long press opens the picker strip.
    internal var lookPage = 0

    internal lateinit var swatch: Swatch

    internal lateinit var cardContent: LinearLayout

    internal lateinit var pageDots: LinearLayout

    internal lateinit var pickerPanel: LinearLayout

    internal lateinit var picker: LookPicker

    internal lateinit var pickerTitle: TextView

    /** Under the strip: the families of the page shown (a tap jumps to its first). Film / paper / LUT is the card's swipe. */
    internal lateinit var pickerTabs: LinearLayout       // the whole row (it fades as one)

    internal lateinit var pickerGroupTabs: LinearLayout  // the families of the page shown

    internal lateinit var pickerTabScroll: android.widget.HorizontalScrollView

    internal var pickerGroups: List<Pair<String, Int>> = emptyList()

    internal var pickerGroupOf: (Int) -> String? = { null }

    internal var shownPickerGroup: String? = null

    internal var pickerOpen = false

    internal var pendingPick: Runnable? = null

    internal val pickerBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closePicker()
    }

    internal val eyeBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setEyepiece(false)
    }

    // ===== 旁轴 through the eyepiece ==============================================================

    /** The long press on the viewfinder: the controls gone, the screen black, the finder large, as to the eye. */
    @JvmField internal var eyepiece = false

    internal val hiddenForEye = mutableListOf<Pair<View, Int>>()

    internal fun setEyepiece(on: Boolean) {
        if (on == eyepiece) return
        eyepiece = on
        haptics.play(Haptics.Event.LOCKED)
        if (on) {
            showEyepiece()
            if (getSharedPreferences("coach", MODE_PRIVATE).getBoolean("eyepiece_told", false).not()) {
                getSharedPreferences("coach", MODE_PRIVATE).edit().putBoolean("eyepiece_told", true).apply()
                android.widget.Toast.makeText(this, "目镜：轻点拍摄，双击对焦，双指变焦；长按或返回键退出", android.widget.Toast.LENGTH_LONG).show()
            }
        } else {
            stopEyeMotion()
            android.view.Choreographer.getInstance().removeFrameCallback(eyeFrame)
            Rangefinder.releaseEye()
            restoreEyeHidden()
            overlay.eyepiece = false
            viewfinder.imageShift = floatArrayOf(0f, 0f)
            viewfinder.imageScale = 1f
            eyeBack.isEnabled = false
            window.insetsController?.show(android.view.WindowInsets.Type.systemBars())
            attachLayout()
        }
    }

    internal fun restoreEyeHidden() {
        for ((v, vis) in hiddenForEye) v.visibility = vis
        hiddenForEye.clear()
    }

    /** The eyepiece layout: black, the finder as large as the screen lets it be. */
    internal fun showEyepiece() {
        restoreEyeHidden()
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val slot = ViewfinderFrame(this).also { it.landscape = landscape }
        stage.show(slot, FrameLayout(this).apply {
            // the camera's back all round, veiled as the overlay veils it (near the eye, not in focus)
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                org.photoall.film.ui.Skin.Backdrop(resources.displayMetrics.density, landscape),
                android.graphics.drawable.ColorDrawable(0x8a000000.toInt())))
            addView(slot, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        })
        startEyeMotion()
        android.view.Choreographer.getInstance().removeFrameCallback(eyeFrame)
        android.view.Choreographer.getInstance().postFrameCallback(eyeFrame)
        for (i in 0 until viewfinderFrame.childCount) {
            val v = viewfinderFrame.getChildAt(i)
            if (v === viewfinder || v === overlay || v === curtain || v === shotFx) continue
            if (v.visibility == View.VISIBLE) { hiddenForEye += v to v.visibility; v.visibility = View.INVISIBLE }
        }
        overlay.eyepiece = true
        eyeBack.isEnabled = true
        window.insetsController?.let {
            it.hide(android.view.WindowInsets.Type.systemBars())
            it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    // ----- the eye behind the eyepiece: the phone's turning, as the eye's offset, springing back

    internal val eyeSensors by lazy { getSystemService(android.hardware.SensorManager::class.java) }

    internal var eyeAngleX = 0f // radians the camera has turned about the screen's vertical, decaying

    internal var eyeAngleY = 0f // and about its horizontal

    internal var eyeLastNs = 0L

    internal var eyeX = 0f

    internal var eyeY = 0f

    internal val eyeMotion = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent) {
            val ns = e.timestamp
            val dt = if (eyeLastNs == 0L) 0f else ((ns - eyeLastNs) / 1e9f).coerceIn(0f, 0.1f)
            eyeLastNs = ns
            // the device's rates into the screen's axes (the display may be turned)
            val rx = e.values[0]; val ry = e.values[1]
            val (up, right) = when (display?.rotation ?: android.view.Surface.ROTATION_0) {
                android.view.Surface.ROTATION_90 -> -rx to ry
                android.view.Surface.ROTATION_270 -> rx to -ry
                android.view.Surface.ROTATION_180 -> -ry to -rx
                else -> ry to rx
            }
            // turned right (about the vertical, clockwise from above), the eyepiece moves left of
            // the eye; tipped up, it moves down. The eye follows back to the axis within a second.
            // a gyroscope's resting bias (a few hundredths of a radian a second) is no turn
            fun still(v: Float) = if (abs(v) < 0.03f) 0f else v - 0.03f * kotlin.math.sign(v)
            val leak = kotlin.math.exp(-dt / 0.45f)
            eyeAngleX = (eyeAngleX + still(up) * dt) * leak
            eyeAngleY = (eyeAngleY + still(right) * dt) * leak
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
    }

    internal fun startEyeMotion() {
        eyeLastNs = 0L; eyeAngleX = 0f; eyeAngleY = 0f
        if (org.photoall.film.ui.Skin.calm) return
        eyeSensors.getDefaultSensor(android.hardware.Sensor.TYPE_GYROSCOPE)?.let {
            eyeSensors.registerListener(eyeMotion, it, android.hardware.SensorManager.SENSOR_DELAY_GAME)
        }
    }

    internal fun stopEyeMotion() {
        eyeSensors.unregisterListener(eyeMotion)
        eyeAngleX = 0f; eyeAngleY = 0f; eyeX = 0f; eyeY = 0f
        Rangefinder.eyeX = 0f; Rangefinder.eyeY = 0f
    }

    /** Through the eyepiece the eye follows the phone at the screen's own rate (not the skin's 25 a second). */
    internal val eyeFrame = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!eyepiece) return
            updateEye()
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** Each frame through the eyepiece: the eye's offset, the far image moved with it. */
    internal fun updateEye() {
        if (!eyepiece) return
        // about 6° of turn takes the eye to the edge of its play; the gravity's tilt adds a little
        // and an eye is never quite still: a slow small drift
        val t = org.photoall.film.ui.Skin.time
        val drift = if (org.photoall.film.ui.Skin.calm) 0f else 1f
        val tx = (eyeAngleX * 9f + drift * 0.04f * kotlin.math.sin(t * 0.7f)).coerceIn(-1f, 1f)
        val ty = (eyeAngleY * 9f + drift * 0.03f * kotlin.math.sin(t * 0.53f + 1f)).coerceIn(-1f, 1f)
        eyeX += (tx - eyeX) * 0.5f
        eyeY += (ty - eyeY) * 0.5f
        Rangefinder.eyeX = eyeX; Rangefinder.eyeY = eyeY
        val w = viewfinder.width.toFloat(); val h = viewfinder.height.toFloat()
        val short = minOf(w, h)
        // the image as the overlay draws it (Rangefinder.drawLevel), turned with the finder when upright
        val ix = eyeX * Rangefinder.IMAGE_SHIFT * short
        val iy = eyeY * Rangefinder.IMAGE_SHIFT * short
        viewfinder.imageShift = if (h > w) floatArrayOf(-iy, ix) else floatArrayOf(ix, iy)
        viewfinder.imageScale = Rangefinder.IMAGE_SCALE
        overlay.invalidate()
    }

    /** The lens's focus where the patch looks: the subject as the last focus found it (diopters). */
    internal var rfSubject: Float? = null

    internal var rfGhost = 0f

    /**
     * 旁轴: the patch's second image. A rangefinder's two images stand apart by how far the lens
     * is focused from the subject: here, the lens's focus now against where the autofocus last
     * found the subject. While it hunts they swing apart and come together as it settles; with
     * manual focus they part as the ring turns away and meet where it was sharp.
     */
    internal fun updatePatch() {
        val w = viewfinder.width.toFloat(); val h = viewfinder.height.toFloat()
        if (!org.photoall.film.ui.Skin.rangefinder || w <= 0f || h <= 0f) {
            viewfinder.patch = floatArrayOf(0f, 0f, 0f, 0f)
            return
        }
        val short = minOf(w, h)
        val upright = h > w // the finder turned with the camera (see Rangefinder.draw)
        val pw = short * (if (upright) Rangefinder.PATCH_SHORT else Rangefinder.PATCH_LONG)
        val ph = short * (if (upright) Rangefinder.PATCH_LONG else Rangefinder.PATCH_SHORT)
        val inset = short * 0.008f // inside the patch's soft edge
        val k = if (eyepiece) Rangefinder.IMAGE_SCALE else 1f
        val sh = if (eyepiece) viewfinder.imageShift else floatArrayOf(0f, 0f)
        val cxp = w / 2 + sh[0]; val cyp = h / 2 + sh[1]
        viewfinder.patch = floatArrayOf(cxp - (pw / 2 - inset) * k, cyp - (ph / 2 - inset) * k, cxp + (pw / 2 - inset) * k, cyp + (ph / 2 - inset) * k)
        val c = exposure
        val f = c?.lensFocus
        val state = c?.afState ?: -1
        val found = state == android.hardware.camera2.CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
            state == android.hardware.camera2.CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED
        if (f != null && found) rfSubject = f
        val subject = rfSubject
        val target = if (f == null || subject == null) 0f else ((f - subject) * 0.5f).coerceIn(-0.7f, 0.7f)
        rfGhost += (target - rfGhost) * (if (found) 0.18f else 0.35f)
        if (abs(rfGhost) < 0.002f) rfGhost = 0f
        val along = rfGhost * short * Rangefinder.PATCH_LONG * (if (eyepiece) Rangefinder.IMAGE_SCALE else 1f)
        viewfinder.patchGhost = if (upright) floatArrayOf(0f, along) else floatArrayOf(along, 0f)
    }

    internal lateinit var controls: LinearLayout

    internal lateinit var viewfinderFrame: ViewfinderFrame

    // Top bar: flash, HDR, the frame counter, histogram, settings.
    internal lateinit var topBar: LinearLayout

    internal lateinit var flashIcon: ImageView

    internal lateinit var histogramIcon: ImageView

    internal lateinit var settingsIcon: ImageView

    internal lateinit var frameCount: TextView

    internal lateinit var frameNote: TextView

    // Beside the film card: the EV button, which opens the ruler dial below.
    internal lateinit var evButton: LinearLayout

    internal lateinit var evDial: RulerDial

    internal lateinit var dialRow: LinearLayout

    internal var evOpen = false
    internal lateinit var evCaption: TextView
    /** Portrait: the album, the shutter and the tools; larger and higher while the exposure bar is folded away. */
    internal var keysRow: LinearLayout? = null
    internal var cardZoom: Zoomed? = null // the film card and 曝光
    internal var dialShelf: android.widget.FrameLayout? = null // the exposure bar's own room
    internal var keysAt = 0f // 0 the bar folded away, all else large; 1 the bar out
    internal var keysMove: android.animation.ValueAnimator? = null
    internal var keysMoveTo = 0f

    // Manual exposure in the band: ISO / shutter chips and one ruler for the chosen one.
    internal lateinit var manualRow: LinearLayout

    internal lateinit var manualDial: RulerDial

    internal lateinit var isoChip: TextView

    internal lateinit var shutterChip: TextView

    internal var manualKey = Settings.SHUTTER

    internal lateinit var quickButton: ImageView

    /** The shooting-settings sheet while open: rebuilds itself when a setting changes. */
    internal var sheetRefresh: ((String) -> Unit)? = null

    internal lateinit var rotateButton: org.photoall.film.ui.RotateHint

    // Orientation the rotate button would switch to (ActivityInfo.SCREEN_ORIENTATION_*).
    internal var offeredOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

    // The layout the user chose. Portrait-only screens opened over the camera (settings,
    // the album) and a rebuild for a new theme must not lose it.
    internal var chosenOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

    internal val hideRotate = Runnable { rotateButton.dismiss() }

    internal lateinit var orientationListener: OrientationEventListener

    // The creative LUT last sent to the engine (engine thread), to skip re-uploads.
    internal var appliedLut: Pair<Int, Float>? = null

    internal lateinit var evLabel: TextView

    internal lateinit var zoomLabel: TextView

    internal lateinit var lensRow: LinearLayout

    internal lateinit var zoomBar: ZoomBar

    internal lateinit var facingButton: ImageView

    internal var fromBlindBox = false

    internal var blindBoxSuggestedName = "盲盒预设"

    internal lateinit var blindBoxSavePill: TextView

    internal val blindBoxExitBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = promptExitBlindBox()
    }

    internal lateinit var peakButton: Button

    internal lateinit var distanceLabel: TextView

    internal lateinit var focusSeek: SeekBar

    /**
     * While the strip shows the LUTs and one is chosen, the shutter is also the LUT's
     * strength: a ring round it, turned by drawing circles on the shutter (clockwise for more). A
     * tap still takes the picture.
     */
    internal val lutDial by lazy { org.photoall.film.ui.StrengthDial(resources.displayMetrics.density) }

    internal var lutDialOn = false
    /** The ring turned with the list closed goes again on its own. */
    internal val lutDialAway = Runnable { if (!lutDialOn && !lutDialDragging) revealLutDial(false) }

    internal var lutDialDragging = false

    internal var lutDialAnim: android.animation.ValueAnimator? = null

    internal var lutDialActiveAnim: android.animation.ValueAnimator? = null

    /** Landscape: manual focus as a rail on the picture's right edge (portrait has the row). */
    internal lateinit var focusRail: org.photoall.film.ui.FocusRail

    internal lateinit var mfRow: LinearLayout

    internal lateinit var thumbnail: ImageView

    internal lateinit var shutter: View

    internal var provider: ProcessCameraProvider? = null

    internal var camera: Camera? = null

    internal var capture: ImageCapture? = null

    /** HDR: a zero-lag Camera2 session in place of CameraX (see ZslCamera). */
    internal var zsl: ZslCamera? = null

    internal var zslPaused = false

    /** The lens in use (CameraX lists it whether bound or not). */
    internal var boundInfo: CameraInfo? = null

    internal var lastUnderChange = 0L

    internal var underWanted: Double? = null

    internal var underWantedAt = 0L

    internal var rawCapture = false

    internal var front = false

    internal var lensId: String? = null

    /** RAW from this physical lens of the bound logical camera (an ultra-wide, a telephoto); null: the camera's own. */
    /**
     * RAW only from the main camera (and its zoom stops, the main sensor cropped). A Galaxy
     * S23 Ultra handed a pinned telephoto's RAW stream the main sensor's data under the
     * telephoto's name (a finger over the main lens blacked out every focal length), and
     * phones hide their telephotos' RAW anyway: another lens's focal length shoots JPEG,
     * through the logical camera's zoom, and its record says which lens the camera reported.
     */
    internal var lensJpeg = false

    /** The still use case gives YUV frames (stacked, then developed as an imported picture), not the phone's JPEG. */
    internal var yuvCapture = false

    /** Shots in a row on which the YUV frames all failed; two and the lens goes back to JPEG. */
    internal var yuvFailures = 0

    /** The physical lens the chosen focal length should be on, to check against what the camera reports. */
    internal var lensExpected: String? = null

    internal val toldLens = mutableSetOf<String>()

    // 直出 or a LUT alone: the phone's own JPEG (its rendering, what its camera app gives),
    // not a RAW developed without film; a RAW to keep still asks for the RAW
    /**
     * The phone's own tone curve: with the film off, and on any lens but the main camera's 1×
     * (its JPEG is the phone's picture, only coloured by the LUT; the rest the phone decides).
     */
    internal fun systemToneWanted() = !store.flag(Settings.FILM_ON) || lensJpeg

    @Volatile private var engineUnavailable = false

    internal fun rawWanted() = store.flag(Settings.RAW) && !lensJpeg && !engineUnavailable &&
        (store.flag(Settings.FILM_ON) || store.flag(Settings.KEEP_RAW))

    internal var pendingZoom: Float? = null // applied once a lens switch has bound

    internal val analysisThread = Executors.newSingleThreadExecutor()

    internal var exposure: FilmExposure? = null

    internal var meter: PreviewMeter? = null

    @Volatile private var lastLut: ByteArray? = null // the viewfinder's film LUT, for the histogram
    internal var evStops = 0.0

    // Settings live on their own screen; these decide what to redo on return.
    internal var settingsOpen = false

    internal var bindSnapshot = emptyList<Float>()

    internal var developing = 0
        set(value) { field = value; org.photoall.film.export.ExportQueue.cameraBusy = value > 0 } // the export queue waits for it

    internal var skinShown = 0f // the camera style the views were built in

    internal val shotFx by lazy { org.photoall.film.ui.Skin.ShotFx(this) }

    internal var skinTicker: Runnable? = null

    /** Gravity, smoothed, as the tilt the style's layers and lights follow. */
    internal val tiltListener = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent) {
            val (gx, gy) = when (display?.rotation) {
                android.view.Surface.ROTATION_90 -> -e.values[1] to e.values[0]
                android.view.Surface.ROTATION_270 -> e.values[1] to -e.values[0]
                else -> e.values[0] to e.values[1]
            }
            val skin = org.photoall.film.ui.Skin
            // held upright the phone leans back about 45 degrees: that is the rest position
            skin.tiltX += ((-gx / 5f).coerceIn(-1f, 1f) - skin.tiltX) * 0.12f
            skin.tiltY += (((gy - 6.5f) / 5f).coerceIn(-1f, 1f) - skin.tiltY) * 0.12f
        }
        override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) {}
    }

    /**
     * The style's motion: time and tilt, redrawn while the screen is in front. 25 times a
     * second, not at the display's rate: every vsync on a 120 Hz screen (Xiaomi 18 Pro) kept
     * the whole body redrawn 120 times a second and the phone hot. With the system's
     * animations off there is no motion and no tilt.
     */
    internal fun runSkin(on: Boolean) {
        val sensors = getSystemService(android.hardware.SensorManager::class.java)
        sensors.unregisterListener(tiltListener)
        skinTicker?.let { main.removeCallbacks(it) }
        skinTicker = null
        if (!on || !org.photoall.film.ui.Skin.active) return
        // animations off: no motion, only the film body's meter kept current, four times a second
        val calm = org.photoall.film.ui.Skin.calm
        if (!calm) sensors.getDefaultSensor(android.hardware.Sensor.TYPE_GRAVITY)?.let {
            sensors.registerListener(tiltListener, it, android.hardware.SensorManager.SENSOR_DELAY_UI)
        }
        val start = android.os.SystemClock.uptimeMillis()
        skinTicker = object : Runnable {
            override fun run() {
                if (skinTicker !== this) return
                main.postDelayed(this, if (calm) 250 else 40)
                skinFrame(start)
            }
        }.also { main.post(it) }
    }

    /** The tilt 经典's ground was last drawn at. */
    internal var drawnTiltX = 9f

    internal var drawnTiltY = 9f

    internal fun skinFrame(start: Long) {
            run {
                if (!org.photoall.film.ui.Skin.calm) org.photoall.film.ui.Skin.time = (android.os.SystemClock.uptimeMillis() - start) / 1000f
                if (org.photoall.film.ui.Skin.kind == org.photoall.film.ui.Skin.CAMERA) {
                    // 经典 moves only with the tilt (its pool of light) and a shot (the disc's
                    // blink): drawn again only then, not 25 times a second (each redraw of the
                    // shutter re-renders its glass)
                    val tx = org.photoall.film.ui.Skin.tiltX; val ty = org.photoall.film.ui.Skin.tiltY
                    if (abs(tx - drawnTiltX) > 0.006f || abs(ty - drawnTiltY) > 0.006f) {
                        drawnTiltX = tx; drawnTiltY = ty
                        if (::stage.isInitialized) stage.body?.background?.invalidateSelf()
                    }
                    val face = shutter.background as? org.photoall.film.ui.Skin.Shutter
                    if (face == null || org.photoall.film.ui.Skin.time - face.shotAt < 0.6f) shutter.background?.invalidateSelf()
                } else {
                    if (::stage.isInitialized) stage.body?.background?.invalidateSelf()
                    shutter.background?.invalidateSelf()
                    // the lamps in the film's perforations
                    if (org.photoall.film.ui.Skin.kind == org.photoall.film.ui.Skin.CHRISTMAS) overlay.invalidate()
                }
                if (!filmBodyActive() && org.photoall.film.ui.Skin.rangefinder) updateLightMeter() // the finder's display, upright too
                if (org.photoall.film.ui.Skin.rangefinder) { if (!eyepiece) updateEye(); updatePatch() }
                if (filmBodyActive()) {
                    updateLightMeter()
                    for (v in listOf(lensBarrel, rewindCrank, cartridge, speedDial, frameCounter, windLever)) v.invalidate()
                    val sx = -org.photoall.film.ui.Skin.tiltX * dp(3)
                    val sy = org.photoall.film.ui.Skin.tiltY * dp(2)
                    for (col in listOf(lensBarrel.parent as? View, speedDial.parent as? View)) col?.let {
                        it.background?.invalidateSelf()
                    }
                }
            }
    }

    internal var themeShown = 0f // the theme the views were built in

    internal lateinit var haptics: Haptics

    internal val rebake = Runnable { engineThread.later { bakeLut() } }

    /**
     * A re-bake as soon as the engine is free, at most one waiting: while a value keeps
     * changing (a dial being turned) the preview follows it frame by frame and ends on the
     * last value, where the debounced [rebake] would wait for the change to stop.
     */
    @Volatile private var bakeWaiting = false
    internal fun bakeSoon() {
        main.removeCallbacks(rebake)
        if (bakeWaiting) return
        bakeWaiting = true
        engineThread.later { bakeWaiting = false; bakeLut() }
    }

    internal val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) bindCamera() else status.text = "需要相机权限才能取景"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // adb: "am start ... --ei skin 2" picks a camera style (to look at each on a phone)
        // used once: the task keeps its first intent, and a rebuild (after a theme change) must not apply it again
        if (savedInstanceState == null) intent.getIntExtra("skin", -1).takeIf { it >= 1 }?.let {
            SettingsStore(this)[Settings.THEME] = (org.photoall.film.ui.Style.palettes.size + it - 1).toFloat()
        }
        intent.removeExtra("skin")
        org.photoall.film.ui.Style.apply(this)
        super.onCreate(savedInstanceState)
        // the first open after an install or an update: what this version brought, once
        if (savedInstanceState == null && org.photoall.film.settings.WhatsNewActivity.due(this))
            window.decorView.post { org.photoall.film.settings.WhatsNewActivity.open(this) }
        if (savedInstanceState == null)
            askedRawFor = intent.getStringExtra(EXTRA_RAW_FOR)?.takeIf { it == RAW_FOR_TUNE }
        // 60 Hz is plenty for a viewfinder that runs at the camera's 30: a 120 Hz panel kept
        // at full rate the whole time the camera is open costs heat (Xiaomi 18 Pro)
        window.attributes = window.attributes.also { it.preferredRefreshRate = 60f }
        seenConfig = android.content.res.Configuration(resources.configuration)
        getSharedPreferences("camera_quirks", MODE_PRIVATE).let { q ->
            // once per install: what builds before 39 learnt from a stall (raw_no_analysis_*, no
            // longer written) is cleared. Marked done on every install's first start, so a
            // quirk learnt later (raw_camera2, raw_unusable_*) is never wiped by it.
            if (!q.contains("stall_reset_v39")) q.edit().apply {
                if (q.all.keys.any { it.startsWith("raw_no_analysis_") }) {
                    for (key in q.all.keys) if (key.startsWith("raw_no_analysis_") || key.startsWith("raw_unusable_")) remove(key)
                    remove("raw_camera2")
                    remove("zsl_blocked")
                }
                putBoolean("stall_reset_v39", true)
            }.apply()
        }
        getSystemService(android.hardware.camera2.CameraManager::class.java).registerAvailabilityCallback(availability, main)
        store = SettingsStore(this)
        themeShown = store[Settings.THEME]
        haptics = Haptics(window.decorView) { store[Settings.HAPTICS].toInt() }
        viewfinder = FilmViewfinder(this).apply {
            onPinch = { factor -> zoomBy(factor) }
            onPinchEnd = { settleZoomLens() }
            // through the eyepiece a tap is the release (the controls are gone); focus by a double tap
            onTap = { x, y -> if (eyepiece) shutter.performClick() else if (flashDock != null) closeFlashModes() else if (pickerOpen) closePicker() else focusAt(x, y) }
            onDoubleTap = { x, y -> focusAt(x, y, lock = true) }
            onLongPress = { if (org.photoall.film.ui.Skin.rangefinder) setEyepiece(!eyepiece) }
        }
        overlay = ViewfinderOverlay(this)

        // One grid for every control row: same side padding, same row height, and
        // each row split into equal cells, so columns line up from row to row.
        status = label(12f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setTextColor(Style.TEXT_2) }
        // every status line also goes to the diagnostics' recent events (what the user saw)
        status.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { s?.toString()?.let { org.photoall.film.CrashReport.event(it) } }
        })
        modeLabel = label(12f).apply { gravity = Gravity.END; setTextColor(Style.TEXT_2); typeface = Style.medium }
        evLabel = label(15f).apply { gravity = Gravity.CENTER; typeface = android.graphics.Typeface.MONOSPACE; setTypeface(typeface, android.graphics.Typeface.BOLD) }
        zoomLabel = label(14f).apply { gravity = Gravity.CENTER; minWidth = dp(48) }
        distanceLabel = label(13f).apply { gravity = Gravity.CENTER; minWidth = dp(64) }
        // The lenses sit on the viewfinder's lower edge, as round focal-length buttons.
        // a slide along them (rather than a tap) turns them into the zoom ruler
        lensRow = object : LinearLayout(this) {
            private var downX = 0f
            private var downY = 0f
            private var sliding = false
            private val slop = android.view.ViewConfiguration.get(this@CameraActivity).scaledTouchSlop
            override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; sliding = false }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX
                        if (abs(dx) > slop && abs(dx) > abs(e.rawY - downY) && beginZoomBar()) {
                            sliding = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                            downX = e.rawX // the ruler starts where the slide is recognised: no jump
                            return true
                        }
                    }
                }
                return false
            }
            @android.annotation.SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
                when (e.actionMasked) {
                    // a touch in the gaps between the buttons stays the viewfinder's (focus), as before
                    android.view.MotionEvent.ACTION_DOWN -> return false
                    android.view.MotionEvent.ACTION_MOVE -> if (sliding) slideZoomBar(e.rawX - downX)
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { if (sliding) endZoomBar(); sliding = false }
                }
                return true
            }
        }.apply { gravity = Gravity.CENTER_VERTICAL }
        zoomBar = ZoomBar(this).apply { visibility = View.GONE; alpha = 0f }
        facingButton = ImageView(this).apply {
            contentDescription = "切换前后镜头"
            setImageDrawable(Icon(Icon.Kind.FLIP, 0xfff2f0ea.toInt(), 1.8f))
            setPadding(dp(Space.S), dp(Space.S), dp(Space.S), dp(Space.S))
            background = org.photoall.film.ui.GlassKey.Background(resources.displayMetrics.density)
            Style.pressable(this)
            setOnClickListener { flipFacing() }
        }
        flashIcon = iconButton("闪光") { showFlashModes(flashIcon) }
        studioEntry = org.photoall.film.ui.StudioEntry(this).apply {
            setOnClickListener { haptics.play(Haptics.Event.SEGMENT); showStudio() }
            setOnTouchListener(presetPeekTouch)
        }
        histogramIcon = iconButton("直方图") {
            store[Settings.HISTOGRAM] = if (store.flag(Settings.HISTOGRAM)) 0f else 1f
            haptics.play(Haptics.Event.SEGMENT)
        }
        settingsIcon = iconButton("参数") { openSettings() }.apply { setImageDrawable(Icon(Icon.Kind.TUNE, Style.TEXT)) }
        frameCount = label(20f).apply { typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD) }
        frameNote = label(11f).apply { setTextColor(Style.TEXT_2); typeface = android.graphics.Typeface.MONOSPACE; letterSpacing = 0.06f }
        topBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Space.XS), 0, dp(Space.XS), 0)
        }
        quickButton = ImageView(this).apply {
            contentDescription = "拍摄设置"
            setImageDrawable(Icon(Icon.Kind.GRID, Style.TEXT))
            setPadding(dp(Space.L), dp(Space.L), dp(Space.L), dp(Space.L))
            background = Style.surface(this@CameraActivity, radiusDp = 26f)
            Style.pressable(this)
            setOnClickListener { showQuickSheet() }
        }
        peakButton = button("峰值") { store[Settings.PEAKING] = if (store.flag(Settings.PEAKING)) 0f else 1f }
        focusSeek = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) store[Settings.FOCUS_DISTANCE] = progress / 1000f
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        focusRail = org.photoall.film.ui.FocusRail(this).apply {
            visibility = View.GONE
            onChange = { v -> store[Settings.FOCUS_DISTANCE] = v }
            onPeak = { haptics.play(Haptics.Event.SEGMENT); store[Settings.PEAKING] = if (store.flag(Settings.PEAKING)) 0f else 1f }
            onDetent = { kind -> haptics.play(when (kind) { 2 -> Haptics.Event.LIMIT; 1 -> Haptics.Event.STOP; else -> Haptics.Event.TICK }) }
        }
        thumbnail = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "相册"
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Style.SURFACE); setStroke(1, Style.HAIRLINE) }
            clipToOutline = true
            setOnClickListener { coach?.event("album"); org.photoall.film.ui.PageMotion.start(this@CameraActivity, Intent(this@CameraActivity, GalleryActivity::class.java)) }
            // long press: straight to the photo just taken (the newest, first in the viewer)
            setOnLongClickListener {
                haptics.play(Haptics.Event.SEGMENT)
                showLatestLarge()
                true
            }
        }
        shutter = View(this).apply {
            background = Style.shutter(this@CameraActivity)
            foreground = lutDial // drawn only while a LUT is being picked
            setOnClickListener { takePicture() }
            setOnTouchListener(lutDialTouch())
        }

        mfRow = gridRow(
            cell(label(13f).apply { text = "∞"; gravity = Gravity.CENTER; setTextColor(Style.TEXT_2) }, 0.6f),
            cell(focusSeek.also { Style.slider(it) }, 3.4f),
            cell(label(13f).apply { text = "近"; gravity = Gravity.CENTER; setTextColor(Style.TEXT_2) }, 0.6f),
            cell(distanceLabel, 1.2f),
            cell(peakButton, 1.2f),
        )
        // Film / paper / LUT: the film card (the stock's cartridge, its name, the paper and
        // LUT); tap to show the three switch rows, tap a name there for the full list.
        LutLibrary.load(this) // (its indexes kept up to date there)
        recipeSummary = label(15f).apply {
            ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = Style.medium
            maxLines = 1
        }
        recipeSub = label(12f).apply {
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(Style.TEXT_2)
            maxLines = 1
        }
        canister = CanisterView(this)
        swatch = Swatch(this).apply { visibility = View.GONE }
        // three dots down the right edge: which of film / paper / LUT the card shows
        pageDots = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            repeat(3) {
                addView(View(this@CameraActivity), LinearLayout.LayoutParams(dp(4), dp(4)).apply { topMargin = dp(2); bottomMargin = dp(2) })
            }
        }
        cardContent = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(FrameLayout(this@CameraActivity).apply {
                addView(canister, FrameLayout.LayoutParams(-1, -1))
                addView(swatch, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(dp(30), dp(40)))
            addView(LinearLayout(this@CameraActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(Space.S), 0, dp(Space.S), 0)
                addView(recipeSummary, LinearLayout.LayoutParams(-1, -2))
                addView(recipeSub, LinearLayout.LayoutParams(-1, -2))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        recipeCard = LinearLayout(this).apply {
            Style.pressable(this)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Space.S), 0, dp(Space.S), 0)
            background = panel()
            addView(cardContent, LinearLayout.LayoutParams(0, -1, 1f))
            addView(pageDots, LinearLayout.LayoutParams(dp(8), -2))
            contentDescription = "胶片、相纸、LUT：左右滑动切换，长按在取景框里挑选"
            setOnClickListener { if (lookPage == 2) showLutSheet() else showFilmSheet() }
            setOnLongClickListener { if (pickerOpen) closePicker() else openPicker(); true }
            setOnTouchListener(cardSwipe())
        }
        // The picker strip, over the viewfinder's lower edge in place of the lenses.
        pickerTitle = TextView(this).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(0xffe8e4dc.toInt())
            setShadowLayer(4f, 0f, 0f, 0xcc000000.toInt())
        }
        picker = LookPicker(this).apply {
            onHover = { i -> haptics.play(Haptics.Event.TICK); schedulePick(i); markPickerGroup(i) }
            onSettle = { i -> commitPick(i) }
        }
        pickerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true // taps on its edges do not reach the viewfinder
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0x8c000000.toInt(), 0xcc000000.toInt()))
            setPadding(0, dp(Space.XXL), 0, dp(Space.S))
            addView(pickerTitle, LinearLayout.LayoutParams(-1, -2))
            addView(LookPicker.Marker(this@CameraActivity), LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(6) })
            addView(picker, LinearLayout.LayoutParams(-1, dp(88)).apply { topMargin = dp(2) })
            pickerGroupTabs = LinearLayout(this@CameraActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(Space.M), 0, dp(Space.M), 0)
            }
            pickerTabScroll = android.widget.HorizontalScrollView(this@CameraActivity).apply { isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength((28 * resources.displayMetrics.density).toInt());
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                isHorizontalFadingEdgeEnabled = true
                setFadingEdgeLength(dp(16))
                addView(pickerGroupTabs, android.widget.FrameLayout.LayoutParams(-2, -1))
            }
            pickerTabs = LinearLayout(this@CameraActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(pickerTabScroll, LinearLayout.LayoutParams(0, -1, 1f))
            }
            addView(pickerTabs, LinearLayout.LayoutParams(-1, dp(36)).apply { topMargin = dp(4) })
            visibility = View.GONE
        }
        onBackPressedDispatcher.addCallback(this, blindBoxExitBack)
        onBackPressedDispatcher.addCallback(this, pickerBack)
        onBackPressedDispatcher.addCallback(this, flashBack)
        onBackPressedDispatcher.addCallback(this, eyeBack)
        // Landscape body: violet roller = exposure, amber roller = the look, a lens well, an HDR switch.
        val (eLight, eMid, eDark) = Toy.exposureRoller()
        val (lLight, lMid, lDark) = Toy.lookRoller()
        exposureRoller = Roller(this, eLight, eMid, eDark).apply {
            contentDescription = "曝光滚轮：左右滚动调整，点按切换或归零，长按切换自动 / 手动"
            onStep = { s -> if (store.flag(Settings.MANUAL)) stepManual(s) else changeEv(s) }
            onTap = {
                if (store.flag(Settings.MANUAL)) chooseManual(if (manualKey == Settings.ISO) Settings.SHUTTER else Settings.ISO)
                else if (evStops != 0.0) changeEv(-(evStops * 3).roundToInt())
            }
            onLongPress = { toggleManual() }
        }
        fun wheel(key: String, what: String) = org.photoall.film.ui.ScaleWheel(this).apply {
            val setting = Settings.byKey.getValue(key) as org.photoall.film.settings.Setting.Slider
            range = setting.min.toInt()..setting.max.toInt()
            value = store[key].toInt()
            labelOf = if (key == Settings.ISO) { t -> if (t % 3 == 0) "${Settings.iso(t.toFloat())}" else null }
                else { t -> if (t % 3 == 0) Settings.shutterLabel(t.toFloat()).replace("1/", "") else null }
            contentDescription = "$what：上下拨动调整，长按切换自动 / 手动"
            onStep = { s -> stepManual(s, key) }
            onLongPress = { toggleManual() }
        }
        isoWheel = wheel(Settings.ISO, "ISO")
        shutterWheel = wheel(Settings.SHUTTER, "快门")
        lookRoller = Roller(this, lLight, lMid, lDark).apply {
            contentDescription = "胶卷滚轮：左右滚动换片，点按换类别，长按在取景框里挑选"
            onStep = { s -> stepLook(s) }
            onTap = {
                lookPage = (lookPage + 1) % 3
                haptics.play(Haptics.Event.SEGMENT)
                coach?.event("page")
                updateLabels()
                if (pickerOpen) fillPicker(animate = true)
            }
            onLongPress = { if (pickerOpen) closePicker() else openPicker() }
        }
        lensWell = LensWell(this).apply {
            contentDescription = "焦距：拖动旋钮选择镜头"
            onSelect = { i -> options.getOrNull(i)?.let { selectLens(it) } }
        }
        amPill = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 20f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            includeFontPadding = false
            setPadding(0, 0, 0, dp(Space.XS)) // the key's face sits above its side
            setOnClickListener { toggleManual() }
        }
        fun readout(color: Int) = TextView(this).apply {
            textSize = 13f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            setTextColor(color)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        exposureReadout = readout(eMid)
        lookReadout = readout(lMid)
        counterReadout = readout(Toy.INK).apply { textSize = 16f }
        // EV: a button that shows the bias and opens a ruler in thirds of a stop.
        evButton = LinearLayout(this).apply {
            Style.pressable(this)
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = panel()
            contentDescription = "曝光补偿"
            addView(evLabel, LinearLayout.LayoutParams(-2, -2))
            evCaption = label(11f).apply { text = "曝光 ▾"; setTextColor(Style.TEXT_2) }
            addView(evCaption, LinearLayout.LayoutParams(-2, -2))
            setOnLongClickListener {
                // hold to switch between automatic and manual exposure
                val manual = !store.flag(Settings.MANUAL)
                if (manual) evOpen = true // its two values are on the bar
                store[Settings.MANUAL] = if (manual) 1f else 0f
                status.text = if (manual) "手动曝光：左右拖动刻度调 ISO 和快门（长按此键回到自动）" else "已回到自动曝光"
                haptics.play(Haptics.Event.LOCKED)
                true
            }
            setOnClickListener {
                evOpen = !evOpen
                haptics.play(Haptics.Event.SEGMENT)
                updateLabels()
            }
        }
        evDial = RulerDial(this).apply {
            onHold = { toggleShutterHigh() }
            onStep = { changeEv(it) }
            onReset = { changeEv(-(evStops * 3).roundToInt()) }
        }
        dialRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = panel(ruler = true)
            setPadding(0, 0, 0, 0)
            contentDescription = "曝光刻度：左右拖动按 1/3 档调整，双击归零"
            addView(evDial, LinearLayout.LayoutParams(-1, -2))
            visibility = View.GONE
        }
        manualDial = RulerDial(this).apply {
            onHold = { toggleShutterHigh() }
            onStep = { stepManual(it) }
            onReset = {
                // double tap: back to the settings' defaults (ISO 200, 1/125)
                store[manualKey] = Settings.byKey.getValue(manualKey).default
                haptics.play(Haptics.Event.STOP)
            }
        }
        isoChip = manualChip("ISO") { chooseManual(Settings.ISO) }
        shutterChip = manualChip("快门") { chooseManual(Settings.SHUTTER) }
        manualRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = panel()
            setPadding(dp(Space.S), 0, 0, 0)
            contentDescription = "手动曝光：点 ISO 或快门选择，左右拖动刻度调整"
            // the two values as a little segmented pill; the ruler moves the raised one
            addView(LinearLayout(this@CameraActivity).apply {
                setPadding(dp(Space.XS), dp(Space.XS), dp(Space.XS), dp(Space.XS))
                background = GradientDrawable().apply { cornerRadius = dp(17).toFloat(); setColor(Style.BG) }
                addView(isoChip, LinearLayout.LayoutParams(-2, dp(28)))
                addView(shutterChip, LinearLayout.LayoutParams(-2, dp(28)).apply { marginStart = dp(2) })
            }, LinearLayout.LayoutParams(-2, -2))
            addView(manualDial, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4) })
            visibility = View.GONE
        }
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Space.M), dp(Space.S), dp(Space.M), dp(Space.XS))
            // the EV ruler and manual focus rows open and close smoothly
            layoutTransition = android.animation.LayoutTransition().apply {
                setDuration(220)
            }
        }
        // Shown for a few seconds when the phone is turned; tapping it switches layout.
        rotateButton = org.photoall.film.ui.RotateHint(this).apply {
            setOnClickListener { haptics.play(Haptics.Event.LOCKED); rotateTo(offeredOrientation) }
        }
        fromBlindBox = intent.getBooleanExtra(EXTRA_FROM_BLIND_BOX, false)
        if (intent.getBooleanExtra(EXTRA_OPEN_PRESETS, false)) {
            main.postDelayed({ if (!isFinishing && !isDestroyed) showPresets() }, 420L)
        }
        blindBoxExitBack.isEnabled = fromBlindBox
        blindBoxSuggestedName = intent.getStringExtra(EXTRA_BLIND_BOX_TITLE)?.takeIf { it.isNotBlank() } ?: "盲盒预设"
        blindBoxSavePill = TextView(this).apply {
            text = "保存预设"
            textSize = 12f
            typeface = Style.medium
            setTextColor(0xfff5f3ee.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = org.photoall.film.ui.GlassKey.Background(resources.displayMetrics.density, 999f, shade = 0x66000000, lit = 0.25f)
            Style.pressable(this)
            visibility = if (fromBlindBox) View.VISIBLE else View.GONE
            setOnClickListener { promptSaveBlindBoxPreset() }
        }
        viewfinderFrame = ViewfinderFrame(this).apply {
            addView(viewfinder, FrameLayout.LayoutParams(-1, -1))
            addView(curtain, FrameLayout.LayoutParams(-1, -1)) // under the corner mask
            addView(shotFx, FrameLayout.LayoutParams(-1, -1)) // the style's flash of a shot, over the curtain
            addView(this@CameraActivity.overlay, FrameLayout.LayoutParams(-1, -1)) // not View.overlay
            addView(lensRow, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(10) })
            // the zoom dial: the top of a wide circle over the picture's lower part
            addView(zoomBar, FrameLayout.LayoutParams(-1, dp(ZoomBar.MAX_R + ZoomBar.READOUT.toInt()), Gravity.BOTTOM))
            addView(facingButton, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.BOTTOM or Gravity.END).apply {
                bottomMargin = dp(12); marginEnd = dp(12)
            })
            addView(blindBoxSavePill, FrameLayout.LayoutParams(-2, dp(32), Gravity.BOTTOM or Gravity.START).apply {
                bottomMargin = dp(12); marginStart = dp(12)
            })
            addView(pickerPanel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            // landscape manual focus: along the right edge, below the histogram
            // its top clears the histogram (10 dp down, 56 dp tall), it runs to the bottom
            addView(focusRail, FrameLayout.LayoutParams(dp(120), -1, Gravity.END).apply {
                topMargin = dp(76); bottomMargin = dp(10); marginEnd = dp(6)
            })
            // the rotate offer: a quarter of glass in the picture's lower left corner
            addView(rotateButton, FrameLayout.LayoutParams(dp(96), dp(96), Gravity.BOTTOM or Gravity.START))
        }
        attachLayout()
        startOrientationWatch()
        sweepLeftovers()
        // adb: `am start ... --ei orientation 0` opens straight in landscape (layout checks).
        if (intent.hasExtra("orientation")) chosenOrientation = intent.getIntExtra("orientation", 1)
        savedInstanceState?.let { chosenOrientation = it.getInt("orientation", chosenOrientation) }
        if (chosenOrientation != ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) requestedOrientation = chosenOrientation

        store.onChange { key -> onSettingChanged(key) }
        updateLabels()
        // the last launch ended badly: offer its report to send (nothing is sent by itself)
        // The last run ended badly: its report first, before the GPU engine and the camera
        // start (a phone that crashes in either would never show it otherwise), and with safe
        // settings already applied when the crashes repeat. The heavy start waits for the report.
        val report = org.photoall.film.CrashReport.pending(this)
        org.photoall.film.CrashReport.onRecovered = { thread, _ -> onThreadRecovered(thread) }
        if (report != null) showCrashReport(report) { startEngineAndCamera() } else startEngineAndCamera()
    }

    internal var heavyStarted = false

    /** The GPU engine and the camera: what may crash on a phone we have not met. */
    internal fun startEngineAndCamera() {
        if (heavyStarted || isFinishing || isDestroyed) return
        heavyStarted = true
        status.text = "正在启动胶片引擎…"
        // the system was updated: what was learnt about this phone was cleared (PhotoAllApp)
        getSharedPreferences("camera_quirks", MODE_PRIVATE).let { q ->
            if (q.getBoolean("quirks_reset_notice", false)) {
                q.edit().remove("quirks_reset_notice").apply()
                val text = "系统已更新，之前为这台手机做的兼容降级已全部重置，会重新检测；再遇到问题仍会自动处理并提示"
                android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()
                org.photoall.film.CrashReport.event(text)
            }
        }
        engineThread.later {
            try {
                val created = FilmEngine.create(assets)
                if (isDestroyed) {
                    runCatching { created.close() }
                    return@later
                }
                engine = created
                val notice = FilmEngine.notice(this)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    status.text = "GPU：${engine?.deviceName}"
                    notice?.let { degraded(it) }
                }
                main.removeCallbacks(rebake)
                bakeLut()
            } catch (e: Throwable) {
                engineUnavailable = true
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    degraded("胶片引擎无法启动（${e.message}），已自动改拍原图 JPEG")
                    if (rawCapture && !isFinishing) bindCamera()
                }
            }
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) bindCamera()
        else permission.launch(Manifest.permission.CAMERA)
    }

    /**
     * Portrait (the design's 取景 board): the top bar, the 3:4 viewfinder, then the lens
     * chips, the film card with the EV button, and the thumbnail / shutter / settings row
     * in the thumb's reach. Landscape: viewfinder | scrolling column of the same controls
     * (top bar first) | shutter rail. The views are built once and re-parented.
     */
    internal fun attachLayout() {
        flashDock?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        flashDock = null
        flashBack.isEnabled = false
        overlay.readoutAlpha = 1f
        overlay.histogramAlpha = 1f
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        keysMove?.cancel(); keysMove = null; keysRow = null
        fillTopBar(landscape)
        fillControls(landscape)
        if (provider != null) buildZoomButtons() // lens button widths follow the orientation
        if (eyepiece) restoreEyeHidden()
        (controls.parent as? android.view.ViewGroup)?.removeView(controls)
        (topBar.parent as? android.view.ViewGroup)?.removeView(topBar)
        viewfinderFrame.landscape = landscape
        // The live viewfinder never leaves the stage (taking a GL surface out of the window
        // ends it, and the camera with it); each layout holds an empty slot of its shape,
        // and the stage lays the viewfinder over the slot.
        if (!::stage.isInitialized) {
            stage = Stage()
            setContentView(stage)
        }
        val slot = ViewfinderFrame(this).also { it.landscape = landscape }
        val finderHost = FrameLayout(this).apply {
            // portrait: right under the top bar (spare height goes below, toward the controls)
            addView(slot, FrameLayout.LayoutParams(-2, -2,
                if (landscape) Gravity.CENTER else Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        for (v in listOf(thumbnail, shutter, quickButton)) (v.parent as? android.view.ViewGroup)?.removeView(v)
        styleForBody(landscape)
        frameCount.setTextColor(if (landscape) 0xfff2f0ea.toInt() else Style.TEXT)
        frameCount.textSize = if (landscape) 16f else 20f
        frameNote.setTextColor(if (landscape) 0xffb4ada3.toInt() else Style.TEXT_2)
        status.setTextColor(if (landscape) 0xffd8d4cc.toInt() else Style.TEXT_2)
        modeLabel.setTextColor(if (landscape) 0xffb4ada3.toInt() else Style.TEXT_2)
        val skinned = org.photoall.film.ui.Skin.active
        overlay.frameAround = if (landscape) org.photoall.film.ui.Toy.SOCKET else Style.BG
        if (skinned) frameCount.typeface = org.photoall.film.ui.Skin.figures()
        var lifted: View? = null
        stage.show(slot, LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(Style.BG)
            if (skinned && !landscape) background = org.photoall.film.ui.Skin.Backdrop(resources.displayMetrics.density, false)
            if (landscape) {
                // the phone as a toy camera: the viewfinder sunk in the middle, controls either side
                background = if (skinned) org.photoall.film.ui.Skin.Backdrop(resources.displayMetrics.density, true)
                    else org.photoall.film.ui.ToyBackground(resources.displayMetrics.density)
                clipChildren = false
                val body = filmBodyActive()
                if (body) syncFilmBody()
                val side = if (body) bodyColumnWidth() else dp(158)
                addView(FitColumn(this@CameraActivity, if (body) filmSide(left = true) else toySide(left = true)), LinearLayout.LayoutParams(side, -1))
                // the well wraps the picture exactly (no bands either side); the space left over
                // is body, not black
                finderHost.removeView(slot)
                finderHost.clipChildren = false
                finderHost.addView(FrameLayout(this@CameraActivity).apply {
                    background = org.photoall.film.ui.Well(resources.displayMetrics.density, 22f)
                    setPadding(dp(Space.XS), dp(Space.XS), dp(Space.XS), dp(Space.XS))
                    addView(slot, FrameLayout.LayoutParams(-2, -2))
                }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                addView(finderHost, LinearLayout.LayoutParams(0, -1, 1f).apply { topMargin = dp(8); bottomMargin = dp(8) })
                addView(FitColumn(this@CameraActivity, if (body) filmSide(left = false) else toySide(left = false)), LinearLayout.LayoutParams(side, -1))
            } else {
                addView(topBar, LinearLayout.LayoutParams(-1, dp(52)))
                // viewfinder and controls together under the top bar; spare height goes
                // below them, toward the shutter
                finderHost.removeView(slot)
                val shutterRow = gridRow(
                    cell(thumbnail, 1f, dp(52)),
                    cell(shutter, 1f, dp(80)),
                    cell(quickButton, 1f, dp(52)),
                    height = dp(88),
                ).apply { setPadding(dp(Space.XL), 0, dp(Space.XL), dp(Space.XS)) }
                // the shutter's ring is never cut by a narrow cell (a large display size leaves a
                // third of the width under its 80 dp)
                shutterRow.clipChildren = false
                for (i in 0 until shutterRow.childCount) (shutterRow.getChildAt(i) as? android.view.ViewGroup)?.apply { clipChildren = false; clipToPadding = false }
                val high = shutterHigh()
                if (high) {
                    // inside the controls, which keep their own margins: no second pair
                    shutterRow.setPadding(0, 0, 0, dp(Space.XS))
                    controls.clipChildren = false
                    // the shutter, the album and the settings where the exposure bar was (in
                    // reach of a thumb); the exposure bar at the foot of the screen
                    // no animation: a row removed with one keeps its parent until it ends
                    val transition = controls.layoutTransition
                    controls.layoutTransition = null
                    val at = controls.indexOfChild(dialRow).takeIf { it >= 0 } ?: controls.childCount
                    for (v in listOf(dialRow, manualRow)) controls.removeView(v)
                    controls.addView(shutterRow, at.coerceAtMost(controls.childCount), LinearLayout.LayoutParams(-1, dp(96)).apply { topMargin = dp(4) })
                    controls.layoutTransition = transition
                }
                addView(FinderColumn(this@CameraActivity, slot, controls).apply {
                    room = { dialRoom(it) }
                }, LinearLayout.LayoutParams(-1, 0, 1f))
                if (high) addView(LinearLayout(this@CameraActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(Space.L), 0, dp(Space.L), dp(Space.S))
                    addView(dialRow, LinearLayout.LayoutParams(-1, -2))
                    addView(manualRow, LinearLayout.LayoutParams(-1, -2))
                })
                else {
                    clipChildren = false // the keys grow past their row
                    addView(shutterRow)
                    if (!shortScreen()) shutterRow.apply {
                        clipToPadding = false
                        setPadding(paddingLeft, dp(KEYS_REACH), paddingRight, paddingBottom)
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = -dp(KEYS_REACH) }
                    }
                    lifted = shutterRow
                }
                keysRow = shutterRow.takeIf { !high && !shortScreen() }
                placeKeys(animate = false)
            }
            setOnApplyWindowInsetsListener { view, insets ->
                // Keep clear of the navigation bar and the camera cutout; the status bar is hidden.
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                if (landscape) view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                else {
                    // Portrait: the top bar uses the band beside the camera hole instead of
                    // sitting under it; only a wide notch in the middle pushes it down.
                    val top = topBarClearance(insets)
                    view.setPadding(bars.left, top, bars.right, bars.bottom)
                    // the shutter up from the foot of the screen, into the thumb's reach: more where
                    // only a gesture bar lies under it; a short screen keeps the room for the picture
                    lifted?.let { row ->
                        val lift = if (shortScreen()) dp(Space.S) else (dp(68) - bars.bottom).coerceIn(dp(28), dp(44))
                        if (row.paddingBottom != lift) row.setPadding(row.paddingLeft, row.paddingTop, row.paddingRight, lift)
                    }
                }
                insets
            }
        })
        // 拍摄录屏 follows the screen's new shape
        windowManager.currentWindowMetrics.bounds.let {
            org.photoall.film.reel.Reel.screenChanged(it.width(), it.height(), resources.displayMetrics.densityDpi)
        }
        // the film body starts at the wall until a roll is loaded
        if (filmBodyActive()) { if (!bodyPrefs.getBoolean("loaded", false)) showFilmWall() } else hideFilmWall()
        updateFocusControls() // portrait shows the focus row, landscape the rail
        hideStatusBar()
    }

    // ----- landscape: the toy camera body ---------------------------------------------------------

    /**
     * Left hand: settings and flash, A/M and the HDR switch, the exposure roller, the album
     * and the settings sheet. Right hand: the frame counter and lens flip, the lens well,
     * the shutter, the look roller.
     */
    internal fun toySide(left: Boolean): View {
        val density = resources.displayMetrics.density
        fun detach(vararg v: View) = v.forEach { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        fun caption(text: String) = TextView(this).apply {
            this.text = text
            textSize = 9.5f
            letterSpacing = 0.06f
            setTextColor(Toy.INK2)
            maxLines = 1
        }
        /** A key sitting in its socket: the socket a little larger, the key free to sink into it. */
        fun socket(v: View, key: Int, radiusDp: Float = -1f): View {
            detach(v)
            return FrameLayout(this).apply {
                clipChildren = false
                clipToPadding = false
                background = org.photoall.film.ui.Well(density, radiusDp)
                addView(v, FrameLayout.LayoutParams(key, key, Gravity.CENTER))
            }
        }
        fun row(vararg views: View) = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            views.forEachIndexed { i, v ->
                val lp = v.layoutParams as? LinearLayout.LayoutParams
                addView(v, (lp ?: LinearLayout.LayoutParams(-2, -2)).apply { if (i > 0) marginStart = dp(10) })
            }
        }
        val keySize = dp(50)
        val sock = dp(58)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(Space.M), dp(Space.S), dp(Space.M), dp(Space.S))
        }
        if (left) {
            detach(exposureReadout, exposureRoller, isoWheel, shutterWheel)
            val settings = socket(settingsIcon, keySize).apply { layoutParams = LinearLayout.LayoutParams(sock, sock) }
            val flash = socket(flashIcon, keySize).apply { layoutParams = LinearLayout.LayoutParams(sock, sock) }
            val am = socket(amPill, keySize).apply { layoutParams = LinearLayout.LayoutParams(sock, sock) }
            val album = socket(thumbnail, keySize, 16f).apply { layoutParams = LinearLayout.LayoutParams(sock, sock) }
            val sheet = socket(quickButton, keySize).apply { layoutParams = LinearLayout.LayoutParams(sock, sock) }
            col.addView(row(settings, flash))
            (studioEntry.parent as? android.view.ViewGroup)?.removeView(studioEntry)
            col.addView(studioEntry, LinearLayout.LayoutParams(dp(126), keySize).apply { topMargin = dp(8); gravity = Gravity.START })
            (recButton.parent as? android.view.ViewGroup)?.removeView(recButton)
            col.addView(recButton, LinearLayout.LayoutParams(-1, dp(30)).apply { topMargin = dp(8) })
            col.addView(row(am), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
            col.addView(caption("A / M"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            // auto: the exposure roller; manual: ISO and shutter wheels side by side, in the same place
            val auto = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                addView(exposureReadout, LinearLayout.LayoutParams(-1, -2))
                addView(exposureRoller, LinearLayout.LayoutParams(-1, dp(62)).apply { topMargin = dp(3) })
                addView(caption("曝光 · 长按切 A/M"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            }
            // the value is read off the wheel at its index mark: no figures above it
            fun wheelColumn(wheel: View, name: String) = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                clipChildren = false
                addView(wheel, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(caption(name).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            }
            val manual = LinearLayout(this).apply {
                clipChildren = false
                addView(wheelColumn(isoWheel, "ISO"), LinearLayout.LayoutParams(0, -1, 1f))
                addView(wheelColumn(shutterWheel, "快门 S"), LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(6) })
            }
            val block = FrameLayout(this).apply {
                clipChildren = false
                addView(auto, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
                addView(manual, FrameLayout.LayoutParams(-1, -1).apply { marginStart = -dp(6); marginEnd = -dp(6) })
            }
            exposureBlock = auto
            manualBlock = manual
            blocksManual = null
            col.addView(block, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(4) })
            col.addView(row(album, sheet), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
            syncExposureBlocks(animate = false)
        } else {
            detach(counterReadout, lensWell, lookReadout, lookRoller, lookCaption)
            lookCaption.textSize = 9.5f
            lookCaption.letterSpacing = 0.06f
            lookCaption.setTextColor(Toy.INK2)
            lookCaption.maxLines = 1
            val flip = socket(facingButton, dp(38)).apply { layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)) }
            col.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                addView(counterReadout, LinearLayout.LayoutParams(0, -2, 1f))
                addView(flip)
            })
            col.addView(caption("焦距"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            col.addView(lensWell, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(3) })
            // the shutter: a matte white disc in a dark ring
            col.addView(FrameLayout(this).apply {
                clipChildren = false
                addView(socket(shutter, dp(96)), FrameLayout.LayoutParams(dp(106), dp(106), Gravity.CENTER))
            }, LinearLayout.LayoutParams(-1, dp(114)).apply { topMargin = dp(8) })
            col.addView(lookReadout, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            col.addView(lookRoller, LinearLayout.LayoutParams(-1, dp(62)).apply { topMargin = dp(3) })
            col.addView(lookCaption, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }
        return col
    }

    /** The ground of a panel under the picture: the theme's surface; 圣诞: a pane whose edges melt into the snow. */
    private fun panel(ruler: Boolean = false): android.graphics.drawable.Drawable =
        if (org.photoall.film.ui.Skin.kind == org.photoall.film.ui.Skin.CHRISTMAS) org.photoall.film.ui.Christmas.Pane(resources.displayMetrics.density, ruler)
        else Style.surface(this, radiusDp = 14f)

    /** Raised keys, the chrome shutter and light ink on the body; the flat look in portrait. */
    internal fun styleForBody(body: Boolean) {
        val density = resources.displayMetrics.density
        for (v in listOf(settingsIcon, flashIcon, quickButton, amPill)) {
            v.background = if (body) SoftKey(density, depth = 5f) else when (v) {
                quickButton -> Style.surface(this, radiusDp = 26f)
                else -> Style.surface(this, fill = Color.TRANSPARENT, radiusDp = 24f)
            }
            if (body) Toy.press(v, 2.5f * density) else v.stateListAnimator = null
        }
        if (!body) Style.pressable(quickButton)
        // portrait: the front / back switch goes back onto the picture's lower right
        if (!body && facingButton.parent !== viewfinderFrame) {
            (facingButton.parent as? android.view.ViewGroup)?.removeView(facingButton)
            viewfinderFrame.addView(facingButton, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.BOTTOM or Gravity.END).apply {
                bottomMargin = dp(12); marginEnd = dp(12)
            })
        }
        facingButton.background = if (body) SoftKey(density, depth = 4f) else org.photoall.film.ui.GlassKey.Background(density)
        if (body) Toy.press(facingButton, 2 * density) else Style.pressable(facingButton)
        // its icon in the body's ink (dark on a light theme's keys), light on the picture in portrait
        facingButton.setImageDrawable(Icon(Icon.Kind.FLIP, if (body) Toy.INK else 0xfff2f0ea.toInt(), 1.8f))
        // icons sit a little higher on a raised key (its face is above its side)
        for (v in listOf(settingsIcon, flashIcon, quickButton))
            if (body) v.setPadding(dp(15), dp(14), dp(15), dp(16)) else v.setPadding(dp(13), dp(13), dp(13), dp(13))
        quickButton.setImageDrawable(Icon(Icon.Kind.GRID, if (body) Toy.INK else Style.TEXT))
        settingsIcon.setImageDrawable(Icon(Icon.Kind.TUNE, if (body) Toy.INK else Style.TEXT))
        shutter.background = if (body) SoftKey(density, depth = 7f,
            face = intArrayOf(0xfff6f5f2.toInt(), 0xffe4e3df.toInt(), 0xffc7c6c1.toInt())) else Style.shutter(this)
        if (body) Toy.press(shutter, 3 * density) else shutter.stateListAnimator = null
        // the thumbnail in its socket: inset a little, rounded like it
        thumbnail.background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Style.SURFACE); if (!body) setStroke(1, Style.HAIRLINE) }
        if (body) Toy.press(thumbnail, 2 * density) else thumbnail.stateListAnimator = null
        // in landscape the lens well replaces the lens buttons on the picture
        lensRow.visibility = if (body) View.GONE else View.VISIBLE
        // the status line rides on the picture's lower left in landscape
        (status.parent as? android.view.ViewGroup)?.removeView(status)
        status.background = null
        status.setPadding(0, 0, 0, 0)
        // landscape: the picture's corners follow the well's (the overlay masks the GL
        // surface; the frame's own children are clipped to the same shape)
        overlay.cornerRadius = if (body) dp(17).toFloat() else 0f
        overlay.cornerColor = Toy.SOCKET
        viewfinderFrame.outlineProvider = if (body) object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, dp(17).toFloat())
        } else android.view.ViewOutlineProvider.BACKGROUND
        viewfinderFrame.clipToOutline = body
        if (org.photoall.film.ui.Skin.active) {
            // the style's own shutter and keys, in both layouts
            val face = org.photoall.film.ui.Skin.Shutter(density)
            shutter.background = face
            shotFx.onFire = { face.shotAt = org.photoall.film.ui.Skin.time; org.photoall.film.ui.Christmas.shotAt = face.shotAt }
            for (v in listOf(settingsIcon, flashIcon, quickButton, amPill)) v.background = org.photoall.film.ui.Skin.Key(density)
            val ink = Style.TEXT
            // on the picture (portrait): clear glass, its icon light; in the body: the style's key
            if (facingButton.parent === viewfinderFrame) {
                facingButton.background = org.photoall.film.ui.GlassKey.Background(density)
                facingButton.setImageDrawable(Icon(Icon.Kind.FLIP, 0xfff2f0ea.toInt(), 1.8f))
            } else {
                facingButton.background = org.photoall.film.ui.Skin.Key(density)
                facingButton.setImageDrawable(Icon(Icon.Kind.FLIP, ink, 1.8f))
            }
            quickButton.setImageDrawable(Icon(Icon.Kind.GRID, ink))
            settingsIcon.setImageDrawable(Icon(Icon.Kind.TUNE, ink))
            // 经典: the keys and the shutter's well on QWEA0's liquid glass (Android 13+; else
            // the drawn glass above stays)
            if (org.photoall.film.ui.Skin.kind == org.photoall.film.ui.Skin.CAMERA) main.post {
                // once the new layout is on the screen: laid out again (turned to landscape and
                // back), the keys were still off the window here and the glass could not find
                // its ground, so they came back plain
                for (v in listOf(settingsIcon, flashIcon, quickButton, amPill)) org.photoall.film.ui.LiquidKeys.wrap(v)
                // over the picture the library can't see the camera's frames (a black disc): there
                // the flip key keeps the drawn glass
                if (facingButton.parent !== viewfinderFrame) org.photoall.film.ui.LiquidKeys.wrap(facingButton)
                face.bare = org.photoall.film.ui.LiquidKeys.wrap(shutter)
                if (face.bare) shutter.background = face
            }
        }
    }

    internal fun toggleManual() {
        haptics.play(Haptics.Event.LOCKED)
        if (store.flag(Settings.MANUAL)) leaveManual() else enterManual()
    }

    /** The look roller: one step through films, papers or LUTs (the card's category). */
    internal fun stepLook(step: Int) {
        val now = lookIndex(lookPage)
        val looks = when (lookPage) {
            0 -> (0..FilmEngine.filmStocks.size + legendaryFilms().size).toList()
            1 -> (0..FilmEngine.papers.size).toList()
            else -> listOf(0) + LutLibrary.listed(this, now)
        }
        val next = looks.getOrNull(looks.indexOf(now) + step) ?: run { haptics.play(Haptics.Event.LIMIT); return }
        haptics.play(Haptics.Event.TICK)
        applyPick(lookPage, next)
        // the open picker turns with the wheel, as the wheel turns with the picker
        if (pickerOpen) { val at = positionOf(next); picker.follow(at); markPickerGroup(at) }
    }

    /** Darkroom Archive legendary stocks (ephemeral negative IDs). */
    internal fun legendaryFilms(): List<org.photoall.film.settings.FilmLab.Film> {
        org.photoall.film.archive.ArchiveCatalog.ensureLabelsRegistered()
        return org.photoall.film.archive.ArchiveCatalog.legendaryDossiers.mapNotNull {
            org.photoall.film.archive.ArchiveCatalog.legendaryFilmFor(it)
        }
    }

    internal fun lookIndex(page: Int) = when (page) {
        0 -> org.photoall.film.settings.FilmLab.active(store)?.let { a ->
                val stockEnd = FilmEngine.filmStocks.size
                val legs = legendaryFilms()
                if (a.id < 0) {
                    legs.indexOfFirst { it.id == a.id }.takeIf { it >= 0 }?.let { stockEnd + 1 + it }
                } else null
            } ?: if (store.flag(Settings.FILM_ON)) store["film"].toInt() + 1 else 0
        1 -> if (store.flag(Settings.PRINT_ON)) store["paper"].toInt() + 1 else 0
        else -> if (store.flag(Settings.LUT_ON)) chosenLut() else 0
    }

    /**
     * Manual exposure starts from what the meter reads now, so nothing jumps when it begins.
     */
    internal fun enterManual() {
        if (store.flag(Settings.MANUAL)) return
        exposure?.live?.let { live ->
            val iso = (3 * ln(live.iso / 100.0) / ln(2.0)).roundToInt().coerceIn(0, 18)
            val shutter = (3 * ln(live.timeNs / 1e9 * 8000) / ln(2.0)).roundToInt().coerceIn(0, 39)
            store[Settings.ISO] = iso.toFloat()
            store[Settings.SHUTTER] = shutter.toFloat()
        }
        store[Settings.MANUAL] = 1f
    }

    internal fun leaveManual() {
        if (store.flag(Settings.MANUAL)) store[Settings.MANUAL] = 0f
    }

    /** The body's readouts, switch and A/M key follow the settings. */
    internal fun showBody(manual: Boolean, hdrOn: Boolean) {
        amPill.text = if (manual) "M" else "A"
        amPill.setTextColor(if (manual) Toy.AMBER else Toy.INK)
        amPill.contentDescription = if (manual) "手动曝光（点按回到自动）" else "自动曝光（点按切到手动）"
        syncExposureBlocks()
        exposureReadout.swapText(if (manual) {
            if (manualKey == Settings.ISO) "ISO ${Settings.iso(store[Settings.ISO])}" else Settings.shutterLabel(store[Settings.SHUTTER])
        } else if (evStops == 0.0) "EV ±0.0" else "EV %+.1f".format(evStops))
        val name = when (lookPage) {
            0 -> if (store.flag(Settings.FILM_ON)) CanisterView.displayName(shownFilm()) else "直出"
            1 -> if (store.flag(Settings.PRINT_ON)) paperName(FilmEngine.papers[store["paper"].toInt().coerceIn(0, FilmEngine.papers.lastIndex)]) else "直接扫描"
            else -> if (store.flag(Settings.LUT_ON) && chosenLut() != 0) LutLibrary.name(chosenLut()) else "无 LUT"
        }
        lookReadout.swapText(name)
        lookCaption.text = "${lookNames[lookPage]} · 点按换类"
        counterReadout.swapText("${rollFrame() + 1}/${rollLength()}")
    }

    // ----- the look card and its picker -------------------------------------------------------

    internal val lookNames = listOf("胶卷", "相纸", "LUT")

    /** The strip's how-to line: shown as the strip opens or changes page, gone after four seconds. */
    internal val fadePickerHint = Runnable {
        pickerTitle.animate().alpha(0f).setStartDelay(0).setDuration(600)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    /** The films page's family for Darkroom Archive legendary stocks. */
    internal val LEGENDARY = "传奇"

    /** The LUT page's order: picker position -> LUT index (null on the other pages: the same). */
    internal var pickerLut: IntArray? = null

    /** How many kept LUTs lead the LUT page (after 无 LUT). */
    internal var pickerKept = 0

    /** An icon in a 48dp touch target, with a ripple. */
    /** The way into the studio, beside the flash key (StudioEntry). */
    internal lateinit var studioEntry: org.photoall.film.ui.StudioEntry

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val before = seenConfig
        seenConfig = android.content.res.Configuration(newConfig)
        if (before != null && lookChanged(before, newConfig)) {
            if (capturing) recreatePending = true else recreate()
            return
        }
        val isLand = newConfig.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        heldTurn = if (isLand) 0 else if (orientationHeld >= 0 && orientationHeld != 90 && orientationHeld != 270) orientationHeld else 0
        val generation = viewfinder.surfaceGeneration
        attachLayout()
        applyTurn(animate = false)
        coach?.event("turn")
        // The viewfinder kept its surface and the camera keeps running: only the turn from
        // sensor to screen (preview, stills, metering) changes.
        applyDisplayRotation()
        if (turning) turnIn()
        // should the GL surface have been made anew on the way, the camera needs it handed over
        main.postDelayed({ if (viewfinder.surfaceGeneration != generation) bindCamera() }, 400)
    }

    /** The screen turned: the running camera's pictures turn with it, without a rebind. */
    internal fun applyDisplayRotation() {
        val rotation = viewfinder.display?.rotation ?: android.view.Surface.ROTATION_0
        zsl?.let { session ->
            val r = zslRotation(session.characteristics)
            viewfinder.setDirectRotation(r)
            exposure?.sensorRotation = r
            return
        }
        previewCase?.targetRotation = rotation
        capture?.targetRotation = shotDegrees() / 90
        analysisCase?.targetRotation = rotation
        camera?.let { exposure?.sensorRotation = it.cameraInfo.getSensorRotationDegrees(rotation) }
    }

    // ----- orientation: the layout only turns when asked ----------------------

    /** How far the phone is turned (device degrees: 0, 90, 270) while 自动横屏 keeps the screen upright. */
    internal var heldTurn = 0

    /** The snapped device orientation last acted on (-1: act on the next reading). */
    internal var orientationHeld = -1

    /** The tour waits for the phone to be turned: the rotate offer stays out. */
    internal var coachTurn = false

    internal var turnStill: android.graphics.Bitmap? = null

    internal var turnFrom: android.graphics.Rect? = null

    internal var turnFromRotation = 0

    internal var turnFromScreen = android.graphics.Point()

    internal var turnFromCorner = 0f

    // ----- the tour -----------------------------------------------------------------------

    internal var coach: org.photoall.film.ui.Coach? = null

    internal var coachPage = -1

    /** The tour's flash step is showing: the modes may be picked, the light never comes on. */
    internal var coachFlashDemo = false

    internal var coachLutWas: Pair<Float, Float>? = null

    // adb: `am start ... --ei turn 0|1` switches the layout the animated way (no phone to turn).
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // adb, debug builds only: `--es crashtest main|thread` throws there (the recovery's test)
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
            when (intent.getStringExtra("crashtest")) {
                "main" -> main.post { throw IllegalStateException("crash test: main thread") }
                "thread" -> Thread({ throw IllegalStateException("crash test: background thread") }, "crash-test").start()
                "report" -> org.photoall.film.CrashReport.latestNative(this)?.let { showCrashReport(it) }
            }
        if (intent.getBooleanExtra(EXTRA_OPEN_PRESETS, false)) {
            main.postDelayed({ if (!isFinishing && !isDestroyed) showPresets() }, 420L)
        }
        // adb: `--ez coach true` starts the tour again
        if (intent.getBooleanExtra("coach", false)) main.postDelayed({ startCoach() }, 600)
        // adb: `--ez hint true` shows the rotate offer (no phone to turn)
        if (intent.getBooleanExtra("hint", false)) main.postDelayed({
            offeredOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            rotateButton.label = "横屏"
            rotateButton.toLandscape = true
            rotateButton.contentRotation = 0f
            rotateButton.appear(3000)
            main.removeCallbacks(hideRotate)
            main.postDelayed(hideRotate, 3000)
        }, 400)
        if (intent.hasExtra("turn")) {
            val to = intent.getIntExtra("turn", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            main.postDelayed({ rotateTo(to) }, 400) // once resumed again, as from a tap
        }
    }

    internal var shownFlash = -1

    /** A control whose state just changed gives a small spring (the flash bolt also tilts). */
    internal fun pop(v: View, tilt: Boolean = false) {
        if (!v.isAttachedToWindow) return
        v.animate().cancel()
        v.scaleX = 0.72f; v.scaleY = 0.72f
        if (tilt) v.rotation = -24f
        v.animate().scaleX(1f).scaleY(1f).rotation(0f).setStartDelay(0).setDuration(320)
            .setInterpolator(android.view.animation.OvershootInterpolator(2.4f)).start()
    }

    internal var turning = false

    internal var turnStarted = 0L

    internal val curtain by lazy { org.photoall.film.ui.ShutterCurtain(this) }

    internal val turnStuck = Runnable { if (turning) { applyDisplayRotation(); turnIn() } }

    internal lateinit var stage: Stage

    internal var previewCase: Preview? = null

    internal var analysisCase: ImageAnalysis? = null

    /**
     * The new layout: its viewfinder shows as an empty slot; the frosted still, kept the
     * right way up for the world, flies from where the picture was on the glass into it,
     * then clears to the live picture. The controls come in from the edges.
     */
    internal fun turnIn() {
        main.removeCallbacks(turnStuck)
        val root = stage.body as? android.view.ViewGroup
        root?.let { turnParts(it, out = false, start = false) }
        val finder = viewfinderFrame
        val cornerTo = overlay.cornerRadius
        val from = turnFrom
        val fromRotation = turnFromRotation
        val fromScreen = turnFromScreen
        val still = turnStill
        turnStill = null
        // the new viewfinder: an empty slot until the still lands
        overlay.frost = null
        overlay.frostAlpha = 1f
        var landed: android.graphics.Bitmap? = null
        stage.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                stage.viewTreeObserver.removeOnPreDrawListener(this)
                val at = IntArray(2)
                finder.getLocationOnScreen(at)
                val toRotation = finder.display?.rotation ?: android.view.Surface.ROTATION_0
                if (from == null || still == null || finder.width == 0 || finder.height == 0) return true
                val m = mapAcrossTurn(from, fromRotation, toRotation, fromScreen)
                // upright for the world in the new screen's coordinates
                val turned = rotateStill(still, -90f * ((toRotation - fromRotation + 4) % 4))
                landed = turned
                val ghost = android.widget.ImageView(this@CameraActivity).apply {
                    setImageBitmap(turned)
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                }
                var radius = turnFromCorner
                ghost.outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) =
                        outline.setRoundRect(0, 0, view.width, view.height, radius)
                }
                stage.ghost = ghost
                ghost.measure(View.MeasureSpec.makeMeasureSpec(finder.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(finder.height, View.MeasureSpec.EXACTLY))
                ghost.layout(finder.left, finder.top, finder.right, finder.bottom)
                ghost.pivotX = 0f; ghost.pivotY = 0f
                ghost.translationX = m.left - at[0]
                ghost.translationY = m.top - at[1]
                ghost.scaleX = m.width() / finder.width
                ghost.scaleY = m.height() / finder.height
                ghost.tag = android.animation.ValueAnimator.ofFloat(turnFromCorner, cornerTo).apply {
                    addUpdateListener { radius = it.animatedValue as Float; ghost.invalidateOutline() }
                }
                return true
            }
        })
        whenSmooth {
            root?.let { turnParts(it, out = false, start = true) }
            val ghost = stage.ghost
            fun clear() {
                // the still has landed: it becomes the frost on the live picture, which clears
                landed?.let { overlay.frost = it }
                overlay.frostAlpha = 1f
                stage.ghost = null
                android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
                    duration = 300
                    startDelay = 40
                    interpolator = android.view.animation.DecelerateInterpolator()
                    addUpdateListener { overlay.frostAlpha = it.animatedValue as Float }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            overlay.frost = null
                            overlay.frostAlpha = 0f
                            turning = false
                        }
                    })
                }.start()
            }
            if (ghost == null) { clear(); return@whenSmooth }
            (ghost.tag as? android.animation.ValueAnimator)?.apply { duration = TURN_IN + 160 }?.start()
            ghost.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(0).setDuration(TURN_IN + 160)
                .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f))
                .withEndAction { clear() }.start()
        }
    }

    /**
     * The activity's content: the layout of the moment, and over its empty viewfinder slot
     * the one live viewfinder, which stays put in the window through every relayout.
     */
    internal inner class Stage : android.view.ViewGroup(this@CameraActivity) {
        var body: View? = null
            private set
        private var slot: View? = null
        /** The frosted still in flight during a turn, drawn above everything. */
        var ghost: View? = null
            set(value) {
                field?.let { removeView(it) }
                field = value
                value?.let { addView(it) }
            }

        init {
            clipChildren = false
            addView(viewfinderFrame)
        }

        fun show(slot: View, layout: View) {
            body?.let { removeView(it) }
            body = layout
            this.slot = slot
            addView(layout, 0)
            requestApplyInsets()
        }

        private fun exactly(size: Int) = View.MeasureSpec.makeMeasureSpec(maxOf(0, size), View.MeasureSpec.EXACTLY)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = View.MeasureSpec.getSize(widthMeasureSpec)
            val h = View.MeasureSpec.getSize(heightMeasureSpec)
            body?.measure(exactly(w), exactly(h))
            viewfinderFrame.measure(exactly(slot?.measuredWidth ?: 0), exactly(slot?.measuredHeight ?: 0))
            setMeasuredDimension(w, h)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            body?.layout(0, 0, width, height)
            val s = slot ?: return
            var x = 0
            var y = 0
            var v: View? = s
            while (v != null && v !== this) {
                val parent = v.parent as? View
                x += v.left - (parent?.scrollX ?: 0)
                y += v.top - (parent?.scrollY ?: 0)
                v = parent
            }
            if (viewfinderFrame.measuredWidth != s.width || viewfinderFrame.measuredHeight != s.height)
                viewfinderFrame.measure(exactly(s.width), exactly(s.height))
            viewfinderFrame.layout(x, y, x + s.width, y + s.height)
            ghost?.let {
                it.measure(exactly(s.width), exactly(s.height))
                it.layout(x, y, x + s.width, y + s.height)
            }
        }
    }

    /**
     * Runs [action] once two frames in a row arrive on time (the new layout is built on
     * this thread), and not before ~100 ms have passed; at most ~1 s from now.
     */
    internal fun whenSmooth(action: () -> Unit) {
        val choreographer = android.view.Choreographer.getInstance()
        val begun = System.nanoTime()
        choreographer.postFrameCallback(object : android.view.Choreographer.FrameCallback {
            var last = 0L
            var steady = 0
            override fun doFrame(now: Long) {
                steady = if (last != 0L && now - last < 34_000_000L) steady + 1 else 0
                last = now
                if ((steady >= 2 && now - begun > 100_000_000L) || now - begun > 1_000_000_000L) action()
                else choreographer.postFrameCallback(this)
            }
        })
    }

    /**
     * The edge parts of the layout (portrait: top bar above, shutter row below; landscape:
     * the two hands of the body) move [out] toward their edges, or come in from them.
     */
    internal fun turnParts(root: android.view.ViewGroup, out: Boolean, start: Boolean = true) {
        val landscape = (root as? LinearLayout)?.orientation == LinearLayout.HORIZONTAL
        val d = dp(44).toFloat()
        val last = root.childCount - 1
        for (i in 0..last) {
            val v = root.getChildAt(i)
            val edge = when (i) { 0 -> -1f; last -> 1f; else -> 0f }
            if (edge == 0f) continue
            v.animate().cancel()
            val far = edge * d
            if (out) {
                v.animate().setStartDelay(0).setDuration(TURN_OUT).alpha(0f)
                    .translationX(if (landscape) far else 0f).translationY(if (landscape) 0f else far)
                    .setInterpolator(android.view.animation.AccelerateInterpolator()).start()
            } else if (!start) {
                v.alpha = 0f // waiting at the edge
                if (landscape) v.translationX = far else v.translationY = far
            } else {
                v.animate().setStartDelay(i * 50L).setDuration(TURN_IN + 80).alpha(1f)
                    .translationX(0f).translationY(0f)
                    .setInterpolator(android.view.animation.OvershootInterpolator(0.8f)).start()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideStatusBar() // dialogs and other screens may have shown it again
    }

    internal var lutSheet: Sheet? = null

    /** A .cube file picked: read and resampled off the main thread, then put in use. */
    /** A sound of one's own for the shutter, picked from the phone. */
    internal val pickShutterSound = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val why = ShutterSound.importCustom(this, uri)
        if (why != null) { android.widget.Toast.makeText(this, why, android.widget.Toast.LENGTH_LONG).show(); return@registerForActivityResult }
        ShutterSound.play(this, ShutterSound.Kind.CUSTOM)
        status.text = "快门声：${ShutterSound.customName(this) ?: "自定义"}"
        soundSheetRefresh?.invoke()
    }

    internal var soundSheetRefresh: (() -> Unit)? = null

    internal val importLut = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        fun displayName(uri: android.net.Uri): String = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull().orEmpty()
        val inputs = LutLibrary.Input.entries
        if (uris.size == 1) {
            val rawName = displayName(uris[0])
            if (!rawName.lowercase(Locale.ROOT).endsWith(".zip")) {
                val name = rawName.substringBeforeLast('.').ifBlank { "导入的 LUT" }
                val guessIdx = LutLibrary.Input.guess(name).ordinal
                org.photoall.film.settings.SettingsSheets.showChoiceSheet(
                    context = this,
                    title = "这个 LUT 的输入是？",
                    subtitle = "导入「$name」",
                    options = inputs.map { it.label },
                    selectedIndex = guessIdx,
                    onSelect = { which -> importLutAs(uris[0], name, inputs[which]) },
                )
                return@registerForActivityResult
            }
        }
        val title = if (uris.size == 1) "导入 LUT 压缩包" else "批量导入 ${uris.size} 个文件"
        val options = listOf("自动按文件名识别（推荐）") + inputs.map { it.label }
        org.photoall.film.settings.SettingsSheets.showChoiceSheet(
            context = this,
            title = title,
            subtitle = "支持多选 .cube 与 .zip 压缩包",
            options = options,
            selectedIndex = 0,
            onSelect = { which -> importLutsBatch(uris, if (which == 0) null else inputs[which - 1]) },
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("orientation", chosenOrientation)
    }

    internal var syncedLutVersion = -1

    override fun onResume() {
        presetsAfterScan()
        var needRebake = false
        if (LutLibrary.version != syncedLutVersion) {
            syncedLutVersion = LutLibrary.version
            LutLibrary.reloadMine(this)
            appliedLut = -1 to -1f
            if (lookPage == 2) fillPicker(animate = false)
            updateLabels()
            needRebake = true
        }
        if (eyepiece) startEyeMotion()
        runCatching { ShutterSound.prepare(this) }
        org.photoall.film.ui.CartridgeSprites.attach(this) // the 3D cartridges are drawn in this screen's window
        super.onResume()
        // back from a portrait-only screen: return to the layout the user had
        if (requestedOrientation != chosenOrientation) requestedOrientation = chosenOrientation
        viewfinder.onResume()
        applyFinderTone()
        // 拍摄录屏 stopping by itself (the system, an encoder that can't do 2K): say why
        org.photoall.film.reel.Reel.listener = { st ->
            syncRecButton()
            if (!st.running && st.detail.isNotEmpty()) status.text = st.detail
        }
        syncRecButton()
        orientationHeld = -1
        if (orientationListener.canDetectOrientation()) orientationListener.enable()
        loadLatestThumbnail()
        // the first time, the tour (once the camera may run and the layout has settled)
        if (coach == null && !getSharedPreferences("coach", MODE_PRIVATE).getBoolean("camera", false) &&
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            main.postDelayed({ if (coach == null && !isFinishing && hasWindowFocus() &&
                !getSharedPreferences("coach", MODE_PRIVATE).getBoolean("camera", false)) startCoach() }, 900)
        // The zero-lag session closed with the screen: open it again (the settings
        // screen too may have changed what it should be).
        val reopen = zslPaused
        zslPaused = false
        if (reopen && !settingsOpen) bindCamera()
        // the system's "remove animations": no ambient motion, no transitions
        org.photoall.film.ui.Skin.calm = android.provider.Settings.Global.getFloat(contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        runSkin(true)
        // after a change of theme: the old screen leaves in the new theme's manner
        org.photoall.film.ui.Skin.lastFrame?.let { old ->
            org.photoall.film.ui.Skin.lastFrame = null
            // the new viewfinder starts as the same frosted glass the old one left as
            overlay.frost = org.photoall.film.ui.Skin.lastFinder
            overlay.frostAlpha = 1f
            org.photoall.film.ui.Skin.lastFinder = null
            var revealed = false
            var framed = false
            fun clear() {
                if (!revealed || !framed) return
                android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
                    duration = 520
                    startDelay = 60
                    interpolator = android.view.animation.DecelerateInterpolator(1.4f)
                    addUpdateListener { overlay.frostAlpha = it.animatedValue as Float }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) { overlay.frost = null; overlay.frostAlpha = 0f }
                    })
                }.start()
            }
            viewfinder.onFrame = { main.postDelayed({ framed = true; clear() }, 120) }
            main.postDelayed({ if (!framed) { framed = true; clear() } }, 3000) // no camera: don't stay frosted
            val reveal = org.photoall.film.ui.ThemeReveal(this, old)
            addContentView(reveal, android.view.ViewGroup.LayoutParams(-1, -1))
            reveal.play {
                (reveal.parent as? android.view.ViewGroup)?.removeView(reveal)
                revealed = true
                clear()
            }
        }
        val christmasOver = themeShown.toInt() == org.photoall.film.ui.Christmas.THEME && !org.photoall.film.ui.Christmas.open
        if ((settingsOpen || christmasOver) && store[Settings.THEME] != themeShown) {
            // Every view was built in the old colours: build the screen again.
            settingsOpen = false
            captureForTheme { recreate() }
            return
        }
        if (settingsOpen) {
            // The settings screen wrote straight to storage; catch up with everything.
            settingsOpen = false
            applyFinderTone()
            if (reopen || bindKeys() != bindSnapshot) bindCamera() else applyCameraOptions()
            needRebake = true
            updateLabels()
        } else if (engine != null) {
            // Returning from 调参台 / 暗房志: they write via their own SettingsStore instances,
            // so always refresh format crop mask, roll counter, film card, and live preview LUT!
            applyFinderTone()
            updateLabels()
            needRebake = true
        }
        // Only post a single deduplicated rebake when engine is already created (cold start bakes once inside startEngineAndCamera).
        if (needRebake && engine != null) {
            main.removeCallbacks(rebake)
            main.post(rebake)
        }
    }

    override fun onPause() {
        closeFlashModes()
        if (eyepiece) {
            stopEyeMotion() // the gyroscope only while the screen is shown
            android.view.Choreographer.getInstance().removeFrameCallback(eyeFrame)
        }
        zsl?.let { old ->
            zsl = null
            zslPaused = true
            zslClosing = true
            var finished = false
            val done = Runnable {
                if (finished) return@Runnable
                finished = true
                zslClosing = false
                zslReleasedAt = SystemClock.uptimeMillis()
                if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) && zsl == null && camera == null) {
                    bindCamera()
                }
            }
            old.closeThen { main.post(done) }
            main.postDelayed(done, 1500)
        }
        org.photoall.film.reel.Reel.listener = null
        runSkin(false)
        orientationListener.disable()
        main.removeCallbacks(hideRotate)
        rotateButton.dismiss()
        viewfinder.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        org.photoall.film.reel.Reel.listener = null
        org.photoall.film.export.ExportQueue.cameraBusy = false
        previewCase?.surfaceProvider = null
        previewCase = null
        analysisCase?.clearAnalyzer()
        analysisCase = null
        runCatching { provider?.unbindAll() }
        provider = null
        camera = null
        capture = null
        zsl?.close(wait = false)
        zsl = null
        checkOpenedTask?.let { main.removeCallbacks(it) }; checkOpenedTask = null
        fatalRebindTask?.let { main.removeCallbacks(it) }; fatalRebindTask = null
        zslOpenCancel?.invoke(); zslOpenCancel = null
        org.photoall.film.ui.CartridgeSprites.detach(this)
        runCatching { getSystemService(android.hardware.camera2.CameraManager::class.java).unregisterAvailabilityCallback(availability) }
        if (org.photoall.film.CrashReport.onRecovered != null) org.photoall.film.CrashReport.onRecovered = null
        main.removeCallbacksAndMessages(null)
        analysisThread.shutdown()
        // Close Vulkan FilmEngine ON engineThread AFTER any already-queued finish() jobs complete.
        engineThread.execute {
            val eng = engine
            engine = null
            if (eng != null) runCatching { eng.close() }
        }
        engineThread.shutdown()
        super.onDestroy()
    }

    /** Settings that need the camera rebound rather than just new request options. */
    internal fun bindKeys() = listOf(store[Settings.RAW], store[Settings.SOFT_3A], if (zslWanted()) 1f else 0f)

    internal fun openSettings() {
        coach?.event("settings")
        settingsOpen = true
        bindSnapshot = bindKeys()
        org.photoall.film.ui.PageMotion.start(this, Intent(this, org.photoall.film.settings.SettingsActivity::class.java))
    }

    // ----- settings ---------------------------------------------------------

    internal fun onSettingChanged(key: String) {
        applyFinderTone()
        updateLabels()
        sheetRefresh?.invoke(key)
        when {
            key == Settings.RAW || key == Settings.SOFT_3A -> bindCamera()
            key == Settings.FLASH && zslWanted() != (zsl != null || zslPaused) -> bindCamera()
            key in exposureKeys -> applyCameraOptions()
            // the filter mode and the creative LUT change the look too
            key.startsWith("app.") &&
                key !in setOf(Settings.BALANCE, Settings.LUT, Settings.LUT_ON, Settings.LUT_STRENGTH,
                    Settings.FILM_ON, Settings.PRINT_ON) -> {}
            // the strength dial turning: the viewfinder follows as it turns, not after
            key == Settings.LUT_STRENGTH && lutDialDragging -> bakeSoon()
            else -> {
                if (key == "film" && (store.flag(Settings.FILM_ISO) || store[Settings.WHITE_BALANCE].toInt() == 1)) {
                    applyCameraOptions() // film-matched balance or film ISO
                }
                main.removeCallbacks(rebake)
                main.postDelayed(rebake, 120)
            }
        }
        // film on / off: RAW or the phone's own JPEG, the plain curve or the phone's own
        if (key == Settings.FILM_ON) {
            if (store.flag(Settings.RAW) && rawWanted() != rawCapture) bindCamera()
            else applyCameraOptions()
        }
        if (key.isEmpty()) { // reset all
            bindCamera()
            main.post(rebake)
        }
    }

    internal fun stepSetting(key: String, step: Int) {
        val setting = Settings.byKey.getValue(key) as org.photoall.film.settings.Setting.Choice
        val count = setting.options.size
        store[key] = ((store[key].toInt() + step + count) % count).toFloat()
    }

    /** The LUT picked in the selector, whether or not it is switched on. */
    internal fun chosenLut() = store[Settings.LUT].toInt().coerceIn(0, LutLibrary.count - 1)

    /** The creative LUT in effect (0 = none, also when switched off) and its strength. */
    internal fun currentLut() = (if (store.flag(Settings.LUT_ON)) chosenLut() else 0) to store[Settings.LUT_STRENGTH]

    // Engine thread: hand the engine this creative LUT unless it already has it.
    internal fun applyLut(lut: Pair<Int, Float>) {
        if (appliedLut == lut) return
        engine().setCreativeLut(LutLibrary.table(this, lut.first), LutLibrary.size, lut.second)
        appliedLut = lut
    }

    // Engine thread.
    internal fun bakeLut() {
        val engine = engine ?: return
        val start = System.nanoTime()
        val lut = try {
            applyLut(currentLut())
            engine.previewLut(store.filmParams())
        } catch (e: Throwable) {
            runOnUiThread { status.text = "预览失败：${e.message}" }
            return
        }
        lastLut = lut // the histogram reads the film's look; the viewfinder shows it when chosen
        runOnUiThread { applyFinderTone() }
        meter?.setLut(lut, 33)
        Log.i(TAG, "preview lut: %.1f ms".format((System.nanoTime() - start) / 1e6))
    }

    // ----- camera -----------------------------------------------------------

    /** Cameras of the current facing that apps can open. */
    internal fun lenses(provider: ProcessCameraProvider): List<CameraInfo> {
        val facing = if (front) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        return provider.availableCameraInfos.filter { it.lensFacing == facing }.sortedBy { equivalentMm(it) }
    }

    /**
     * Every real lens, as a magnification of the main camera. Phones like the Galaxy
     * S23 Ultra hide their 3x and 10x telephotos inside one logical camera that
     * switches lens by zoom ratio; their physical cameras give the real focal lengths.
     * Phones that expose each lens as its own camera are listed camera by camera.
     */
    internal fun lensOptions(provider: ProcessCameraProvider): List<LensOption> {
        val cameras = lenses(provider)
        val main = mainCamera(cameras) ?: return emptyList()
        val reference = equivalentMm(main).takeIf { it > 0f } ?: return emptyList()
        val options = mutableListOf<LensOption>()
        for (camera in cameras) {
            val physical = runCatching { camera.physicalCameraInfos }.getOrDefault(emptySet())
            val zoom = camera.zoomState.value
            if (physical.size > 1 && zoom != null) {
                // The logical camera's own focal length is its 1x lens.
                val base = equivalentMm(camera).takeIf { it > 0f } ?: continue
                val scale = base / reference
                for (lens in physical) {
                    val mm = equivalentMm(lens)
                    if (mm <= 0f) continue
                    val z = snapRatio(mm / base).coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio)
                    options += LensOption(camera, z, snapRatio(z * scale), runCatching { Camera2CameraInfo.from(lens).cameraId }.getOrNull())
                }
                options += LensOption(camera, 1f, snapRatio(scale))
            } else {
                val ratio = snapRatio(equivalentMm(camera) / reference)
                if (camera !== main && lensDeadIds().contains(Camera2CameraInfo.from(camera).cameraId)) {
                    // a lens this phone would not open: the same focal length by the main camera's zoom
                    val range = main.zoomState.value
                    val z = range?.let { ratio.coerceIn(it.minZoomRatio, it.maxZoomRatio) } ?: continue
                    if (Math.abs(z / ratio - 1f) < 0.1f) options += LensOption(main, z, ratio)
                } else options += LensOption(camera, 1f, ratio)
            }
        }
        // One button per magnification; prefer the logical camera (zooms smoothly between lenses).
        val unique = options.sortedBy { it.ratio }.fold(mutableListOf<LensOption>()) { acc, o ->
            val last = acc.lastOrNull()
            if (last != null && Math.abs(last.ratio / o.ratio - 1) < 0.08f) {
                val more = o.camera.physicalCameraInfosOrEmpty().size - last.camera.physicalCameraInfosOrEmpty().size
                // the logical camera first; on it, the main camera's own stop over a lens at the same ratio
                if (more > 0 || (more == 0 && o.camera === last.camera && o.physicalId == null && last.physicalId != null))
                    acc[acc.lastIndex] = o
            } else acc += o
            acc
        }
        // The usual stops up to the main camera's reach where no lens is listed: many phones keep
        // their telephoto out of the lists apps see, yet switch to it by zoom ratio.
        // Only when no telephoto is listed at all: a phone that lists its lenses keeps just them.
        val max = main.zoomState.value?.maxZoomRatio ?: 1f
        // lenses the system does not list but describes (LensProbe, asked once per system build):
        // their real focal lengths, by the main camera's zoom (JPEG; the phone picks the lens)
        if (!front) {
            val listedMm = unique.map { it.ratio * reference }
            val listedIds = cameras.flatMap { c -> listOf(Camera2CameraInfo.from(c).cameraId) +
                c.physicalCameraInfosOrEmpty().mapNotNull { runCatching { Camera2CameraInfo.from(it).cameraId }.getOrNull() } }.toSet()
            val hidden = runCatching { LensProbe.find(this, listedIds, listedMm, reference) }
                .onFailure { Log.w(TAG, "lens probe", it) }.getOrDefault(emptyList())
            val range = main.zoomState.value
            for (h in hidden) {
                val r = snapRatio(h.mm / reference)
                if (range == null || r < range.minZoomRatio * 0.95f || r > range.maxZoomRatio * 1.05f) continue
                if (unique.none { Math.abs(it.ratio / r - 1) < 0.1f })
                    unique += LensOption(main, r.coerceIn(range.minZoomRatio, range.maxZoomRatio), r)
            }
        }
        if (unique.none { it.ratio > 1.5f })
            for (r in listOf(2f, 3f, 5f, 10f))
                if (r <= max && unique.none { Math.abs(it.ratio / r - 1) < 0.15f }) unique += LensOption(main, r, r)
        unique.sortBy { it.ratio }
        return unique
    }

    internal fun CameraInfo.physicalCameraInfosOrEmpty(): Set<CameraInfo> =
        runCatching { physicalCameraInfos }.getOrDefault(emptySet())

    /** Snap to the magnifications phones print on their lenses (0.6x, 3x, 10x...). */
    internal fun snapRatio(r: Float): Float {
        val nice = floatArrayOf(0.5f, 0.6f, 0.7f, 1f, 1.5f, 2f, 2.5f, 3f, 3.5f, 4f, 5f, 6f, 10f)
        val near = nice.minByOrNull { Math.abs(it / r - 1) } ?: r
        return if (Math.abs(near / r - 1) < 0.1f) near else (r * 10).roundToInt() / 10f
    }

    /** The main camera: a logical one spanning lenses, else the highest resolution sensor. */
    internal fun mainCamera(cameras: List<CameraInfo>): CameraInfo? =
        cameras.firstOrNull { it.physicalCameraInfosOrEmpty().size > 1 } ?: cameras.maxByOrNull { info ->
            Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                ?.let { it.width().toLong() * it.height() } ?: 0L
        }

    /** 35 mm equivalent focal length from the physical sensor diagonal. */
    internal fun equivalentMm(info: CameraInfo): Float {
        val c = Camera2CameraInfo.from(info)
        val focal = c.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return 0f
        val sensor = c.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return focal
        val diagonal = Math.hypot(sensor.width.toDouble(), sensor.height.toDouble())
        return (focal * 43.27 / diagonal).toFloat()
    }

    /**
     * [option] is the main camera at 1x (RAW); every other focal length shoots JPEG: other
     * lenses, and the 2/3/5/10x stops (where a phone may switch to a telephoto it hides).
     */
    internal fun onMain(option: LensOption): Boolean {
        val main = provider?.let { mainCamera(lenses(it)) } ?: return true
        return option.camera === main && option.physicalId == null && Math.abs(option.zoom - 1f) < 0.05f
    }

    /** Lenses that refused the zero-lag RAW session on this phone (kept across launches). */
    internal val zslBlocked: MutableSet<String> by lazy {
        getSharedPreferences("camera_quirks", MODE_PRIVATE).getStringSet("zsl_blocked", emptySet())!!.toMutableSet()
    }

    internal var zslBusyTries = 0

    /** The zero-lag session is letting go of the camera; a bind follows it. */
    internal var zslClosing = false

    internal var zslReleasedAt = 0L

    internal var flipping = false
    internal var lensFrosting = false

    /**
     * Front / back: the picture turns over like a card. The still of this camera turns away,
     * its back (frosted, the other camera not yet seen) turns in, and stays until the first
     * frame of the new camera has arrived: the switch underneath (a frame or two with the
     * old picture and the new camera's turn, a black one) is never seen. Animations off:
     * the frosted still only, then it clears.
     */
    internal fun flipFacing() {
        if (flipping) return
        flipping = true
        haptics.play(Haptics.Event.SEGMENT)
        var revealed = false
        fun reveal() {
            if (revealed) return
            revealed = true
            viewfinder.onSessionFrame = null
            android.animation.ValueAnimator.ofFloat(overlay.frostAlpha, 0f).apply {
                duration = 280
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { overlay.frostAlpha = it.animatedValue as Float }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        overlay.flipDegrees = 0f
                        overlay.frost = null
                        flipping = false
                    }
                })
                start()
            }
        }
        fun switchNow() {
            front = !front; lensId = null; lastBoundId = null; lensWaits = 0; lensJpeg = false; lensExpected = null; pendingZoom = null
            zslBusyTries = 0; reopenTries = 0
            viewfinder.onSessionFrame = { main.postDelayed({ reveal() }, 90) }
            main.postDelayed({ reveal() }, 3000) // a camera slow to come: uncovered all the same
            bindCamera()
        }
        var went = false
        fun go(still: android.graphics.Bitmap?) {
            if (went) return
            went = true
            val frost = runCatching { still?.let { frosted(it.copy(android.graphics.Bitmap.Config.ARGB_8888, false)) } }.getOrNull()
            overlay.frostAlpha = 1f
            if (still == null || org.photoall.film.ui.Skin.calm) {
                overlay.frost = frost
                switchNow()
                return
            }
            overlay.frost = still
            android.animation.ValueAnimator.ofFloat(0f, 90f).apply {
                duration = 170
                interpolator = android.view.animation.AccelerateInterpolator(1.4f)
                addUpdateListener { overlay.flipDegrees = it.animatedValue as Float }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        overlay.frost = frost ?: still
                        switchNow()
                        android.animation.ValueAnimator.ofFloat(-90f, 0f).apply {
                            duration = 240
                            interpolator = android.view.animation.DecelerateInterpolator(1.4f)
                            // a whisker past zero keeps the well drawn round it until revealed
                            addUpdateListener { overlay.flipDegrees = (it.animatedValue as Float).let { d -> if (d == 0f) 0.001f else d } }
                            start()
                        }
                    }
                })
                start()
            }
        }
        val vw = viewfinder.width
        val vh = viewfinder.height
        if (vw > 0 && vh > 0) {
            val still = android.graphics.Bitmap.createBitmap(maxOf(1, vw / 2), maxOf(1, vh / 2), android.graphics.Bitmap.Config.ARGB_8888)
            main.postDelayed({ go(null) }, 150)
            runCatching { android.view.PixelCopy.request(viewfinder, still, { r -> go(if (r == android.view.PixelCopy.SUCCESS) still else null) }, main) }
                .onFailure { go(null) }
        } else go(null)
    }

    /**
     * A step down this phone needed: always told, not left to the status line (written over
     * a moment later). A long toast, the status line, and the diagnostics' recent events;
     * each wording once per screen, so a lens without RAW is not announced on every bind.
     */
    internal fun degraded(text: String) {
        status.text = text
        if (!toldDegraded.add(text)) return
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()
        org.photoall.film.CrashReport.event("自动降级：$text")
    }

    internal val toldDegraded = mutableSetOf<String>()

    internal fun blockZsl(id: String) {
        zslBlocked += id
        getSharedPreferences("camera_quirks", MODE_PRIVATE).edit().putStringSet("zsl_blocked", zslBlocked.toSet()).apply()
    }

    internal fun zslWanted(): Boolean {
        val flash = store[Settings.FLASH].toInt()
        if (!rawWanted() || !(flash == 0 || flash == Settings.FLASH_STEADY)) return false
        return rawByCamera2()
    }

    /**
     * RAW straight from Camera2 (the zero-lag session, one frame) instead of CameraX's
     * still capture: on a phone where CameraX's RAW request never reached the camera.
     */
    internal fun rawByCamera2() = getSharedPreferences("camera_quirks", MODE_PRIVATE).getBoolean("raw_camera2", false)

    /**
     * HDR: the lens through a zero-lag Camera2 session (RAW frames kept in memory), the
     * sensor held under the meter and the viewfinder shown as metered.
     */
    internal fun bindZsl(provider: ProcessCameraProvider, id: String, full: CameraCharacteristics, controller: FilmExposure) {
        checkOpenedTask?.let { main.removeCallbacks(it) }; checkOpenedTask = null
        fatalRebindTask?.let { main.removeCallbacks(it) }; fatalRebindTask = null
        zslOpenCancel?.invoke(); zslOpenCancel = null
        val hadCameraX = camera != null
        provider.unbindAll()
        camera = null
        rawCapture = true
        val previewMeter = PreviewMeter().also { m ->
            meter = m
            m.onHighlights = { clipped -> controller.onPreviewHighlights(clipped); main.post { adaptUnder() } }
            m.onMean = { finderDevelop(it) }
            m.setLut(lastLut, 33)
            applyHistogram(m)
        }
        lateinit var session: ZslCamera
        // HDR merges the ring of streamed frames; a single RAW asks for one still on demand
        session = ZslCamera(this, id, full, controller, previewMeter, onError = { message, refused ->
            main.post {
                if (zsl !== session) return@post
                org.photoall.film.CrashReport.note(this@CameraActivity, "零延迟 RAW 会话失败（镜头 $id）", IllegalStateException(message))
                if (!refused) {
                    status.text = message
                    // still held by the camera before it, or taken away: connected again, twice;
                    // other fatal HAL errors (error 4, 12s timeout) fall back to CameraX instead of staying black.
                    if (message.contains("被占用") && zslBusyTries++ < 2) {
                        trail("零延迟会话：$message，重新连接（$zslBusyTries）")
                        main.postDelayed({ if (zsl === session && !isFinishing) bindCamera() }, 1000)
                    } else {
                        trail("零延迟会话异常：$message，回退 CameraX")
                        blockZsl(id)
                        bindCamera()
                    }
                    return@post
                }
                // this lens will not stream RAW beside the preview: remembered, and HDR goes
                // through the ordinary capture path instead of a black viewfinder
                blockZsl(id)
                degraded("这颗镜头不能连续输出 RAW，HDR+ 已自动改用普通连拍")
                bindCamera()
            }
        }, onDemand = true)
        zsl = session
        session.onLean = { main.post { if (zsl === session) degraded("这颗镜头不能同时输出预览、RAW 和测光画面，已去掉测光（直方图、高光保护暂不可用）") } }
        org.photoall.film.CrashReport.stage(this, "打开零延迟 RAW 相机 $id · ${session.rawSize} × ${session.keep} 帧")
        val sensor = full.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val rotation = zslRotation(full)
        val isFront = full.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        viewfinder.sensorRotation = sensor
        viewfinder.frontFacing = isFront
        controller.sensorRotation = rotation
        controller.frontFacing = isFront
        setUnder(0.0)
        viewfinder.provideDirect(session.previewSize, rotation) { surface ->
            main.post {
                if (zsl !== session || isFinishing || isDestroyed) return@post
                if (!hadCameraX) {
                    session.open(surface)
                    return@post
                }
                // CameraX (CameraPipe) closes the underlying CameraDevice asynchronously after
                // unbindAll(); opening Camera2 immediately races with closeCameraDevice() and gets
                // kicked off with CAMERA_DISCONNECTED / error 4 on Oplus devices. Wait for the
                // camera to report available (or a bounded 450 ms fallback) before opening.
                val mgr = getSystemService(android.hardware.camera2.CameraManager::class.java)
                var fired = false
                lateinit var cb: android.hardware.camera2.CameraManager.AvailabilityCallback
                val fallback = Runnable {
                    if (fired) return@Runnable
                    fired = true
                    runCatching { mgr.unregisterAvailabilityCallback(cb) }
                    zslOpenCancel = null
                    if (zsl === session && !isFinishing && !isDestroyed) session.open(surface)
                }
                cb = object : android.hardware.camera2.CameraManager.AvailabilityCallback() {
                    override fun onCameraAvailable(availId: String) {
                        if (availId != id) return
                        main.post {
                            if (fired) return@post
                            fired = true
                            main.removeCallbacks(fallback)
                            runCatching { mgr.unregisterAvailabilityCallback(cb) }
                            zslOpenCancel = null
                            if (zsl === session && !isFinishing && !isDestroyed) session.open(surface)
                        }
                    }
                }
                zslOpenCancel = {
                    fired = true
                    main.removeCallbacks(fallback)
                    runCatching { mgr.unregisterAvailabilityCallback(cb) }
                }
                runCatching { mgr.registerAvailabilityCallback(cb, main) }
                main.postDelayed(fallback, 450)
            }
        }
        main.postDelayed({
            if (zsl === session && session.state == "等取景画面") org.photoall.film.CrashReport.note(this,
                "零延迟 RAW 会话失败（镜头 $id）", IllegalStateException("取景画面 6 秒没交给 Camera2"))
        }, 6000)
        pendingZoom?.let { session.zoomTo(it) }
        pendingZoom = null
        overlay.hideFocus()
        buildZoomButtons()
        applyCameraOptions()
        updateLabels()
    }

    /** Sensor to upright for the screen as it is turned (CameraX's target rotation). */
    internal fun zslRotation(full: CameraCharacteristics,
                            display: Int = (viewfinder.display?.rotation ?: android.view.Surface.ROTATION_0) * 90): Int {
        val sensor = full.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val front = full.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        return if (front) (sensor + display) % 360 else (sensor - display + 360) % 360
    }

    /** The zero-lag sensor exposure: [stops] under the meter, shown as metered. */
    internal fun setUnder(stops: Double) {
        val gain = Math.pow(2.0, stops).toFloat()
        exposure?.under = stops
        meter?.gain = gain
        viewfinder.gain = gain
        exposure?.push()
    }

    /**
     * Zero-lag HDR: the brightest 0.5% of the sensor at about 80% of white (the merge and
     * the tone mapping bring the rest back), at most HDR_UNDER stops under the meter.
     */
    internal fun adaptUnder() {
        // HDR+ retired: single-frame RAW keeps sensor exposure at meter (0.0 under).
    }

    internal fun pickCamera(provider: ProcessCameraProvider): CameraInfo? {
        val all = lenses(provider)
        // The remembered lens, else the main camera (not a macro or depth helper).
        all.firstOrNull { Camera2CameraInfo.from(it).cameraId == lensId }?.let { return it }
        // the lens in use just left the system's list (its driver restarting): wait for it a
        // few seconds rather than take another lens
        // (looked for among every camera: after a switch to the other side it is simply not
        // on this side, which once read as a driver restart and held every switch up 8 s)
        val gone = lastBoundId
        if (gone != null && provider.availableCameraInfos.none { Camera2CameraInfo.from(it).cameraId == gone } && lensWaits < 8) {
            lensWaits++
            trail("镜头 $gone 不在系统列表里，等它回来（$lensWaits）")
            status.text = "相机驱动正在重启，稍等…"
            main.postDelayed({ if (!isFinishing) bindCamera() }, 1000)
            return null
        }
        lensWaits = 0
        return mainCamera(all)
    }

    internal var lastBoundId: String? = null

    internal var lensWaits = 0

    /**
     * The camera as it really is, not as bound. On an OPPO (MediaTek, Android 17) the main
     * camera left the system's list at start and came back a moment later; CameraX made a
     * new camera for it while our use cases stayed on the old one, which never opened, and
     * a shot then waited forever ("useCaseCamera is null"). So: the state is written down,
     * a camera not open a few seconds after binding is bound again, and so is one that
     * comes back into the system's list while ours is not open.
     */
    internal val CAMERA_REMOVED = 8

    internal var boundAt = 0L

    internal var reopenTries = 0

    internal var lastStateText = ""

    internal fun describe(state: CameraState?): String {
        if (state == null) return "未知"
        val type = when (state.type) {
            CameraState.Type.PENDING_OPEN -> "等待可用"
            CameraState.Type.OPENING -> "正在打开"
            CameraState.Type.OPEN -> "已打开"
            CameraState.Type.CLOSING -> "正在关闭"
            CameraState.Type.CLOSED -> "已关闭"
        }
        val error = state.error?.let { e ->
            when (e.code) {
                CameraState.ERROR_CAMERA_IN_USE -> "被其他应用占用"
                CameraState.ERROR_MAX_CAMERAS_IN_USE -> "同时打开的相机太多"
                CameraState.ERROR_OTHER_RECOVERABLE_ERROR -> "可恢复的错误"
                CameraState.ERROR_STREAM_CONFIG -> "输出流配置失败"
                CameraState.ERROR_CAMERA_DISABLED -> "相机被系统禁用"
                CameraState.ERROR_CAMERA_FATAL_ERROR -> "相机致命错误"
                CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> "勿扰模式"
                CAMERA_REMOVED -> "相机从系统里消失：驱动重启"
                else -> "错误 ${e.code}"
            }
        }
        return type + (error?.let { "（$it）" } ?: "")
    }

    internal var shutterAt = 0L

    internal var shutterRaw = false

    internal var crashSeen = false

    /**
     * The camera vanished from the system right after a RAW request (CameraState error 8,
     * the list of cameras empty, the lens back seconds later): the driver restarted on it.
     * Once: the plainest request (no shading map, no tone curve) next time. Twice: this lens
     * cannot take RAW on this phone, and shoots JPEG. Either way the shot ends now.
     */
    internal fun rawCrashed(id: String) {
        if (crashSeen) return
        crashSeen = true
        val quirks = getSharedPreferences("camera_quirks", MODE_PRIVATE)
        val plain = quirks.getBoolean("raw_plain_$id", false)
        trail(if (plain) "最简参数的 RAW 也让驱动重启了：这颗镜头改 JPEG" else "RAW 让相机驱动重启：下次用最简参数")
        if (!plain) quirks.edit().putBoolean("raw_plain_$id", true).apply()
        else quirks.edit().putBoolean("raw_unusable_$id", true).apply()
        org.photoall.film.CrashReport.note(this, "拍 RAW 时相机驱动重启（镜头 $id）", IllegalStateException(trailText()))
        degraded(if (!plain) "相机驱动在拍 RAW 时重启了，已自动改用最简拍摄参数，等相机回来后再按一次快门"
            else "这台手机的相机驱动拍 RAW 会重启，这颗镜头已自动改用 JPEG")
        activeWatch?.fireNow()
    }

    internal fun cameraOpen() = camera?.cameraInfo?.cameraState?.value?.type == CameraState.Type.OPEN

    internal var openedAt = 0L

    /**
     * The driver died within seconds of opening, before any shot (Huawei Kirin phones, LIMITED
     * HAL: opened, then a fatal error 0.3 s later, every time). The streams asked for are what
     * it fails on: once, this lens gets plain streams (smaller stills, no metering stream),
     * remembered; the rebinding that follows uses them.
     */
    internal val fatalAtOpen = mutableMapOf<String, Int>()

    internal var checkOpenedTask: Runnable? = null

    internal var fatalRebindTask: Runnable? = null

    internal var lastFatalAt = 0L

    internal var lastFatalBoundAt = -1L

    internal var zslOpenCancel: (() -> Unit)? = null

    internal fun fatalAfterOpen(id: String) {
        val now = SystemClock.uptimeMillis()
        // Deduplicate sticky LiveData replays and rapid back-to-back HAL crash callbacks
        // on the same camera binding so we never trigger a reconnect storm during HAL restart.
        if (lastFatalBoundAt == boundAt || now - lastFatalAt < 900) return
        // died while still opening (never open since this binding: a Huawei Kirin, Android 16,
        // three fatal errors 3 s into OPENING, one after another), or within 4 s of opening
        val opening = openedAt < boundAt && now - boundAt < 8000
        if ((!opening && now - openedAt > 4000) || now - shutterAt < 4000) return
        lastFatalAt = now
        lastFatalBoundAt = boundAt
        // once can be chance (the driver busy with something else): a step down, kept for
        // good, only when it happens again on this lens
        val count = (fatalAtOpen[id] ?: 0) + 1
        fatalAtOpen[id] = count
        if (count < 2) { trail("相机 $id 打开时出错一次，先照常重连"); return }
        fatalAtOpen.remove(id)
        val quirks = getSharedPreferences("camera_quirks", MODE_PRIVATE)
        // a step down each time, kept for this lens: plain streams first, then no RAW
        val step = when {
            !quirks.getBoolean("plain_streams_$id", false) -> {
                quirks.edit().putBoolean("plain_streams_$id", true).apply()
                "简化输出流"
            }
            !quirks.getBoolean("strict_requests_$id", false) -> {
                quirks.edit().putBoolean("strict_requests_$id", true).apply()
                "最简拍摄参数"
            }
            rawCapture && !quirks.getBoolean("raw_unusable_$id", false) -> {
                quirks.edit().putBoolean("raw_unusable_$id", true).apply()
                "JPEG（不取 RAW）"
            }
            else -> return
        }
        trail("${if (opening) "打开时" else "打开后"}驱动出错：这颗镜头改用$step")
        org.photoall.film.CrashReport.note(this, "相机${if (opening) "打开时" else "打开后"}驱动出错，改用$step（镜头 $id）", IllegalStateException(trailText()))
        degraded("相机驱动出错，已自动改用更稳的设置（$step）重新连接")
        reopenTries = 0 // a new setting: its own tries
        checkOpenedTask?.let { main.removeCallbacks(it) }; checkOpenedTask = null
        fatalRebindTask?.let { main.removeCallbacks(it) }
        val task = Runnable {
            fatalRebindTask = null
            if (!isFinishing) bindCamera()
        }
        fatalRebindTask = task
        main.postDelayed(task, 1000)
    }

    internal var stateObservedCamera: androidx.camera.core.CameraInfo? = null
    internal var stateObserver: androidx.lifecycle.Observer<CameraState>? = null
    internal var zoomObservedCamera: androidx.camera.core.CameraInfo? = null
    internal var zoomObserver: androidx.lifecycle.Observer<androidx.camera.core.ZoomState>? = null

    internal fun watchCameraState(bound: androidx.camera.core.Camera, id: String) {
        checkOpenedTask?.let { main.removeCallbacks(it) }; checkOpenedTask = null
        fatalRebindTask?.let { main.removeCallbacks(it) }; fatalRebindTask = null
        stateObserver?.let { obs -> stateObservedCamera?.cameraState?.removeObserver(obs) }
        boundAt = SystemClock.uptimeMillis()
        val obs = androidx.lifecycle.Observer<CameraState> { state ->
            if (camera !== bound) return@Observer
            val text = "相机 $id ${describe(state)}"
            val changed = text != lastStateText
            if (changed) {
                lastStateText = text
                trail(text)
                Log.i(TAG, "camera state: $text")
                org.photoall.film.CrashReport.stage(this, text)
            }
            val code = state.error?.code
            if (code == CameraState.ERROR_CAMERA_DISABLED) {
                checkOpenedTask?.let { main.removeCallbacks(it) }; checkOpenedTask = null
                status.text = "相机被系统禁用：请检查系统隐私开关（关闭「禁止摄像头访问」）或应用权限"
                return@Observer
            }
            if (code == CAMERA_REMOVED && shutterRaw && SystemClock.uptimeMillis() - shutterAt < 3000) rawCrashed(id)
            else if (changed && (code == CameraState.ERROR_CAMERA_FATAL_ERROR || code == CAMERA_REMOVED))
                fatalAfterOpen(id)
            if (state.type == CameraState.Type.OPEN) {
                reopenTries = 0
                openedAt = SystemClock.uptimeMillis()
                checkOpenedTask?.let { main.removeCallbacks(it) }; checkOpenedTask = null
            } else if (code == CameraState.ERROR_CAMERA_IN_USE || code == CameraState.ERROR_MAX_CAMERAS_IN_USE)
                status.text = "相机被其他应用或系统占用，空出来后会自动接上"
        }
        stateObservedCamera = bound.cameraInfo
        stateObserver = obs
        bound.cameraInfo.cameraState.observe(this, obs)
        // not open a while after binding: bound again (the camera it waits for may be a stale
        // one). A camera still OPENING is on its way (some phones take seconds the first time,
        // a nubia Red Magic among them): it is given up to 12 s before anything is done.
        checkOpened(bound, id, 0)
    }

    /** Lenses that would not open: for this run, and those that failed twice (kept). */
    internal val lensDeadNow = mutableSetOf<String>()

    internal fun lensDeadIds(): Set<String> {
        val quirks = getSharedPreferences("camera_quirks", MODE_PRIVATE)
        return lensDeadNow + quirks.all.keys.filter { it.startsWith("lens_dead_") }.map { it.removePrefix("lens_dead_") }
    }

    /**
     * A lens other than the main camera that does not open (a vivo telephoto, picked from the
     * buttons, left the picture frozen): its focal length is taken by the main camera's zoom
     * instead, at once and said. Once is kept for this run; a second time, for good.
     */
    internal fun lensWontOpen(id: String): Boolean {
        val provider = provider ?: return false
        val main = mainCamera(lenses(provider)) ?: return false
        val mainId = Camera2CameraInfo.from(main).cameraId
        if (id == mainId || id in lensDeadNow) return false
        val option = lensButtons.map { it.first }
            .firstOrNull { Camera2CameraInfo.from(it.camera).cameraId == id && it.physicalId == null } ?: return false
        lensDeadNow += id
        val quirks = getSharedPreferences("camera_quirks", MODE_PRIVATE)
        val fails = quirks.getInt("lens_fail_$id", 0) + 1
        quirks.edit().putInt("lens_fail_$id", fails).apply {
            if (fails >= 2) putBoolean("lens_dead_$id", true)
        }.apply()
        val mm = focalOf(option.ratio)
        trail("镜头 $id（${mm}mm）打不开：改用主摄变焦")
        org.photoall.film.CrashReport.note(this, "镜头打不开，改用主摄变焦（镜头 $id，${mm}mm，第 $fails 次）",
            IllegalStateException(trailText()))
        degraded("这台手机的 ${mm}mm 镜头打不开，已自动改用主摄变焦拍这个焦段")
        val range = main.zoomState.value
        lensId = mainId
        pendingZoom = range?.let { option.ratio.coerceIn(it.minZoomRatio, it.maxZoomRatio) } ?: 1f
        reopenTries = 0
        buildZoomButtons()
        bindCamera()
        return true
    }

    internal fun checkOpened(bound: androidx.camera.core.Camera, id: String, waited: Int) {
        checkOpenedTask?.let { main.removeCallbacks(it) }
        val task = Runnable {
            checkOpenedTask = null
            // a screen in the background has its camera closed on purpose: nothing to check
            if (camera !== bound || isFinishing || cameraOpen() ||
                !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@Runnable
            val now = bound.cameraInfo.cameraState.value
            if (now?.error?.code == CameraState.ERROR_CAMERA_DISABLED) {
                status.text = "相机被系统禁用：请检查系统隐私开关（关闭「禁止摄像头访问」）或应用权限"
                return@Runnable
            }
            val state = describe(now)
            // a lens other than the main camera gets less time: a frozen picture after a tap is
            // what the user sees meanwhile, and the main camera's zoom can stand in for it
            val other = provider?.let { p -> mainCamera(lenses(p))?.let { Camera2CameraInfo.from(it).cameraId != id } } == true
            if (now?.type == CameraState.Type.OPENING && now.error == null && waited < (if (other) 1 else 2)) {
                trail("相机 $id 还在打开，再等 4 秒")
                return@Runnable checkOpened(bound, id, waited + 1)
            }
            if (other && lensWontOpen(id)) return@Runnable
            if (reopenTries++ < 3) {
                org.photoall.film.CrashReport.note(this, "相机绑定后 ${4 * (waited + 1)} 秒没打开（$state），重新连接",
                    IllegalStateException(trailText()))
                bindCamera()
            } else status.text = "相机打不开（$state），请关掉其他用相机的应用后重开本应用"
        }
        checkOpenedTask = task
        main.postDelayed(task, 4000)
    }

    /** The system's list of cameras: a camera back in it while ours is not open is bound again. */
    internal val availability = object : android.hardware.camera2.CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(id: String) {
            main.post {
                val ours = boundInfo?.let { Camera2CameraInfo.from(it).cameraId } ?: return@post
                if (id != ours || zsl != null || isFinishing ||
                    !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@post
                if (cameraOpen() || SystemClock.uptimeMillis() - boundAt < 1500) return@post
                // our own zero-lag session letting go of it, with the next bind already on its way
                if (zslClosing || SystemClock.uptimeMillis() - zslReleasedAt < 1500) return@post
                Log.i(TAG, "camera $id available again while ours is ${describe(camera?.cameraInfo?.cameraState?.value)}: rebind")
                org.photoall.film.CrashReport.stage(this@CameraActivity, "相机 $id 重新可用，重新连接")
                bindCamera()
            }
        }
    }

    /** The camera's recent story (binds and why, state changes, shots), for the reports. */
    internal val camTrail = ArrayDeque<String>()

    internal fun trail(what: String) {
        camTrail.addLast(SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date()) + " " + what)
        while (camTrail.size > 16) camTrail.removeFirst()
    }

    internal fun trailText() = "相机时间线：\n" + camTrail.joinToString("\n")

    internal var rebindPending: String? = null

    /**
     * Binds the camera again, unless a shot is in flight: a rebind closes the camera under
     * it (ImageCaptureException: Camera is closed, OPPO). Then it waits for the shot to
     * end. Each one is written down with where it came from.
     */
    internal fun bindCamera() {
        val from = Throwable().stackTrace.getOrNull(1)?.let { "${it.methodName.substringBefore('$')}:${it.lineNumber}" } ?: "?"
        if (capturing) {
            rebindPending = from
            trail("重连推迟到拍完（来自 $from）")
            return
        }
        trail("重连（来自 $from）")
        bindCameraNow()
    }

    internal fun bindCameraNow() {
        checkOpenedTask?.let { main.removeCallbacks(it) }; checkOpenedTask = null
        fatalRebindTask?.let { main.removeCallbacks(it) }; fatalRebindTask = null
        zslOpenCancel?.invoke(); zslOpenCancel = null
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({ try {
            val provider = future.get().also { provider = it }
            val info = pickCamera(provider) ?: run { if (lensWaits == 0) status.text = "没有可用的相机"; return@addListener }
            lensWaits = 0
            // The zero-lag session goes first, as before (released before any camera opens), but
            // the screen does not wait for it: binding goes on once it has let go, at most 1.5 s.
            zsl?.let { old ->
                zsl = null
                zslClosing = true
                var went = false
                val go = Runnable {
                    if (went) return@Runnable
                    went = true
                    zslClosing = false
                    zslReleasedAt = SystemClock.uptimeMillis()
                    if (isFinishing || isDestroyed) return@Runnable
                    // the screen went away meanwhile: opened again when it comes back
                    if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) { zslPaused = true; return@Runnable }
                    bindCameraNow()
                }
                old.closeThen { main.post(go) }
                main.postDelayed(go, 1500)
                return@addListener
            }
            // another bind while the last session is still closing: the one queued will do
            if (zslClosing) return@addListener
            val fourThree = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
            // Stills: the largest 4:3 size up to ~26 MP. Many phones (Xiaomi, vivo, OPPO
            // with 50 MP sensors) offer the full-resolution size here; a burst of those, or one
            // decoded and turned, is gigabytes, and the develop works at 4096 px or less anyway.
            // a lens whose driver died just after opening (Huawei Kirin): plain streams, i.e.
            // stills up to ~12 MP and no metering stream beside them
            val plainStreams = getSharedPreferences("camera_quirks", MODE_PRIVATE)
                .getBoolean("plain_streams_${Camera2CameraInfo.from(info).cameraId}", false)
            val stillCap = if (plainStreams) 12_600_000L else MAX_STILL_PIXELS
            val stillSize = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionFilter { sizes, _ ->
                    sizes.filter { it.width.toLong() * it.height <= stillCap }
                        .ifEmpty { listOfNotNull(sizes.minByOrNull { it.width.toLong() * it.height }) }
                }
                .build()
            val chars = Camera2CameraInfo.from(info)
            val capabilities = chars.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
            // Calibrated white balance needs to write the colour matrix ourselves.
            val calibration = Calibration { key -> chars.getCameraCharacteristic(key) }.takeIf {
                it.valid && CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in capabilities
            }
            val view = object : Characteristics {
                override fun <T> get(key: CameraCharacteristics.Key<T>): T? = chars.getCameraCharacteristic(key)
            }
            val controller = FilmExposure(view, calibration) { options ->
                camera?.let { Camera2CameraControl.from(it.cameraControl).setCaptureRequestOptions(options) }
            }.also { c -> c.onLive = { e -> main.post { showLive(e) } } }
            exposure = controller
            getSharedPreferences("camera_quirks", MODE_PRIVATE).let { q ->
                // a lens whose driver died at opening: only the settings it lists, and the plain ones
                controller.strict = q.getBoolean("strict_requests_${chars.cameraId}", false)
                controller.plain = controller.strict || q.getBoolean("raw_plain_${chars.cameraId}", false)
                controller.systemTone = systemToneWanted()
                controller.systemLook = lensJpeg
            }
            boundInfo = info
            lastBoundId = chars.cameraId
            // a phone whose metered flash came back unfired: the LED way from then on (this lens)
            val quirks = getSharedPreferences("camera_quirks", MODE_PRIVATE)
            if (quirks.getBoolean("flash_torch_${chars.cameraId}", false)) controller.flashByTorch = true
            controller.onFlashMissed = { state ->
                main.post {
                    if (!controller.flashByTorch) {
                        controller.flashByTorch = true
                        quirks.edit().putBoolean("flash_torch_${chars.cameraId}", true).apply()
                        org.photoall.film.CrashReport.note(this, "闪光未触发，已改用常亮方式",
                            IllegalStateException("lens ${chars.cameraId}: FLASH_STATE $state after AE_MODE_ON_ALWAYS_FLASH"))
                        degraded("这台手机的闪光没有亮，已自动改用常亮方式，下一张起生效")
                    }
                }
            }
            zsl?.close(wait = true) // released before any camera opens
            zsl = null
            // HDR on a lens that streams RAW: the zero-lag session instead of CameraX.
            // a lens whose RAW this app cannot develop (an unreadable DNG format): JPEG
            val rawUnusable = getSharedPreferences("camera_quirks", MODE_PRIVATE).getBoolean("raw_unusable_${chars.cameraId}", false)
            if (zslWanted() && chars.cameraId !in zslBlocked && !rawUnusable) {
                val manager = getSystemService(CAMERA_SERVICE) as android.hardware.camera2.CameraManager
                val full = manager.getCameraCharacteristics(chars.cameraId)
                if (ZslCamera.supported(full)) {
                    bindZsl(provider, chars.cameraId, full, controller)
                    return@addListener
                }
            }
            viewfinder.gain = 1f

            // The phone's 3A meters; its per-frame results drive the live readout and stills.
            val previewBuilder = Preview.Builder().setResolutionSelector(fourThree)
            Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(controller.captureCallback)
            val preview = previewBuilder.build()
            preview.surfaceProvider = viewfinder
            previewCase = preview
            // Low-res analysis stream: the preview meter (RAW develops match its brightness,
            // highlight protection reads its clipping).
            val previewMeter = PreviewMeter().also { m ->
                meter = m
                m.onHighlights = { clipped -> controller.onPreviewHighlights(clipped) }
                m.onMean = { finderDevelop(it) }
                m.setLut(lastLut, 33)
                applyHistogram(m)
            }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy(Size(640, 480),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build())
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build().also { it.setAnalyzer(analysisThread, previewMeter); analysisCase = it }
            // flash shots through CameraX that never answered with RAW here (rawStalled)
            val flashJpeg = getSharedPreferences("camera_quirks", MODE_PRIVATE).getBoolean("raw_flash_jpeg_${chars.cameraId}", false) &&
                store[Settings.FLASH].toInt().let { it != 0 && it != Settings.FLASH_STEADY }
            val wantRaw = rawWanted() && !rawUnusable && !flashJpeg
            val rawSupported = ImageCapture.getImageCaptureCapabilities(info).supportedOutputFormats
                .contains(ImageCapture.OUTPUT_FORMAT_RAW)
            rawCapture = wantRaw && rawSupported
            if (askedRawFor != null) main.post { takeAskedRaw() }
            val builder = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setResolutionSelector(stillSize)
            // not RAW: the phone's own frames (YUV, its noise reduction on) to stack, see Stack
            yuvCapture = !rawCapture && !getSharedPreferences("camera_quirks", MODE_PRIVATE).getBoolean("yuv_unusable_${chars.cameraId}", false)
            if (rawCapture) builder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW)
            else if (yuvCapture) {
                @Suppress("RestrictedApi") builder.setBufferFormat(ImageFormat.YUV_420_888)
                // frames back to back: the phone's quality mode waits on itself between them
                builder.setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            }
            val imageCapture = builder.build()
            provider.unbindAll()
            // Not every phone runs preview + capture (RAW) + analysis at once; CameraX then
            // throws here, on the main thread, which would end the app. Step down instead:
            // without the analysis stream, then JPEG instead of RAW.
            var finalCapture = imageCapture
            val bound = try {
                org.photoall.film.CrashReport.stage(this, "绑定相机 ${chars.cameraId}${if (rawCapture) " RAW" else if (yuvCapture) " YUV" else ""}${if (plainStreams) " 简化流" else ""}")
                try {
                    if (plainStreams) {
                        analysisCase = null
                        provider.bindToLifecycle(cameraLife, info.cameraSelector, preview, imageCapture)
                    } else provider.bindToLifecycle(cameraLife, info.cameraSelector, preview, imageCapture, analysis)
                } catch (y: Exception) {
                    if (!yuvCapture) throw y
                    // full-size frames beside the preview are more than this lens gives: one JPEG a shot, as before
                    Log.w(TAG, "bind: yuv capture", y)
                    org.photoall.film.CrashReport.note(this, "相机绑定降级：多帧合成改为单张 JPEG", y)
                    provider.unbindAll()
                    yuvCapture = false
                    getSharedPreferences("camera_quirks", MODE_PRIVATE).edit().putBoolean("yuv_unusable_${chars.cameraId}", true).apply()
                    degraded("这颗镜头不能连拍多帧合成，已改为每次拍一张 JPEG")
                    finalCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .setResolutionSelector(stillSize).build()
                    if (plainStreams) provider.bindToLifecycle(cameraLife, info.cameraSelector, preview, finalCapture)
                    else provider.bindToLifecycle(cameraLife, info.cameraSelector, preview, finalCapture, analysis)
                }
            } catch (e: Exception) {
                Log.w(TAG, "bind: preview + capture + analysis", e)
                org.photoall.film.CrashReport.note(this, "相机绑定降级：去掉测光分析流（${if (rawCapture) "RAW" else "JPEG"}）", e)
                provider.unbindAll()
                analysisCase = null
                degraded("这颗镜头不能同时输出预览、照片和测光画面，已去掉测光（直方图、高光保护暂不可用）")
                try {
                    provider.bindToLifecycle(cameraLife, info.cameraSelector, preview, finalCapture)
                } catch (e2: Exception) {
                    Log.w(TAG, "bind: preview + capture", e2)
                    org.photoall.film.CrashReport.note(this, "相机绑定降级：RAW 改为 JPEG", e2)
                    provider.unbindAll()
                    rawCapture = false
                    yuvCapture = false
                    finalCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .setResolutionSelector(stillSize).build()
                    try {
                        provider.bindToLifecycle(cameraLife, info.cameraSelector, preview, finalCapture).also {
                            degraded("这颗镜头不支持 RAW 与预览同时输出，已自动改用 JPEG")
                        }
                    } catch (e3: Exception) {
                        Log.e(TAG, "bind failed", e3)
                        org.photoall.film.CrashReport.note(this, "相机绑定失败", e3)
                        status.text = "相机启动失败：${e3.message}"
                        return@addListener
                    }
                }
            }
            camera = bound
            capture = finalCapture
            watchCameraState(bound, chars.cameraId)
            val isFront = bound.cameraInfo.lensFacing == CameraSelector.LENS_FACING_FRONT
            viewfinder.sensorRotation = bound.cameraInfo.sensorRotationDegrees
            viewfinder.frontFacing = isFront
            // Metering regions map from the viewfinder as currently rotated (landscape too).
            controller.sensorRotation = bound.cameraInfo.getSensorRotationDegrees(
                viewfinder.display?.rotation ?: android.view.Surface.ROTATION_0)
            controller.frontFacing = isFront
            zoomObserver?.let { obs -> zoomObservedCamera?.zoomState?.removeObserver(obs) }
            val zObs = androidx.lifecycle.Observer<androidx.camera.core.ZoomState> {
                if (camera === bound) updateZoom()
            }
            zoomObservedCamera = bound.cameraInfo
            zoomObserver = zObs
            bound.cameraInfo.zoomState.observe(this, zObs)
            zoomAsked = pendingZoom
            pendingZoom?.let { bound.cameraControl.setZoomRatio(it) }
            pendingZoom = null
            overlay.hideFocus()
            buildZoomButtons()
            applyCameraOptions()
            updateLabels()
            applyFinderTone() // RAW or JPEG now: the viewfinder's look follows
            if (wantRaw && !rawSupported) degraded("这颗镜头不支持 RAW，已自动改用 JPEG")
            if (!rawCapture && rawWanted() && store[Settings.FLASH].toInt() == Settings.FLASH_OVERPOWER && !flashJpeg)
                degraded("这颗镜头现在拍不了 RAW，压光暂不可用（需要 RAW），闪光已关闭")
        } catch (e: Exception) {
            // a camera stack that throws where others do not: say so, keep the app alive
            Log.e(TAG, "bindCamera", e)
            org.photoall.film.CrashReport.note(this, "相机启动失败", e)
            status.text = "相机启动失败：${e.message}"
        } }, mainExecutor)
    }

    internal val exposureKeys = setOf(
        Settings.MANUAL, Settings.ISO, Settings.SHUTTER, Settings.WHITE_BALANCE,
        Settings.METERING, Settings.HIGHLIGHT, Settings.FLICKER, Settings.FILM_ISO,
        Settings.FOCUS, Settings.FOCUS_DISTANCE, Settings.PEAKING, Settings.FLASH, Settings.FLASH_FILL,
    )

    // ----- focus ------------------------------------------------------------

    internal fun focusMode() = store[Settings.FOCUS].toInt().coerceIn(0, 2)

    /** Closest focus in diopters (1 / metres); 0 means a fixed-focus lens. */
    internal fun minFocusDiopters(): Float = boundInfo?.let {
        Camera2CameraInfo.from(it).getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
    } ?: 0f

    /** Manual focus distance in diopters, or null when autofocus runs. */
    internal fun manualFocusDiopters(): Float? =
        if (focusMode() == 2 && minFocusDiopters() > 0f) store[Settings.FOCUS_DISTANCE] * minFocusDiopters() else null

    internal fun focusLabel(): String {
        val d = manualFocusDiopters() ?: return ""
        val calibrated = boundInfo?.let {
            Camera2CameraInfo.from(it).getCameraCharacteristic(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)
        } != CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED
        return when {
            d < 0.02f -> "∞"
            !calibrated -> "%.0f%%".format(store[Settings.FOCUS_DISTANCE] * 100) // no real distance scale
            1 / d >= 1f -> "%.1f m".format(1 / d)
            else -> "%.0f cm".format(100 / d)
        }
    }

    internal fun updateFocusControls() {
        val mode = focusMode()
        val adjustable = minFocusDiopters() > 0f
        mfRow.visibility = if (mode == 2) View.VISIBLE else View.GONE
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        focusRail.visibility = if (landscape && mode == 2) View.VISIBLE else View.GONE
        focusRail.isEnabled = adjustable
        focusRail.value = store[Settings.FOCUS_DISTANCE]
        focusRail.label = if (adjustable) focusLabel() else "定焦镜头"
        focusRail.peaking = store.flag(Settings.PEAKING)
        focusSeek.isEnabled = adjustable
        focusSeek.progress = (store[Settings.FOCUS_DISTANCE] * 1000).roundToInt()
        distanceLabel.text = if (adjustable) focusLabel() else "定焦镜头"
        Style.active(peakButton, store.flag(Settings.PEAKING))
        viewfinder.peaking = mode == 2 && store.flag(Settings.PEAKING)
    }

    internal fun cycleFocusMode() {
        camera?.cameraControl?.cancelFocusAndMetering() // drop any AF lock before switching
        zsl?.unlockFocus()
        overlay.hideFocus()
        store[Settings.FOCUS] = ((focusMode() + 1) % 3).toFloat()
    }

    internal fun recipeText(filmOn: Boolean, printOn: Boolean, stock: String, paper: String, lut: Int) =
        org.photoall.film.settings.LookFamilies.recipeText(filmOn, printOn, stock, paper, lut)

    internal fun filmName() = FilmEngine.filmStocks[store["film"].toInt().coerceIn(0, FilmEngine.filmStocks.lastIndex)]

    /** The film as shown (an Archive legendary film's own cartridge, "lab:-101"); [filmName] stays the engine stock it is based on. */
    internal fun shownFilm() = org.photoall.film.settings.FilmLab.stockName(store) ?: filmName()

    internal fun manualExposure(chars: Camera2CameraInfo): Exposure {
        val isoRange = chars.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val timeRange = chars.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        var iso = Settings.iso(store[Settings.ISO])
        var ns = (Settings.shutterSeconds(store[Settings.SHUTTER]) * 1e9).toLong()
        if (isoRange != null) iso = iso.coerceIn(isoRange.lower, isoRange.upper)
        if (timeRange != null) ns = ns.coerceIn(timeRange.lower, timeRange.upper)
        return Exposure(ns, iso)
    }

    // ----- the shutter up: a long hold on the exposure bar swaps the two rows ---------------

    internal val layoutPrefs by lazy { getSharedPreferences("camera_layout", MODE_PRIVATE) }

    internal fun shutterHigh() = layoutPrefs.getBoolean("shutter_high", false)

    /**
     * Upright, the shutter sat at the very foot of the screen, out of easy reach for some
     * hands: three seconds' hold on the exposure bar puts the shutter row where the bar was
     * and the bar at the foot; another hold puts them back. Kept.
     */
    internal fun toggleShutterHigh() {
        if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) return
        val now = !shutterHigh()
        layoutPrefs.edit().putBoolean("shutter_high", now).apply()
        haptics.play(Haptics.Event.LOCKED)
        android.widget.Toast.makeText(this,
            if (now) "快门已上移，曝光条在最下面（点「曝光」收放）；再长按曝光条 3 秒换回" else "快门已回到最下面",
            android.widget.Toast.LENGTH_SHORT).show()
        attachLayout()
        updateLabels()
    }

    /** Live readout from the phone's 3A (every few frames). */
    internal fun showLive(e: Exposure) {
        if (store.flag(Settings.MANUAL)) return // updateLabels shows the fixed values
        overlay.rfSeconds = e.timeNs / 1e9
        overlay.rfMeter = null
        val film = exposure?.let { it.filmRules && it.filmIso > 0 } == true
        overlay.info = "ISO %d · %s".format(e.iso, Settings.secondsLabel(e.timeNs / 1e9)) +
            if (film) " · 胶片 ISO ${exposure?.filmIso}" else ""
    }

    /**
     * Exposure, white balance and focus requests, all through [FilmExposure]: the phone's
     * own 3A meters, film rules (when on) steer it. Always a known sRGB tone curve and
     * the lens shading map the DNG needs.
     */
    internal fun applyCameraOptions() {
        val info = boundInfo ?: return
        val controller = exposure ?: return
        val chars = Camera2CameraInfo.from(info)
        updateFocusControls()
        val wb = store[Settings.WHITE_BALANCE].toInt()
        controller.systemTone = systemToneWanted()
        // a lens's JPEG: the phone's own camera decides everything, only a LUT after it
        controller.systemLook = lensJpeg
        controller.filmRules = store.flag(Settings.SOFT_3A) && !lensJpeg
        controller.metering = store[Settings.METERING].toInt()
        controller.highlightProtect = store.flag(Settings.HIGHLIGHT)
        controller.antibanding = store[Settings.FLICKER].toInt()
        controller.evStops = sensorEv()
        syncFinderEv()
        controller.filmIso = if (store.flag(Settings.FILM_ISO) && !lensJpeg) Settings.filmIso(filmName()) else 0
        controller.manual = if (store.flag(Settings.MANUAL)) manualExposure(chars) else null
        controller.fixedKelvin = Settings.whiteBalanceKelvin(wb, filmName())
        controller.awbPreset = when (wb) {
            1 -> if (Settings.whiteBalanceKelvin(1, filmName())!! < 4000) CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT
                else CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
            2 -> CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
            3 -> CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            4 -> CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT
            5 -> CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
            6 -> CaptureRequest.CONTROL_AWB_MODE_SHADE
            else -> CaptureRequest.CONTROL_AWB_MODE_AUTO
        }
        controller.focusDiopters = manualFocusDiopters()
        // in the tour's flash step the modes are only shown: the fill light stays dark
        controller.steadyLight = if (flashMode() == Settings.FLASH_STEADY && !coachFlashDemo) store[Settings.FLASH_FILL] else null
        controller.push()
        updateLabels()
    }

    internal var options: List<LensOption> = emptyList()

    internal val lensButtons = mutableListOf<Pair<LensOption, LensButton>>()

    /** The main lens's 35 mm equivalent: lens buttons show focal lengths from it. */
    internal var referenceMm = 0f

    /** One round button per real lens, labelled with its 35 mm equivalent focal length. */
    internal fun buildZoomButtons() {
        lensRow.removeAllViews()
        lensButtons.clear()
        val provider = provider ?: return
        referenceMm = mainCamera(lenses(provider))?.let { equivalentMm(it) } ?: 0f
        // the phone's lenses, the user's own focal lengths among them, less the ones unticked (焦段)
        options = runCatching { shownOptions(lensOptions(provider)) }.getOrElse { lensOptions(provider) }
        for (option in options) {
            val b = LensButton(this).apply { setOnClickListener { selectLens(option) } }
            // small enough to leave the picture alone, still a fair touch target with the gaps
            lensRow.addView(b, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(3); marginEnd = dp(3) })
            lensButtons += option to b
        }
        applyTurn(animate = false)
        facingButton.contentDescription = if (front) "切换到后置镜头" else "切换到前置镜头"
        updateZoom()
    }

    // ===== focal lengths: the phone's lenses, the user's own, which show =========================

    internal var zoomBarFrom = 1f

    internal var zoomBarStop = -1

    internal val hideZoomBar = Runnable {
        zoomBar.animate().alpha(0f).setDuration(180).withEndAction { zoomBar.visibility = View.GONE }.start()
        for (v in listOf(lensRow, facingButton)) { v.visibility = View.VISIBLE; v.animate().alpha(1f).setDuration(220).start() }
    }

    /**
     * The zoom last asked of CameraX by a pinch or the ruler: its zoomState takes a frame or
     * more to follow, and the fingers often lift before it has (the RAW / JPEG choice then saw
     * the old zoom: back at 1x it stayed JPEG until the 1x button was tapped). Cleared on bind.
     */
    internal var zoomAsked: Float? = null

    // ----- capture ----------------------------------------------------------

    /** A capture (single frame or burst) is running; the shutter waits for it. */
    internal var capturing = false
        set(value) {
            if (field == value) return
            field = value
            if (value) cameraLife.hold() else cameraLife.release()
            // a change of look that came during the shot (dark mode, display size, font):
            // the screen is made anew now that the shot is safe
            if (!value && recreatePending) main.post { if (!isFinishing && !isDestroyed) recreate() }
            if (!value) rebindPending?.let { from ->
                main.post {
                    if (!isFinishing && !isDestroyed && !capturing && rebindPending == from) {
                        rebindPending = null
                        trail("拍完，执行推迟的重连（来自 $from）")
                        bindCameraNow()
                    }
                }
            }
        }

    /**
     * Changes the system would relaunch the screen for (dark mode, display size, font size,
     * language, a fold): handled here instead, so a relaunch never closes the camera on a
     * shot still being taken (ImageCaptureException: Camera is closed, OPPO). The screen is
     * recreated by hand, at once, or once the shot in flight is saved.
     */
    internal var seenConfig: android.content.res.Configuration? = null

    internal var recreatePending = false

    /**
     * CameraX's lifecycle: the activity's, except that it stays started while a shot is still
     * being taken. Leaving the app (or the screen) mid-shot then lets the shot finish and be
     * saved, instead of the camera closing on it (ImageCaptureException: Camera is closed).
     */
    internal inner class CameraLife : androidx.lifecycle.LifecycleOwner {
        private val registry = androidx.lifecycle.LifecycleRegistry(this)
        override val lifecycle: androidx.lifecycle.Lifecycle get() = registry
        private var holds = 0
        private var wanted = androidx.lifecycle.Lifecycle.State.INITIALIZED

        init {
            this@CameraActivity.lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, event ->
                wanted = event.targetState
                apply()
            })
        }

        fun hold() { holds++ }

        fun release() {
            holds = maxOf(0, holds - 1)
            apply()
        }

        private fun apply() {
            if (registry.currentState == androidx.lifecycle.Lifecycle.State.DESTROYED) return
            val target = if (holds > 0 && wanted != androidx.lifecycle.Lifecycle.State.DESTROYED &&
                !wanted.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) androidx.lifecycle.Lifecycle.State.STARTED else wanted
            if (target != androidx.lifecycle.Lifecycle.State.INITIALIZED) registry.currentState = target
        }
    }

    internal val cameraLife by lazy { CameraLife() }

    /**
     * Captures DNGs one after another into [files], then reports (null = success). A
     * non-null [exposures] entry is held on the sensor first, and the frame is taken once
     * the viewfinder reports it (or after a timeout).
     */
    /**
     * One shot's guard. Each step of the shot (frame asked for, exposure started, frame
     * saved) is written down as the report's last step and re-arms a timer; a camera that
     * never answers (seen on an OPPO with a MediaTek chip: the shutter moved, no picture
     * came and every later press was refused) ends the shot after the timer instead of
     * holding the shutter forever. Whatever comes back from the camera after that is ignored.
     */
    internal var activeWatch: ShotWatch? = null

    internal inner class ShotWatch(private val onTimeout: (String) -> Unit) {
        private val over = java.util.concurrent.atomic.AtomicBoolean(false)

        /** The camera is known gone: no point waiting out the timer. */
        fun fireNow() { main.removeCallbacks(timeout); timeout.run() }
        private var last = ""
        private val timeout = Runnable {
            if (!over.compareAndSet(false, true)) return@Runnable
            org.photoall.film.CrashReport.stage("拍摄超时：$last")
            onTimeout(last)
        }

        fun step(what: String, waitMs: Long) {
            if (over.get()) return
            activeWatch = this
            crashSeen = false
            last = what
            org.photoall.film.CrashReport.stage(what)
            main.removeCallbacks(timeout)
            main.postDelayed(timeout, waitMs)
        }

        val live get() = !over.get()

        /** True the first time: the shot is this caller's to finish. */
        fun end(): Boolean {
            main.removeCallbacks(timeout)
            return over.compareAndSet(false, true)
        }
    }

    internal var flashDock: org.photoall.film.ui.FlashDock? = null

    internal var flashAnchor = android.graphics.PointF() // the flash button's centre, on the picture

    internal val closeFlashSoon = Runnable { closeFlashModes() }

    internal val flashBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closeFlashModes()
    }

    internal var studioSheet: org.photoall.film.ui.Sheet? = null

    /**
     * 调参台: opened from the tools; asked from there for a RAW of the main camera, the next
     * RAW shot is copied for it and the bench opens again on it (the shot is kept as usual).
     */
    /** Asked from the home screen (see [EXTRA_RAW_FOR]): taken once the camera knows whether it shoots RAW. */
    internal var askedRawFor: String? = null

    /** Who waits for the next RAW shot: 调参台 (null: nobody). */
    @Volatile internal var rawFor: String? = null
    internal val tuneBench = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode != org.photoall.film.gallery.TuneActivity.RESULT_SHOOT) return@registerForActivityResult
        if (!rawCapture) {
            android.widget.Toast.makeText(this, "调参台要用 RAW：先在设置里打开「RAW（DNG）拍摄」，或从相册选一张", android.widget.Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        rawFor = RAW_FOR_TUNE
        applyFinderTone()
        android.widget.Toast.makeText(this, "拍一张 RAW，拍完自动回到调参台", android.widget.Toast.LENGTH_LONG).show()
    }

    /**
     * Long press on the tools capsule: the presets float up beside it; without lifting the
     * finger, slide onto one and let go to put it on (or onto 「管理预设」 to open the page).
     * Let go anywhere else and nothing changes. A plain tap still opens the tools.
     */
    internal val presetPeekTouch = object : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var peek: FrameLayout? = null
        private var rows: List<Pair<View, () -> Unit>> = emptyList()
        private var hovered: View? = null
        private var longPressed = false
        /** A finger down on the key and not dragged off: its lift is a tap (whatever the view's pressed state did meanwhile). */
        private var tapping = false
        private val slop by lazy { android.view.ViewConfiguration.get(this@CameraActivity).scaledTouchSlop }
        private var anchor: View? = null
        private val longPress = Runnable { anchor?.let { open(it) } }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: android.view.MotionEvent): Boolean {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; longPressed = false; anchor = v; tapping = true
                    v.isPressed = true
                    main.postDelayed(longPress, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (longPressed) hover(e.rawX, e.rawY)
                    else if (Math.hypot((e.rawX - downX).toDouble(), (e.rawY - downY).toDouble()) > slop * 2) {
                        // a drag that is not a long press: no tap either, as before
                        main.removeCallbacks(longPress); v.isPressed = false; tapping = false
                    }
                }
                android.view.MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    v.isPressed = false
                    // held this long by the finger itself (the events' own times): just after the
                    // camera opens the app can be busy, the lift arrives late and the peek opened
                    // on a quick tap, which then did nothing
                    val quick = e.eventTime - e.downTime < android.view.ViewConfiguration.getLongPressTimeout()
                    if (longPressed) {
                        val pick = rows.firstOrNull { it.first === hovered }?.second
                        close()
                        if (pick != null) pick() else if (quick && tapping) v.performClick()
                    } else if (tapping) v.performClick()
                    tapping = false
                }
                android.view.MotionEvent.ACTION_CANCEL -> { main.removeCallbacks(longPress); v.isPressed = false; tapping = false; close() }
            }
            return true
        }

        private fun open(v: View) {
            if (isFinishing || !v.isAttachedToWindow) return
            longPressed = true
            v.isPressed = false
            v.parent?.requestDisallowInterceptTouchEvent(true)
            haptics.play(Haptics.Event.LOCKED)
            coach?.event("tools")
            val root = window.decorView as? FrameLayout ?: return
            val presets = Presets.list(this@CameraActivity).take(6)
            val card = LinearLayout(this@CameraActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(Space.S), dp(Space.S), dp(Space.S), dp(Space.S))
                background = Style.surface(this@CameraActivity, fill = Style.SURFACE, radiusDp = 18f, stroke = Style.HAIRLINE)
                elevation = dp(10).toFloat()
            }
            card.addView(TextView(this@CameraActivity).apply {
                text = if (presets.isEmpty()) "还没有预设" else "滑到预设上松开即换上"
                textSize = 11f; setTextColor(Style.TEXT_3)
                setPadding(dp(Space.M), dp(Space.XS), dp(Space.M), dp(Space.S))
            })
            val made = mutableListOf<Pair<View, () -> Unit>>()
            fun row(title: String, detail: String?, accent: Boolean, swatch: Map<String, Float>? = null, action: () -> Unit) {
                val r = LinearLayout(this@CameraActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setPadding(dp(Space.S), dp(Space.S), dp(Space.M), dp(Space.S))
                    if (swatch != null) addView(PresetSwatch(presetStock(swatch)), LinearLayout.LayoutParams(dp(22), dp(30)).apply { marginEnd = dp(10) })
                }
                val texts = LinearLayout(this@CameraActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(this@CameraActivity).apply {
                        text = title; textSize = 15f; typeface = Style.medium
                        setTextColor(if (accent) Style.ACCENT else Style.TEXT)
                        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    detail?.let { d -> addView(TextView(this@CameraActivity).apply {
                        text = d; textSize = 11f; setTextColor(Style.TEXT_2)
                        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    }) }
                }
                r.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(r, LinearLayout.LayoutParams(-1, -2))
                made += r to action
            }
            for (preset in presets) row(preset.name, presetSummary(preset.values), false, preset.values) {
                val changed = Presets.apply(preset, store)
                org.photoall.film.settings.Recipe.setFrom(this@CameraActivity, preset.created)
                haptics.play(Haptics.Event.SEGMENT)
                status.text = (if (changed == 0) "已经是预设「${preset.name}」" else "已换上预设「${preset.name}」") +
                    (Presets.lutNote?.let { "；$it" } ?: "")
            }
            row(if (presets.isEmpty()) "存当前设置为预设…" else "管理预设…", null, true) { showPresets() }
            rows = made
            hovered = null
            val layer = FrameLayout(this@CameraActivity)
            val w = minOf(dp(260), root.width - dp(24))
            layer.addView(card, FrameLayout.LayoutParams(w, -2))
            root.addView(layer, FrameLayout.LayoutParams(-1, -1))
            peek = layer
            // beside the capsule: below it when there is room, else above; kept on screen
            val at = IntArray(2); v.getLocationInWindow(at)
            card.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.AT_MOST))
            val h = card.measuredHeight
            val below = at[1] + v.height + dp(8)
            val y = if (below + h <= root.height - dp(12)) below else (at[1] - h - dp(8)).coerceAtLeast(dp(12))
            val x = at[0].coerceIn(dp(12), maxOf(dp(12), root.width - w - dp(12)))
            card.x = x.toFloat(); card.y = y.toFloat()
            card.pivotX = (at[0] + v.width / 2f - x).coerceIn(0f, w.toFloat())
            card.pivotY = if (y >= below) 0f else h.toFloat()
            card.alpha = 0f; card.scaleX = 0.92f; card.scaleY = 0.92f
            card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }

        private fun hover(x: Float, y: Float) {
            val at = IntArray(2)
            val over = rows.firstOrNull { (r, _) ->
                r.getLocationOnScreen(at)
                x >= at[0] && x < at[0] + r.width && y >= at[1] && y < at[1] + r.height
            }?.first
            if (over === hovered) return
            hovered?.background = null
            hovered = over
            over?.background = Style.surface(this@CameraActivity, fill = Style.SURFACE_2, radiusDp = 12f)
            if (over != null) haptics.play(Haptics.Event.TICK)
        }

        private fun close() {
            val layer = peek ?: return
            peek = null; rows = emptyList(); hovered = null; longPressed = false
            layer.animate().alpha(0f).setDuration(120).withEndAction { (layer.parent as? android.view.ViewGroup)?.removeView(layer) }.start()
        }
    }

    /** A film's label as a small swatch (its box colours and ISO); a plain one without film. */
    internal inner class PresetSwatch(stock: String?) : View(this@CameraActivity) {
        private val look = stock?.let { org.photoall.film.ui.FilmLabel.of(it) }
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val r = android.graphics.RectF()
        override fun onDraw(c: android.graphics.Canvas) {
            val d = resources.displayMetrics.density
            r.set(0f, 0f, width.toFloat(), height.toFloat())
            val rad = 7 * d
            if (look == null) {
                p.color = Style.SURFACE_2; c.drawRoundRect(r, rad, rad, p)
                p.color = Style.TEXT_3; p.strokeWidth = 1.5f * d
                c.drawLine(width * 0.32f, height / 2f, width * 0.68f, height / 2f, p)
                return
            }
            p.color = look.base; c.drawRoundRect(r, rad, rad, p)
            c.save(); val clip = android.graphics.Path().apply { addRoundRect(r, rad, rad, android.graphics.Path.Direction.CW) }; c.clipPath(clip)
            p.color = look.band; c.drawRect(0f, height * 0.56f, width.toFloat(), height * 0.80f, p)
            c.restore()
            p.color = look.ink; p.textAlign = android.graphics.Paint.Align.CENTER
            p.typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
            p.textSize = 11 * d
            c.drawText(look.iso.ifEmpty { "·" }, width / 2f, height * 0.44f, p)
        }
    }

    // ===== 预设 · 扫码导入: the scanner grows from its key; back here the new preset slides in =========

    /** When the scanner was opened (0: not since): presets made after it are the ones it brought. */
    internal var scanOpenedAt = 0L

    /** The presets sheet's own redraw while it is open. */
    internal var presetsRefresh: (() -> Unit)? = null

    /** A preset just brought in (scanned or pasted): its row comes in lit, once. */
    internal var newlyImported: String? = null

    /**
     * The still, upright, decoded no larger than the develop needs (a power-of-two step
     * down to at least the working long edge): a 50 MP JPEG decoded whole and turned is
     * ~400 MB, enough for the system to end the app on some phones.
     */
    /**
     * A JPEG — any lens but the main camera's RAW — is not developed by the engine: it is a
     * finished picture already, and the film's spectral development is for the sensor's own
     * light. With 「JPEG 套用引擎 LUT」 the engine's film look for these settings, distilled into
     * a 65³ LUT (the viewfinder's look, finer), is laid over it on the CPU; off, it goes as it came.
     * Engine thread.
     */
    /** The local tone compression an imported RAW gets (ImportActivity), for the camera's own RAW too. */
    /** Single-frame RAW skips exposure fusion (0.0) to match spektrafilm contrast and avoid highlight halos; HDR+ still uses HDR_TONE. */
    internal val IMPORT_LOCAL_TONE = 0.0f

    // ----- the roll: frames counted according to the active film format (36 / 72 / 16 / 12 / 10 / 8) ----

    internal val rollPrefs by lazy { getSharedPreferences("roll", MODE_PRIVATE) }

    // ----- the shooting-settings sheet -------------------------------------------------

    /** Miniature aspect-ratio wireframe icon drawn for each film format card inside the expanded 画幅 tile. */
    internal inner class FormatWireframeView(private val spec: Settings.FormatSpec, initialActive: Boolean) : View(this@CameraActivity) {
        private val strokeP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 1.6f * resources.displayMetrics.density
        }
        private val fillP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
        var active = initialActive
            set(v) { if (field != v) { field = v; invalidate() } }
        override fun onDraw(c: android.graphics.Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 2f || h <= 2f) return
            val pad = 3f * resources.displayMetrics.density
            val maxW = w - pad * 2f; val maxH = h - pad * 2f
            val aspect = spec.longMm / spec.shortMm
            val rw: Float; val rh: Float
            if (maxW / maxH > aspect) { rh = maxH; rw = rh * aspect } else { rw = maxW; rh = rw / aspect }
            val l = (w - rw) * 0.5f; val t = (h - rh) * 0.5f
            val r = 2.5f * resources.displayMetrics.density
            fillP.color = if (active) (Style.ACCENT and 0x00ffffff or 0x33000000) else 0x12ffffff
            strokeP.color = if (active) Style.ACCENT else Style.TEXT_3
            c.drawRoundRect(l, t, l + rw, t + rh, r, r, fillP)
            c.drawRoundRect(l, t, l + rw, t + rh, r, r, strokeP)
        }
    }

    // ----- the film sheet ------------------------------------------------------------------

    // ----- 拍摄录屏 and the viewfinder's tone ----------------------------------------------------

    internal val reelConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            val b = windowManager.currentWindowMetrics.bounds
            org.photoall.film.reel.Reel.start(this, result.resultCode, data, b.width(), b.height(), resources.displayMetrics.densityDpi)
        } else status.text = "没有开始录屏"
    }

    internal val notePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** The film loaded in the 3D camera back (or that scene skipped): the roll is in either way. */
    internal val loadScene = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val index = result.data?.getIntExtra(org.photoall.film.ui.CameraBackActivity.EXTRA_INDEX, -1) ?: -1
        if (index >= 0) filmWall?.onLoaded?.invoke(index)
    }

    internal fun toggleReel() {
        val reel = org.photoall.film.reel.Reel
        if (reel.state.running) {
            reel.stop(this)
            return
        }
        applyFinderTone()
        // the notification says when a clip is saved (nothing is drawn on the screen being recorded)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notePermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        reelConsent.launch(reel.consentIntent(this))
    }

    /** The viewfinder's softness and saturation, and the recording's seconds, from the settings. */
    /** The viewfinder's linear gain as the RAW develop will expose ([finderDevelop]), smoothed. */
    @Volatile internal var finderGain = 0f

    /**
     * The viewfinder exposed as the photo will be. A RAW develop meters the frame (centre-
     * weighted mean to 0.184, lifting only: never below the exposure it was shot at); the
     * viewfinder showed the phone's own auto exposure, often a stop brighter or darker. The
     * same meter on the viewfinder ([PreviewMeter.mean], the preview being the sensor's light
     * under a plain sRGB curve) gives the same gain, where the RAW is lifted. Where it is not
     * (a bright frame), the RAW stays as shot: about [FINDER_RAW_UNDER] of the viewfinder's
     * brightness on this phone's logs. Only for a RAW with the film shown; analysis thread.
     */
    internal fun finderDevelop(mean: Float) {
        val plainRawShoot = rawFor != null || askedRawFor != null
        // Manual exposure: do NOT auto-lift the viewfinder against the user's chosen ISO/shutter!
        if (plainRawShoot || !rawCapture || !store.flag(Settings.FINDER_LUT) || store.flag(Settings.MANUAL) || mean <= 0f) {
            finderGain = 0f; viewfinder.develop = 0f
            meter?.displayGain = Math.pow(2.0, (viewfinder.filmEv + viewfinder.exposure).toDouble()).toFloat() * viewfinder.gain
            return
        }
        val target = (maxOf(0.184f / mean, FINDER_RAW_UNDER) * Math.pow(2.0, store[Settings.RAW_EV].toDouble()).toFloat())
            .coerceIn(1f / 8, 16f)
        // eased in stops, so the picture does not pump as the meter moves
        val now = finderGain
        finderGain = if (now <= 0f) target else Math.pow(2.0, 0.7 * log2(now.toDouble()) + 0.3 * log2(target.toDouble())).toFloat()
        viewfinder.develop = finderGain
        meter?.displayGain = finderGain * Math.pow(2.0, (viewfinder.filmEv + viewfinder.exposure).toDouble()).toFloat()
    }

    internal fun applyFinderTone() {
        val plainRawShoot = rawFor != null || askedRawFor != null
        if (plainRawShoot || !rawCapture || !store.flag(Settings.FINDER_LUT)) { finderGain = 0f; viewfinder.develop = 0f }
        viewfinder.soften = store[Settings.FINDER_SOFT]
        viewfinder.saturation = if (plainRawShoot) 1f else store[Settings.FINDER_SAT]
        viewfinder.grain = if (plainRawShoot) 0f else store[Settings.FINDER_GRAIN]
        syncFinderEv()
        // Plain viewfinder when shooting a reference RAW for 调参台; otherwise show film LUT when enabled
        val showLut = !plainRawShoot && store.flag(Settings.FINDER_LUT) && (rawCapture || store.flag(Settings.JPEG_LUT))
        viewfinder.setLut(if (showLut) lastLut else null, 33)
        syncRecButton()
        org.photoall.film.reel.Reel.before = store[Settings.REEL_BEFORE]
        org.photoall.film.reel.Reel.after = store[Settings.REEL_AFTER]
    }

    /** 录屏: a pill with a dot, red while recording. */
    internal val recButton by lazy {
        TextView(this).apply {
            text = "● 录屏"
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(Space.S), 0, dp(Space.S), 0)
            contentDescription = "拍摄录屏：开启后每次按快门保存前后的视频"
            setOnClickListener { toggleReel() }
            syncRecButton(this)
        }
    }

    internal fun syncRecButton(b: TextView = recButton) {
        val allowed = store.flag(Settings.REEL_ON)
        b.visibility = if (allowed) View.VISIBLE else View.GONE
        // turned off while recording: stop it
        if (!allowed && org.photoall.film.reel.Reel.state.running) org.photoall.film.reel.Reel.stop(this)
        val on = org.photoall.film.reel.Reel.state.running
        b.text = if (on) "● 录屏中" else "● 录屏"
        b.setTextColor(if (on) 0xffffffff.toInt() else Style.TEXT)
        b.background = Style.surface(this, fill = if (on) 0xffd23a2a.toInt() else Color.TRANSPARENT, radiusDp = 14f,
            stroke = if (on) 0 else Style.HAIRLINE)
    }

    // 经典's landscape is the same as every style's now (its glass, no film body)
    internal fun filmBodyActive() = false

    // ----- the landscape film body (相机拟物) -----------------------------------------------------

    internal val bodyPrefs by lazy { getSharedPreferences("filmbody", MODE_PRIVATE) }

    internal val asaSteps = listOf(0, 3, 6, 9, 12, 15, 18) // ISO 100 .. 6400 in the store's thirds

    internal val lensBarrel by lazy {
        org.photoall.film.ui.LensBarrel(this).apply {
            aperture = bodyPrefs.getInt("aperture", 4)
            onTick = { strong -> haptics.play(if (strong) Haptics.Event.STOP else Haptics.Event.TICK) }
            onAperture = { i -> bodyPrefs.edit().putInt("aperture", i).apply(); applyBodyExposure() }
            onFocus = { pos -> applyBodyFocus(pos) }
        }
    }

    internal val rewindCrank by lazy {
        org.photoall.film.ui.RewindCrank(this).apply {
            onTurn = {
                haptics.play(Haptics.Event.TICK)
                turns += 1
                if (turns >= 3) {
                    // the roll is back in its cartridge: a fresh one is loaded, wound to frame 1
                    turns = 0
                    // the roll is back in its cartridge: to the wall for the next one
                    bodyPrefs.edit().putBoolean("loaded", false).apply()
                    haptics.play(Haptics.Event.STOP)
                    showFilmWall()
                }
            }
        }
    }

    internal val cartridge by lazy { org.photoall.film.ui.Cartridge(this).apply { onTap = { showFilmWall() } } }

    internal val lightMeter by lazy { org.photoall.film.ui.LightMeter(this) }

    internal val speedDial by lazy {
        org.photoall.film.ui.SpeedDial(this).apply {
            onTick = { strong -> haptics.play(if (strong) Haptics.Event.LIMIT else Haptics.Event.TICK) }
            onSpeed = { i ->
                if (!store.flag(Settings.MANUAL)) applyBodyExposure() // the first turn takes exposure off automatic
                store[Settings.SHUTTER] = (9 + 3 * i).toFloat()
            }
            onAsa = {
                val next = (bodyPrefs.getInt("asa", 2) + 1) % asaSteps.size
                bodyPrefs.edit().putInt("asa", next).apply()
                haptics.play(Haptics.Event.TICK)
                applyBodyExposure()
            }
        }
    }

    internal val frameCounter by lazy { org.photoall.film.ui.FrameCounter(this) }

    internal val windLever by lazy {
        org.photoall.film.ui.WindLever(this).apply {
            onTick = { strong -> haptics.play(if (strong) Haptics.Event.STOP else Haptics.Event.TICK) }
            onWound = {
                val frame = bodyPrefs.getInt("frame", 1)
                if (frame >= 36) status.text = "这卷 36 张拍完了：摇三圈倒片摇把"
                else {
                    bodyPrefs.edit().putInt("frame", frame + 1).putBoolean("cocked", true).apply()
                    cartridge.wind()
                    syncFilmBody()
                }
            }
        }
    }

    internal var meterShownAt = 0L

    internal var filmWall: org.photoall.film.ui.FilmWall? = null

    /**
     * Engine thread: with 拍摄时直接套用 on, a second copy of the shot in the chosen border,
     * numbered with this frame of the roll. The original is saved as usual either way.
     */
    internal fun saveFramed(bitmap: Bitmap, name: String, quality: Int, description: String, shot: ShotInfo?, film: String) {
        if (!store.flag(Settings.FRAME_AUTO)) return
        // the design made in the album's border editor
        val design = org.photoall.film.gallery.FrameDesign.load(this)
        if (design.empty) return
        runCatching {
            val data = org.photoall.film.gallery.FrameDesigner.data(this, shot, description, film, rollFrame() + 1, System.currentTimeMillis())
            val framed = org.photoall.film.gallery.FrameDesigner.render(bitmap, design, data, maxLong = 8192)
            Photos.saveJpeg(this, framed, name.removeSuffix(".jpg") + "_frame.jpg", quality,
                "$description · 边框 ${design.border.label}", shot, private = store.flag(Settings.PRIVATE_PHOTOS))
            framed.recycle()
        }.onFailure { Log.w(TAG, "framed copy", it) }
    }

    /** What happens to a shot: a film is developed; without one the RAW is only processed. */
    internal fun work() = if (store.flag(Settings.FILM_ON)) "冲洗" else "处理"

    internal fun failed(exception: ImageCaptureException) {
        Log.e(TAG, "capture failed", exception)
        // the screen was closed under the shot (left with back, or killed): not a fault to report
        val leaving = (isFinishing || isDestroyed) && exception.imageCaptureError == ImageCapture.ERROR_CAMERA_CLOSED
        if (!leaving) org.photoall.film.CrashReport.note(this, "拍摄失败（相机返回错误 ${exception.imageCaptureError}）",
            IllegalStateException(trailText(), exception))
        runOnUiThread {
            developing = maxOf(0, developing - 1)
            if (isDestroyed) {
                org.photoall.film.export.ExportQueue.cameraBusy = false
                return@runOnUiThread
            }
            status.text = "拍摄失败：${exception.message}"
            haptics.quiet = false
            haptics.play(Haptics.Event.ERROR)
        }
    }

    /**
     * The shutter as a camera runs it. When the sensor starts a frame (after any metering
     * pre-flash) the curtain shuts: the viewfinder blacks out, and a flash fires inside
     * that blackout. When the last frame's exposure time is over the curtain opens and the
     * clack is felt, the moment a real shutter's second curtain lands. Nothing vibrates
     * while the sensor is still exposing, so the clack cannot shake the photo.
     */
    internal var shotClacked = true

    internal val openCurtain = Runnable { clack() }

    internal fun exposureStarted(exposureMs: Long, last: Boolean) {
        val run = {
            org.photoall.film.reel.Reel.mark() // 拍摄录屏: this shot's seconds before and after
            curtain.close()
            shotFx.fire()
            main.removeCallbacks(openCurtain)
            // a burst keeps it black from the first frame to the end of the last; even at a
            // fast speed the view stays black a beat (an SLR's mirror is up longer than its
            // shutter is open): exposure + 120 ms
            if (last) main.postDelayed(openCurtain, exposureMs.coerceIn(0L, 4000L) + CURTAIN_SHUT + BLACKOUT)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run() else main.post(run)
    }

    /** A frame's exposure time in ms: the held one, else what the meter is giving. */
    internal fun frameMs(held: Exposure?): Long =
        ((held ?: exposure?.held ?: exposure?.live)?.timeNs ?: 16_666_667L) / 1_000_000L

    internal fun clack() {
        main.removeCallbacks(openCurtain)
        shotClacked = true
        curtain.open()
        shutterTaken()
    }

    /** Every frame of the shot is taken: the motor may move again, and says so. */
    internal var lastShutterHaptic = 0L

    internal fun shutterTaken() {
        haptics.quiet = false
        val now = SystemClock.uptimeMillis()
        if (now - lastShutterHaptic < 300) return // taken and done both report one shot
        lastShutterHaptic = now
        haptics.play(Haptics.Event.SHUTTER)
    }

    internal fun loadLatestThumbnail() {
        engineThread.later {
            // Always replace: the shown photo may have been deleted, or the album emptied.
            val thumb = Photos.list(this).firstOrNull()?.let { latest ->
                Photos.thumbnail(this, latest)
            }
            runOnUiThread { thumbnail.setImageBitmap(thumb) }
        }
    }

    // ----- views ------------------------------------------------------------

    internal fun isShutterReady() = ::shutter.isInitialized
    internal fun isBlindBoxPillReady() = ::blindBoxSavePill.isInitialized

    companion object {
        /** Frames stacked for a still that is not RAW (see Stack): eight halved the noise of one on the S23 Ultra 3x. */
        internal const val STACK_FRAMES = 6
        const val RAW_FOR_TUNE = "tune"
        /** From the home screen: 调参台 ([RAW_FOR_TUNE]) waits for a RAW shot here. */
        const val EXTRA_RAW_FOR = "raw_for"
        /** Zoomed this far on the main camera, a telephoto's reach: the shot goes to JPEG (see settleZoomLens). */
        internal const val TELE_FROM = 1.8f
        internal const val TURN_OUT = 150L // the controls draw back
        internal const val TURN_IN = 320L  // the new controls come in
        internal const val CURTAIN_SHUT = 0L  // the blackout is instant
        internal const val BLACKOUT = 120L    // the least time the view stays black

        internal const val TAG = "FilmCamera"
        /**
         * A RAW against the viewfinder at the same exposure, in brightness: Galaxy S23 Ultra
         * shots of 5 Dec 2026 read 0.39-0.77 (the RAW's key over the viewfinder's).
         */
        internal const val FINDER_RAW_UNDER = 0.55f
        /** Stills (JPEG or RAW) are taken at most this large (see bindCamera). */
        internal const val MAX_STILL_PIXELS = 26_000_000L
        internal const val LANDSCAPE_RAIL_DP = 88
        internal const val ROLL_LENGTH = 36
        // Recipe-only entries next to the engine parameters (never sent to the engine).
        internal const val LUT_KEY = "app.lut"
        /** In a shot's recipe: 1 when its photo is to be turned left-right (前置镜像). */
        internal const val MIRROR_KEY = "app.mirror"
        internal const val LUT_STRENGTH_KEY = "app.lutstrength"
        /** In a shot's recipe: film format index (0..5) for final aspect crop. */
        internal const val FORMAT_KEY = Settings.FORMAT
        internal const val LAB_KEY = Settings.LAB
        const val EXTRA_FROM_BLIND_BOX = "from_blind_box"
        const val EXTRA_BLIND_BOX_TITLE = "blind_box_title"
        const val EXTRA_OPEN_PRESETS = "open_presets"
    }
}
