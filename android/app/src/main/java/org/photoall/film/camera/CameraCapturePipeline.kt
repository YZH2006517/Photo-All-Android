@file:OptIn(ExperimentalCamera2Interop::class)

package org.photoall.film.camera

import org.photoall.film.ui.Space
import android.Manifest
import android.content.Context.MODE_PRIVATE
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

/** Still, RAW (DNG), ZSL, burst HDR/stacking capture pipeline, and final develop/save completion. */

internal fun CameraActivity.lookChanged(old: android.content.res.Configuration, new: android.content.res.Configuration): Boolean {
    val c = old.diff(new)
    val look = android.content.pm.ActivityInfo.CONFIG_UI_MODE or android.content.pm.ActivityInfo.CONFIG_DENSITY or
        android.content.pm.ActivityInfo.CONFIG_FONT_SCALE or android.content.pm.ActivityInfo.CONFIG_LOCALE or
        android.content.pm.ActivityInfo.CONFIG_LAYOUT_DIRECTION or android.content.pm.ActivityInfo.CONFIG_COLOR_MODE
    return c and look != 0
}

internal fun CameraActivity.takePicture() {
    trail("按快门（相机${describe(camera?.cameraInfo?.cameraState?.value)}${if (rawCapture) " · RAW" else ""}${if (exposure?.plain == true) " · 最简参数" else ""}）")
    shutterAt = SystemClock.uptimeMillis()
    shutterRaw = rawCapture && zsl == null
    if (zsl == null && camera != null && !cameraOpen()) {
        val camState = camera?.cameraInfo?.cameraState?.value
        if (camState?.error?.code == CameraState.ERROR_CAMERA_DISABLED) {
            status.text = "相机被系统禁用：请检查系统隐私开关（关闭「禁止摄像头访问」）或应用权限"
            haptics.play(Haptics.Event.LIMIT)
            return
        }
        val state = describe(camState)
        status.text = "相机还没连上（$state），正在重新连接，请稍后再按"
        haptics.play(Haptics.Event.LIMIT)
        org.photoall.film.CrashReport.note(this, "按快门时相机没打开（$state）", IllegalStateException(lastStateText))
        bindCamera()
        return
    }
    if (filmBodyActive()) {
        if (!bodyPrefs.getBoolean("loaded", false)) { showFilmWall(); return }
        if (bodyPrefs.getInt("frame", 1) > 36) { haptics.play(Haptics.Event.LIMIT); status.text = "这卷拍完了：摇三圈倒片摇把"; return }
        if (!bodyPrefs.getBoolean("cocked", true)) {
            haptics.play(Haptics.Event.LIMIT)
            status.text = "快门未上弦：把过片扳手拖到底"
            return
        }
    }
    zsl?.let { return takeZsl(it) }
    val capture = capture ?: return
    if (capturing) {
        status.text = "上一张还在拍摄…"
        return
    }
    if (developing >= 2) {
        status.text = "还在${work()}前两张，稍等…"
        return
    }
    // A hold left on the sensor would make this shot meter from a frozen exposure.
    exposure?.held?.let { stale ->
        Log.w(TAG, "stale hold ${stale.label()} before a shot: released")
        exposure?.release()
        status.text = "曝光已恢复自动测光，请再按一次快门"
        return
    }
    if (filmBodyActive()) {
        bodyPrefs.edit().putBoolean("cocked", false).apply()
        syncFilmBody()
    }
    if (pickerOpen) closePicker()
    coach?.event("shot")
    ShutterSound.shot(this)
    capturing = true
    val shotRotation = shotDegrees() / 90
    shotClacked = false
    shutter.animate().scaleX(0.85f).scaleY(0.85f).setDuration(70).withEndAction {
        shutter.animate().scaleX(1f).scaleY(1f).setDuration(120)
    }
    // The curtain waits for the sensor (and for a flash's metering pre-flash): it closes
    // when the exposure really starts. See exposureStarted.
    // Freeze the recipe at the moment of the shot.
    val params = store.filmParams() // engine parameters only
    val recipe = params + (LUT_KEY to currentLut().first.toFloat()) + (LUT_STRENGTH_KEY to currentLut().second) +
        (MIRROR_KEY to if (front && store.flag(Settings.FRONT_MIRROR)) 1f else 0f) +
        (FORMAT_KEY to currentFormat().toFloat()) +
        (LAB_KEY to store[Settings.LAB])
    val options = DevelopOptions(maxLongEdge = store.longEdge, seed = Random.nextInt(), displayP3 = false)
    val quality = store[Settings.JPEG_QUALITY].toInt()
    val rawEv = store[Settings.RAW_EV]
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    developing++
    status.text = "${work()}中（$developing 张）…"
    // The still's exposure: as metered, unless an HDR burst is held darker (highlights
    // survive; merging cleans the shadows; the develop lifts them back) or the film ISO
    // re-splits the metered exposure. A held exposure needs a few frames to land.
    val controller = exposure
    // Flash: 1 is a real flash in one frame (the HAL meters it with a pre-flash); 2 a
    // steady fill light, already lit in the viewfinder, so the shot is an ordinary one;
    // 3 mixes an ambient frame and one lit by the flash LED, both held 1.5 stops under.
    val flashMode = flashMode()
    val isManualRaw = controller?.manual != null && flashMode == 0
    val manualEv = if (isManualRaw) 0f else manualKept(controller, flashMode != 0, hdr = false)
    val dialEv = filmEv()
    val singleFlash = flashMode == 1
    // Manual exposure turns the phone's AE off, and its flash pulse only fires through AE
    // (a pre-flash to meter it): with manual, the flash LED lights at full strength for
    // the frame instead, exposed at the manual ISO and shutter.
    // ... and on phones whose metered flash does not fire, the LED the same way (auto exposure)
    val manualFlash = singleFlash && (controller?.manual != null || controller?.flashByTorch == true)
    val steadyLight = flashMode == Settings.FLASH_STEADY
    val flashPair = flashMode == Settings.FLASH_OVERPOWER
    val flashWhiteChoice = store[Settings.FLASH_WHITE].toInt()
    // A single RAW flash with auto white: an ambient frame first, only to see where the
    // flash lit (it steers a smooth white map; the pixels are the flash frame's).
    val ambientNeutral = controller?.ambientNeutral
    val flashNeutral = controller?.flashNeutral()
    val whiteMap = if (singleFlash && !manualFlash && rawCapture && flashWhiteChoice == 0 && ambientNeutral != null && flashNeutral != null)
        floatArrayOf(*ambientNeutral, *flashNeutral) else null
    val metered = controller?.live
    // 35 mm equivalent of the lens at the current zoom, for the photo's EXIF.
    val focal35 = camera?.cameraInfo?.let { info ->
        (equivalentMm(info) * (info.zoomState.value?.zoomRatio ?: 1f)).roundToInt().takeIf { it > 0 }
    }
    val under = if (flashPair) 1.5 else 0.0 // headroom for what the flash adds: a flash frame clipping loses its colour
    // A single flash leaves the exposure to the HAL's flash metering: nothing is held.
    val still = if (singleFlash) null else controller?.stillExposure(under, raw = rawCapture)
    if (still != null) controller?.hold(still)
    // Without an ambient frame first the flash is armed now, else just before its frame.
    val armFlash = {
        controller?.armFlash(true)
        runCatching { capture.flashMode = ImageCapture.FLASH_MODE_ON }.onFailure { Log.w(TAG, "flash mode", it) }
        Unit
    }
    if (singleFlash && whiteMap == null && !manualFlash) armFlash()
    // The flash mix: [ambient gain, flash target, flash->ambient white r g b].
    val flashMix = if (flashPair && still != null) {
        // Per light (auto), or one white for the whole frame: the flash's or the room's.
        val white = (if (flashWhiteChoice == 0) controller?.flashWhite() else null) ?: floatArrayOf(1f, 1f, 1f)
        floatArrayOf(Math.pow(2.0, -store[Settings.FLASH_UNDER].toDouble()).toFloat(), 0.35f, *white)
    } else null
    val longExposure: Exposure? = null
    Log.i(TAG, "shot $stamp ${if (rawCapture) "raw" else "jpeg"} still ${still?.label() ?: "auto"}" +
        " (${controller?.describe() ?: "no meter"})")
    // The photo's record: camera, capture plan, live exposure / white balance / focus,
    // recipe and every setting at the shot; the develop and the result are added later.
    val log = ShotLog()
    log.put("拍摄", "时间", stamp)
    log.put("拍摄", "格式", if (rawCapture) "RAW（DNG）冲洗" else (if (yuvCapture) "多帧合成" else "JPEG") + if (store.flag(Settings.JPEG_LUT)) " · 按图片冲洗（与导入相同）" else " · 直出")
    log.put("拍摄", "模式", when {
        manualFlash -> if (controller?.manual != null) "单张闪光（手动曝光：闪光灯全功率常亮一帧）"
            else "单张闪光（这台手机的测光闪光不可用：闪光灯常亮一帧）"
        singleFlash -> "单张闪光"
        flashPair -> "闪光${Settings.flashModes[flashMode]}（两帧合成）"
        steadyLight -> "补光常亮"
        else -> "普通"
    })
    if (steadyLight) log.put("拍摄", "补光亮度", "%.2f".format(Locale.US, store[Settings.FLASH_FILL]))
    log.put("拍摄", "拍摄前压暗", if (under > 0) "%.1f 档".format(Locale.US, under) else "无")
    log.put("拍摄", "锁定曝光", still?.label() ?: "无（自动曝光）")
    log.put("拍摄", "长曝光帧", longExposure?.label())
    log.put("拍摄", "取景器亮度 key", meter?.key)
    log.put("拍摄", "取景器测光均值（成片规则）/ 取景冲洗增益", "%.4f / %s".format(Locale.US, meter?.mean ?: 0f,
        if (finderGain > 0f) "%+.2f EV".format(Locale.US, log2(finderGain.toDouble())) else "关"))
    recordCamera(log, focal35)
    controller?.record(log)
    recordRecipe(log, recipe)
    haptics.quiet = true
    val release = {
        main.post {
            capturing = false
            if (!shotClacked) clack() // no start was reported: close the shot here
            if (singleFlash) runCatching { capture.flashMode = ImageCapture.FLASH_MODE_OFF }
            if (still != null || longExposure != null || singleFlash) controller?.release()
            if (manualFlash) controller?.lightTorch(false)
        }
    }
    val settle = if (still != null) 250L else 0L
    if (rawCapture) {
        val shorts = 1
        val count = shorts + if (flashMix != null || whiteMap != null) 1 else 0
        val flashFrame = if (whiteMap != null) count - 1 else -1
        val developed = if (whiteMap != null) count - 1 else 0 // the frame whose pixels are kept
        val exposures = List<Exposure?>(shorts) { i -> if (manualFlash && i == 0) controller?.manual else null } +
            listOfNotNull(if (flashMix != null) still else null)
        val torchFrame = if (flashMix != null) count - 1 else if (manualFlash) 0 else -1
        val keepRaw = store.flag(Settings.KEEP_RAW)
        val files = (0 until count).map { File(cacheDir, "FILM_${stamp}_$it.dng") }
        // brightness: the develop meters the frame itself (REFERENCE_EXPOSURE), which also
        // undoes any darker hold
        // The DNG headers CameraX writes repeat an old capture result (exposure, white
        // balance, noise model); take them from the live camera state at the shot instead.
        // A single flash: its exposure and colour are the flash's (HAL-metered); the
        // white is the calibrated flash light, the noise model the file's own.
        val (neutral, noiseS, noiseO) = when {
            singleFlash -> Triple(if (flashWhiteChoice == 2) ambientNeutral else flashNeutral, 0f, 0f)
            flashPair && flashWhiteChoice == 1 -> Triple(flashNeutral, 0f, 0f).let { (n, _, _) ->
                val m = controller?.stillMetadata(still); Triple(n ?: m?.first, m?.second ?: 0f, m?.third ?: 0f)
            }
            else -> controller?.stillMetadata(still) ?: Triple(null, 0f, 0f)
        }
        val developOptions = options.copy(
            exposureEv = rawEv + manualEv + dialEv,
            matchKey = if (isManualRaw) 0f else REFERENCE_EXPOSURE,
            localTone = IMPORT_LOCAL_TONE,
            chromaDenoise = store[Settings.CHROMA_NR],
            rawDenoise = store[Settings.RAW_DENOISE],
            neutral = neutral,
            noiseScale = noiseS,
            noiseOffset = noiseO,
            flash = flashMix,
            flashWhite = whiteMap,
            frameExposure = null,
        )
        for (i in 0 until count) {
            val what = when (i) {
                torchFrame -> "闪光帧（LED 常亮），锁定 ${exposures.getOrNull(i)?.label() ?: still?.label() ?: "自动"}"
                flashFrame -> "闪光帧（真闪光，曝光由手机预闪测光决定）"
                else -> exposures.getOrNull(i)?.label()?.let { "锁定 $it" } ?: still?.label()?.let { "锁定 $it" } ?: "自动曝光"
            }
            log.put("每帧（拍摄计划）", "帧 $i", what + if (i == developed) "（成片取自这一帧）" else "")
        }
        val dev = "冲洗参数（传给引擎）"
        log.put(dev, "曝光补偿 (RAW EV)", "%+.2f EV".format(Locale.US, developOptions.exposureEv))
        if (dialEv != 0f) log.put(dev, "EV 刻度（胶片曝光）", "%+.1f EV（冲洗时加减，传感器按测光）".format(Locale.US, dialEv))
        log.put(dev, "曝光方式", when {
            isManualRaw -> "手动曝光直冲（关闭自动测光拉平）"
            manualEv != 0f -> "原版测光，保留手动曝光 %+.2f EV".format(Locale.US, manualEv)
            else -> "原版（中央重点测光）"
        })
        log.put(dev, "白平衡中性点", developOptions.neutral ?: "用 DNG 自带")
        log.put(dev, "噪声模型 (s o)", if (developOptions.noiseScale > 0) "%.4g %.4g".format(Locale.US, developOptions.noiseScale, developOptions.noiseOffset) else "用 DNG 自带")
        log.put(dev, "RAW 降噪 / 彩色降噪", "%.2f / %.2f".format(Locale.US, developOptions.rawDenoise, developOptions.chromaDenoise))
        log.put(dev, "局部影调压缩", developOptions.localTone)
        log.put(dev, "闪光合成 [环境增益 目标 白R G B]", developOptions.flash)
        log.put(dev, "分区白平衡 [环境R G B 闪光R G B]", developOptions.flashWhite)
        log.put(dev, "工作尺寸长边", developOptions.maxLongEdge)
        log.put(dev, "颗粒种子", developOptions.seed)
        lateinit var landed: (ImageCaptureException?) -> Unit
        val watch = ShotWatch { last -> landed(timedOut(last)); rawStalled(last) }
        val shoot = {
            if (watch.live && !isFinishing && !isDestroyed) {
                captureBurst(capture, files, exposures, 0, torchFrame, flashFrame, armFlash, watch, shotRotation) { error ->
                    if (watch.end()) landed(error)
                }
            }
        }
        landed = done@{ error ->
                release()
                if (error != null) {
                    files.forEach { it.delete() }
                    failed(error)
                    return@done
                }
                val submitted = runCatching {
                    engineThread.execute {
                        // What each frame really got, against what was asked (the diagnosis
                        // for exposures that do not land).
                        Log.i(TAG, "shot $stamp metadata neutral ${neutral?.joinToString(" ") ?: "dng"} noise $noiseS $noiseO")
                        // Shooting data from the reference DNG (and the long frame's exposure).
                        // Lens data from the DNG; the exposure from what was held or metered.
                        val taken = still ?: metered
                        val shot = ShotInfo.fromDng(files[developed].path)?.let {
                            // a flash frame's exposure is the HAL's own: the one the DNG records
                            // (what the frame really got), not what was metered or held
                            if (singleFlash) it.copy(focal35 = it.focal35 ?: focal35)
                            else it.copy(focal35 = it.focal35 ?: focal35,
                                exposureNs = taken?.timeNs ?: it.exposureNs, iso = taken?.iso ?: it.iso)
                        }
                        val kind = when {
                            singleFlash -> if (whiteMap != null) "闪光 · 分区白平衡" else "闪光"
                            flashMix != null -> "闪光${Settings.flashModes[flashMode]}"
                            longExposure != null -> (if (steadyLight) "补光 · " else "") + "HDR 包围 $shorts+1 帧 · 长曝光 ${longExposure.label().replace("ISO", "· ISO")}" 
                            count > 1 -> (if (steadyLight) "补光 · " else "") + "HDR $count 帧"
                            steadyLight -> "RAW · 补光"
                            else -> "RAW"
                        }
                        handTuneShot { files[developed].copyTo(it, overwrite = true) }
                        finish(stamp, recipe, quality, kind, shot, log) {
                            try {
                                val devParams = if (singleFlash) params + ("stage match lift" to 1f) else params
                                val paths = files.map { it.path }
                                val res = try {
                                    engine().developDng(paths, devParams, developOptions)
                                } catch (e: RuntimeException) {
                                    if (e.message.orEmpty().let { "VkResult -4" in it || "DEVICE_LOST" in it }) {
                                        recreateEngine()
                                        engine().developDng(paths, devParams, developOptions)
                                    } else throw e
                                }
                                if (keepRaw) runCatching {
                                    Photos.saveDng(this@takePicture, files[developed], "FILM_$stamp.dng", store.flag(Settings.PRIVATE_PHOTOS))
                                }.onFailure { Log.w(TAG, "saveDng", it) }
                                res
                            } finally {
                                files.forEach { it.delete() }
                            }
                        }
                    }
                }.isSuccess
                if (!submitted) {
                    files.forEach { it.delete() }
                    runOnUiThread { developing = maxOf(0, developing - 1) }
                }
        }
        main.postDelayed(shoot, settle)
    } else {
        // manual flash: the LED lights first and gets a couple of frames to reach full strength
        val torchWait = if (manualFlash) controller?.manual?.let { 200 + 2 * it.timeNs / 1_000_000 } ?: 600L else 0L
        if (manualFlash) controller?.lightTorch(true)
        val watch = ShotWatch { last -> release(); failed(timedOut(last)); if (!isFinishing && !isDestroyed) bindCamera() }
        val systemJpeg = lensJpeg
        val held = controller?.manual
        // several of the phone's frames stacked when the light allows a quick burst; one with
        // a flash or a long exposure (a hand holds still only so long)
        val live = controller?.held ?: controller?.live
        // as many as the light needs: in daylight a frame is clean already (each one more
        // is time held still), in a dim room six halve the noise
        val iso = live?.iso ?: 400
        var count = if (!yuvCapture || singleFlash || manualFlash || frameMs(held) > 70) 1
            else if (iso <= 100) 3 else if (iso <= 250) 4 else STACK_FRAMES
        // the stack's sums take ~24 bytes a pixel of the app's own memory: a phone that has
        // not that much to spare takes one frame (and says so)
        if (count > 1) {
            val rt = Runtime.getRuntime()
            val spare = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
            val need = store.longEdge.toLong() * store.longEdge * 3 / 4 * 24 * 3 / 2
            if (spare < need) { count = 1; degraded("内存不够连拍合成，这次只拍一帧") }
        }
        val wait = 8000L + 3 * frameMs(held) + count * 700L
        main.postDelayed({
            if (!watch.live || isFinishing || isDestroyed) return@postDelayed
            watch.step(if (yuvCapture) "拍摄：请求 $count 帧" else "拍摄：请求 JPEG", wait)
            capture.targetRotation = shotRotation // frozen at shutter press so mid-burst tilt never flips size
            var stack: Stack? = null
            var info: ShotInfo? = null
            var done = 0
            var firstError: ImageCaptureException? = null
            val capturedCount = java.util.concurrent.atomic.AtomicInteger(0)
            // the frames are stacked on a thread of their own while the camera gives the next
            val stacking = if (count > 1) Executors.newSingleThreadExecutor { r -> Thread(r, "yuv-stack").apply { isDaemon = true } } else engineThread
            fun closeStacking() {
                if (stacking !== engineThread) (stacking as java.util.concurrent.ExecutorService).shutdown()
            }
            // Hardware capture finished for one frame: release the shutter lock as soon as all frames leave the sensor,
            // without waiting ~4 seconds for CPU alignment/stacking.
            fun onFrameCaptured() {
                if (capturedCount.incrementAndGet() == count && watch.live) {
                    release()
                }
            }
            // on the stacking thread (one thread: the frames come in turn)
            fun landed() {
                if (++done < count) return
                closeStacking()
                if (!watch.end()) {
                    stack = null
                    return
                }
                release()
                val st = stack
                stack = null
                if (st == null) {
                    main.post {
                        failed(firstError ?: ImageCaptureException(ImageCapture.ERROR_CAPTURE_FAILED, "没有拿到画面", null))
                        // the lens gives no usable frames twice running: one JPEG a shot from now on
                        if (yuvCapture && ++yuvFailures >= 2 && !isFinishing && !isDestroyed) {
                            boundInfo?.let { getSharedPreferences("camera_quirks", MODE_PRIVATE).edit()
                                .putBoolean("yuv_unusable_${Camera2CameraInfo.from(it).cameraId}", true).apply() }
                            degraded("这颗镜头连拍多帧没有成功，已改为每次拍一张 JPEG")
                            bindCamera()
                        }
                    }
                    return
                }
                yuvFailures = 0
                val shot = (info ?: yuvShot(live))?.let { it.copy(focal35 = it.focal35 ?: focal35) }
                val kind = (if (singleFlash) "JPEG · 闪光" else if (steadyLight) "JPEG · 补光" else "JPEG") +
                    if (st.count > 1) " · ${st.count} 帧合成" else ""
                val (merged, note) = st.result()
                val queued = runCatching {
                    engineThread.execute {
                        finish(stamp, recipe, quality, kind, shot, log, colourOnly = systemJpeg) {
                            photoDevelop(merged, params, note, recipe)
                        }
                    }
                }.isSuccess
                if (!queued) {
                    merged.recycle()
                    runOnUiThread { developing = maxOf(0, developing - 1) }
                }
            }
            repeat(count) { k ->
                capture.takePicture(engineThread, object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureStarted() {
                        if (k != 0) return
                        main.post { watch.step("拍摄：开始曝光", wait) }
                        // the view stays black through the burst
                        exposureStarted(frameMs(held) * count, last = true)
                    }
                    override fun onCaptureSuccess(image: ImageProxy) {
                        if (!watch.live) {
                            image.close()
                            runCatching { stacking.execute { landed() } }
                            return
                        }
                        if (info == null) info = jpegShot(image)
                        val frame = runCatching { upright(image) }.onFailure { Log.w(TAG, "frame $k", it) }.getOrNull()
                        onFrameCaptured()
                        val posted = runCatching {
                            stacking.execute {
                                // short of memory part way: the frames so far make the picture
                                if (frame != null) {
                                    if (!watch.live) frame.recycle()
                                    else try { stack.let { st -> if (st == null) stack = Stack(frame) else st.add(frame) } }
                                        catch (e: OutOfMemoryError) { Log.w(TAG, "stack frame $k", e); frame.recycle() }
                                }
                                landed()
                            }
                        }.isSuccess
                        if (!posted) frame?.recycle()
                    }
                    override fun onError(exception: ImageCaptureException) {
                        Log.w(TAG, "frame $k of $count", exception)
                        if (firstError == null) firstError = exception
                        onFrameCaptured()
                        // one frame lost: the shot goes on with the rest; all lost: it failed
                        runCatching { stacking.execute { landed() } }
                    }
                })
            }
        }, settle + torchWait)
    }
}

/**
 * Zero-lag HDR: the frames the session already holds (the newest the reference) and,
 * with HDR_LONG, one longer frame right after; developed from memory.
 */
internal fun CameraActivity.takeZsl(session: ZslCamera) {
    if (capturing) {
        status.text = "上一张还在拍摄…"
        return
    }
    // Each burst waiting to develop holds ~180 MB: two at most.
    if (developing >= 2) {
        status.text = "还在${work()}前两张，稍等…"
        return
    }
    if (filmBodyActive()) {
        bodyPrefs.edit().putBoolean("cocked", false).apply()
        syncFilmBody()
    }
    if (pickerOpen) closePicker()
    coach?.event("shot")
    ShutterSound.shot(this)
    capturing = true
    shotClacked = false
    shutter.animate().scaleX(0.85f).scaleY(0.85f).setDuration(70).withEndAction {
        shutter.animate().scaleX(1f).scaleY(1f).setDuration(120)
    }
    val params = store.filmParams()
    val recipe = params + (LUT_KEY to currentLut().first.toFloat()) + (LUT_STRENGTH_KEY to currentLut().second) +
        (MIRROR_KEY to if (front && store.flag(Settings.FRONT_MIRROR)) 1f else 0f) +
        (FORMAT_KEY to currentFormat().toFloat()) +
        (LAB_KEY to store[Settings.LAB])
    val options = DevelopOptions(maxLongEdge = store.longEdge, seed = Random.nextInt(), displayP3 = false)
    val quality = store[Settings.JPEG_QUALITY].toInt()
    val rawEv = store[Settings.RAW_EV]
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    developing++
    status.text = "${work()}中（$developing 张）…"
    val controller = exposure
    val ring = controller?.live // the frames' exposure (under the meter)
    val long: Exposure? = null
    val key = meter?.key ?: 0f // as the viewfinder showed it
    val isManualRaw = controller?.manual != null
    val manualEv = if (isManualRaw) 0f else manualKept(controller, false, false)
    val dialEv = filmEv()
    val focal35 = boundInfo?.let { (equivalentMm(it) * session.zoom).roundToInt().takeIf { mm -> mm > 0 } }
    val log = ShotLog()
    log.put("拍摄", "时间", stamp)
    log.put("拍摄", "格式", "RAW（DNG）冲洗")
    log.put("拍摄", "模式", "单张（Camera2 直接取 RAW）")
    log.put("拍摄", "拍摄前压暗", "%.2f 档（取景器提亮同样多）".format(Locale.US, controller?.under ?: 0.0))
    meter?.let { m -> log.put("拍摄", "取景器高光 (99.5%) / 过曝比例", "%.3f / %.2f%%".format(Locale.US, m.highlight, 100 * m.clipped)) }
    log.put("拍摄", "连拍帧曝光", ring?.label())
    log.put("拍摄", "长曝光帧", long?.label())
    log.put("拍摄", "取景器亮度 key", key)
    recordCamera(log, focal35)
    controller?.record(log)
    recordRecipe(log, recipe)
    // 自动横屏: the phone's own turn
    val orientation = zslRotation(session.characteristics, shotDegrees())
    val started = SystemClock.uptimeMillis()
    val frames = 1
    haptics.quiet = false
    // Zero lag: the frames were exposed as the button went down. The curtain shuts now
    // and opens after the reference frame's exposure, or after the long frame's.
    if (session.onDemand) session.stillStarted = { main.post { exposureStarted(frameMs(ring), last = true) } }
    else exposureStarted(frameMs(ring), last = true)
    // Release shutter lock at most once for this shot so Shot #1's done never unlocks Shot #2.
    val lockReleased = java.util.concurrent.atomic.AtomicBoolean(false)
    val releaseLock = {
        if (lockReleased.compareAndSet(false, true)) {
            main.post { capturing = false; if (!shotClacked) clack() }
        }
    }
    session.shoot(frames, long, orientation, taken = { releaseLock() }) { shot ->
        releaseLock()
        if (shot == null) {
            val why = session.stillError
            if (why != null && why != "拍摄已中断") org.photoall.film.CrashReport.note(this, "Camera2 RAW 拍摄失败", IllegalStateException(why))
            val stalled = session.stillTimedOut
            runOnUiThread {
                developing = maxOf(0, developing - 1)
                status.text = if (why != null) "拍摄失败：$why" else "拍摄失败：连拍帧还没准备好，请再按一次"
                if (why != "拍摄已中断") haptics.play(Haptics.Event.ERROR)
                if (stalled) zslStillStalled(session)
            }
            return@shoot
        }
        log.put("拍摄", "取帧用时", "%d ms（%d 帧%s）".format(Locale.US, SystemClock.uptimeMillis() - started,
            shot.dngs.size, if (shot.long) "，含长曝光" else ""))
        for (i in shot.dngs.indices)
            log.put("每帧（拍摄计划）", "帧 $i", (if (i == shot.dngs.size - 1 && shot.long) "长曝光 " else "连拍 ") +
                "曝光量 %.0f".format(Locale.US, shot.exposures[i] / 1e6) + if (i == 0) "（参考帧，最接近按快门的一帧）" else "")
        val developOptions = options.copy(
            exposureEv = rawEv + manualEv + dialEv,
            matchKey = if (isManualRaw) 0f else REFERENCE_EXPOSURE,
            localTone = IMPORT_LOCAL_TONE,
            chromaDenoise = store[Settings.CHROMA_NR],
            rawDenoise = store[Settings.RAW_DENOISE],
            neutral = controller?.stillMetadata(null)?.first,
            frameExposure = shot.exposures,
        )
        val dev = "冲洗参数（传给引擎）"
        log.put(dev, "曝光补偿 (RAW EV)", "%+.2f EV".format(Locale.US, developOptions.exposureEv))
        if (dialEv != 0f) log.put(dev, "EV 刻度（胶片曝光）", "%+.1f EV（冲洗时加减，传感器按测光）".format(Locale.US, dialEv))
        log.put(dev, "曝光方式", when {
            isManualRaw -> "手动曝光直冲（关闭自动测光拉平）"
            manualEv != 0f -> "原版测光，保留手动曝光 %+.2f EV".format(Locale.US, manualEv)
            else -> "原版（中央重点测光）"
        })
        log.put(dev, "RAW 降噪 / 彩色降噪", "%.2f / %.2f".format(Locale.US, developOptions.rawDenoise, developOptions.chromaDenoise))
        log.put(dev, "局部影调压缩", developOptions.localTone)
        val queued = runCatching {
            engineThread.execute {
                val ref = shot.reference
                val info = ShotInfo(
                    exposureNs = ref.get(android.hardware.camera2.CaptureResult.SENSOR_EXPOSURE_TIME),
                    iso = ref.get(android.hardware.camera2.CaptureResult.SENSOR_SENSITIVITY),
                    fNumber = ref.get(android.hardware.camera2.CaptureResult.LENS_APERTURE)?.toDouble(),
                    focalMm = ref.get(android.hardware.camera2.CaptureResult.LENS_FOCAL_LENGTH)?.toDouble(),
                    focal35 = focal35,
                    make = android.os.Build.MANUFACTURER,
                    model = android.os.Build.MODEL,
                    takenMs = System.currentTimeMillis(),
                )
                handTuneShot { shot.dngs[0].save(it) }
                if (store.flag(Settings.KEEP_RAW)) {
                    val file = File(cacheDir, "FILM_$stamp.dng")
                    try {
                        if (shot.dngs[0].save(file) && file.length() > 0L) {
                            Photos.saveDng(this@takeZsl, file, "FILM_$stamp.dng", store.flag(Settings.PRIVATE_PHOTOS))
                        }
                    } catch (e: Throwable) {
                        Log.w(TAG, "saveDng zsl", e)
                    } finally {
                        file.delete()
                    }
                }
                val kind = "RAW · Camera2"
                finish(stamp, recipe, quality, kind, info, log) {
                    try {
                        try {
                            engine().developDng(shot.dngs.map { it.handle }, params, developOptions)
                        } catch (e: RuntimeException) {
                            val deviceLost = e.message.orEmpty().let { "VkResult -4" in it || "DEVICE_LOST" in it }
                            if (shot.dngs.size < 2 && !deviceLost) throw e
                            org.photoall.film.CrashReport.stage(if (deviceLost) "GPU 设备丢失，重建引擎重试：${e.message}" else "多帧合成失败，改用单帧：${e.message}")
                            log.put("冲洗结果", if (deviceLost) "GPU 重建重试" else "多帧合成失败", "${e.message}；改用第 1 帧单独冲洗")
                            if (deviceLost) recreateEngine()
                            engine().developDng(listOf(shot.dngs[0].handle), params, developOptions)
                        }
                    } finally {
                        shot.release()
                    }
                }
            }
        }.isSuccess
        if (!queued) {
            shot.release()
            runOnUiThread { developing = maxOf(0, developing - 1) }
        }
    }
}

/**
 * A RAW shot the camera never answered (an OPPO with a MediaTek chip, Android 17: the
 * request sat there, the exposure never started). Stepped down on this lens, kept for
 * next time: first without the metering stream beside the RAW one (three streams at
 * once is what some phones drop a RAW request over), then JPEG. Rebinds either way,
 * which also clears the stuck request.
 */
internal fun CameraActivity.rawStalled(last: String) {
    if (crashSeen) { zsl?.close(wait = true); zsl = null; bindCamera(); return } // said and handled in rawCrashed
    val trail = trailText()
    val state = describe(camera?.cameraInfo?.cameraState?.value)
    val open = cameraOpen()
    // what the camera stack said meanwhile: the cause, not just the symptom
    Thread {
        val tail = cameraLogTail()
        org.photoall.film.CrashReport.note(this, "拍摄无回应 · 相机$state · 相机日志（$last）",
            IllegalStateException(trail + "\n" + if (tail.isEmpty()) "（读不到相机日志）" else tail))
    }.start()
    val quirks = getSharedPreferences("camera_quirks", MODE_PRIVATE)
    val lens = boundInfo?.let { runCatching { Camera2CameraInfo.from(it).cameraId }.getOrNull() }
    if (open && rawByCamera2() && lens != null && store.flag(Settings.RAW) && !zslWanted()) {
        // RAW goes through Camera2 on this phone, but a flash shot has to go through CameraX,
        // which already did not answer: flash shots on this lens are JPEG; RAW without the
        // flash keeps working
        quirks.edit().putBoolean("raw_flash_jpeg_$lens", true).apply()
        degraded("这台手机带闪光拍 RAW 没有回应，闪光时已自动改用 JPEG（压光需要 RAW，暂不可用），请再按一次快门")
    } else if (open && quirks.getBoolean("raw_camera2", false) && lens != null) {
        // Camera2 did not answer either (Xiaomi 14 Pro, HyperOS: RAW listed, never delivered
        // to an app): two paths, no RAW. This lens shoots JPEG from now on, said plainly.
        quirks.edit().putBoolean("raw_unusable_$lens", true).apply()
        degraded("这台手机没有把 RAW 交给应用，这颗镜头已自动改用 JPEG，请再按一次快门")
    } else if (open) {
        // the camera was open and still did not answer a RAW request: RAW through Camera2
        quirks.edit().putBoolean("raw_camera2", true).apply()
        degraded("相机没有交回 RAW，已自动改用另一种方式取 RAW，请再按一次快门")
    } else status.text = "相机没有真正打开（$state），已重新连接，请再按一次快门"
    zsl?.close(wait = true); zsl = null
    bindCamera()
}

/**
 * A Camera2 RAW still never answered (the same request again and again, 5 s each). The
 * camera's own RAW, already the step down from CameraX, goes to JPEG on this lens. Kept
 * for next time, said once, rebound.
 */
internal fun CameraActivity.zslStillStalled(session: ZslCamera) {
    if (zsl !== session) return
    getSharedPreferences("camera_quirks", MODE_PRIVATE).edit().putBoolean("raw_unusable_${session.cameraId}", true).apply()
    degraded("这台手机没有把 RAW 交给应用，这颗镜头已自动改用 JPEG，请再按一次快门")
    trail("RAW 无回应 → 镜头 ${session.cameraId} 改 JPEG")
    zsl?.close(wait = true); zsl = null
    bindCamera()
}

/** This process's last camera lines from the system log (CameraX, camera-pipe, the HAL's replies). */
internal fun CameraActivity.cameraLogTail(): String = runCatching {
    val proc = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "4000", "--pid=${android.os.Process.myPid()}"))
    val tags = listOf("Camera", "camera", "CXCP", "Capture", "Request", "Stream", "Session", "Hal", "HAL", "Oplus", "Mtk", "MTK")
    val ours = listOf("FilmCamera", "CrashReport", "AndroidRuntime", "\tat ", ": at ", "  at ")
    proc.inputStream.bufferedReader().readLines()
        .filter { line -> tags.any { line.contains(it) } && ours.none { line.contains(it) } }
        .takeLast(28)
        .joinToString("\n") { line -> line.drop(6).take(170) } // the date off; time, tag and message kept
}.getOrDefault("")

/** A camera that did not answer: the stuck request goes with a fresh binding. */
internal fun CameraActivity.timedOut(last: String) = ImageCaptureException(ImageCapture.ERROR_CAPTURE_FAILED,
    "相机超时没有交回照片（最后一步：$last），已重新连接相机", null)

internal fun CameraActivity.captureBurst(capture: ImageCapture, files: List<File>, exposures: List<Exposure?>, index: Int,
                         torchFrame: Int, flashFrame: Int = -1, armFlash: () -> Unit = {},
                         watch: CameraActivity.ShotWatch? = null,
                         shotRotation: Int = shotDegrees() / 90,
                         done: (ImageCaptureException?) -> Unit) {
    if (watch?.live == false || isFinishing || isDestroyed) return
    if (index == flashFrame) armFlash()
    if (index >= files.size) return done(null)
    if (files.size > 1) status.text = (if (torchFrame >= 0) "闪光 " else "HDR 连拍 ") + "${index + 1}/${files.size}…"
    val frame = "第 ${index + 1}/${files.size} 帧 RAW"
    val wait = 8000L + 3 * frameMs(exposures.getOrNull(index))
    val shoot = {
        if (watch?.live != false && !isFinishing && !isDestroyed) {
            watch?.step("拍摄：请求$frame", wait)
            capture.targetRotation = shotRotation // frozen at shutter press
            capture.takePicture(ImageCapture.OutputFileOptions.Builder(files[index]).build(), mainExecutor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onCaptureStarted() {
                        watch?.step("拍摄：$frame 开始曝光", wait)
                        exposureStarted(frameMs(exposures.getOrNull(index)), last = index == files.size - 1)
                    }
                    override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                        if (watch?.live == false) return // given up on: no more frames
                        watch?.step("拍摄：$frame 已保存", wait)
                        if (index == torchFrame) exposure?.lightTorch(false)
                        captureBurst(capture, files, exposures, index + 1, torchFrame, flashFrame, armFlash, watch, shotRotation, done)
                    }
                    override fun onError(exception: ImageCaptureException) = done(exception)
                })
        }
    }
    val target = exposures.getOrNull(index)
    val controller = exposure ?: return shoot()
    if (index == torchFrame) {
        // The LED needs a couple of frames to light fully at the held exposure; without
        // one (the LED as the flash, auto exposure) the meter gets time to settle on it.
        val before = meter?.key ?: 0f
        controller.lightTorch(true)
        main.postDelayed({ awaitTorch(before, SystemClock.uptimeMillis(), watch, shoot) },
            if (target != null) 200 + 2 * target.timeNs / 1_000_000 else 600L)
        return
    }
    if (target == null) return shoot()
    controller.hold(target)
    // A few frames at the new exposure: the time it takes to land plus margin.
    val deadline = SystemClock.uptimeMillis() + 400 + 4 * target.timeNs / 1_000_000
    awaitExposure(controller, target, deadline, watch, shoot)
}

/**
 * The flash frame waits for the LED's light in the viewfinder. On most phones it is up
 * within the usual couple of frames: the frame is taken at once, as before. Some take
 * longer (a Xiaomi 14 Ultra: the overpowering flash's frame came out dark and blue, the
 * LED not yet lit): waited for, up to 1.2 s, then a moment to settle. A flash that never
 * brightens the picture (the scene too far) is shot all the same, and said.
 */
internal fun CameraActivity.awaitTorch(before: Float, started: Long, watch: CameraActivity.ShotWatch?, shoot: () -> Unit) {
    if (watch?.live == false || isFinishing || isDestroyed) return
    val now = meter?.key ?: 0f
    val waited = SystemClock.uptimeMillis() - started
    if (before <= 0f || now >= before * 1.15f) {
        if (waited < 20) shoot()
        else {
            trail("闪光灯晚亮 $waited ms，等它亮了再拍")
            main.postDelayed(shoot, 120)
        }
        return
    }
    if (waited >= 1200) {
        trail("闪光灯 1.2 秒内没让画面变亮（太远或没亮）：照常拍")
        status.text = "闪光没有照亮画面（太远或没亮），这张可能偏暗"
        shoot()
        return
    }
    main.postDelayed({ awaitTorch(before, started, watch, shoot) }, 40)
}

internal fun CameraActivity.awaitExposure(controller: FilmExposure, target: Exposure, deadline: Long, watch: CameraActivity.ShotWatch?, then: () -> Unit) {
    if (watch?.live == false || isFinishing || isDestroyed) return
    val live = controller.live
    val landed = live != null && abs(live.timeNs - target.timeNs) <= target.timeNs / 20 &&
        abs(live.iso - target.iso) <= target.iso / 20 + 1
    if (landed) main.postDelayed(then, 2 * target.timeNs / 1_000_000 + 30) // one more frame for the still
    else if (SystemClock.uptimeMillis() >= deadline) then()
    else main.postDelayed({ awaitExposure(controller, target, deadline, watch, then) }, 20)
}

/**
 * How far under the meter an HDR burst is held: just enough that the viewfinder's
 * brightest 0.5% lands at 80% of white (the merge and the tone mapping bring the
 * rest back), up to [most]. Clipped samples hide how far over they are: then all of
 * it. A low-contrast scene is held barely under and keeps its signal.
 */
internal fun CameraActivity.hdrUnder(most: Double): Double {
    val m = meter ?: return most
    if (m.clipped > 0.005f || m.highlight <= 0f) return most
    val need = ln(m.highlight / 0.8) / ln(2.0) + 0.3
    return need.coerceIn(0.3, most)
}

/**
 * The flash modes on a strip of frosted glass that grows out of the flash button onto
 * the viewfinder's nearest edge (the top in portrait, the left side in landscape). Where
 * the readout, the histogram or a control already sits on that edge, the strip moves
 * further in to clear it. A choice slides the accent plate there and the strip folds
 * back into the button; a tap on the picture, back, or a few idle seconds fold it too.
 */
/**
 * The studio: the tools that are more than the camera (the light table, the film shelf), the
 * Photo All series and who made it. New features come in here too.
 */
internal fun CameraActivity.showStudio() {
    coach?.event("tools")
    val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""
    val panel = org.photoall.film.ui.StudioPanel.build(this, version,
        onPresets = { studioSheet?.dismiss(); showPresets() },
        onEngine = { studioSheet?.dismiss(); tuneBench.launch(Intent(this, org.photoall.film.gallery.TuneActivity::class.java), org.photoall.film.ui.PageMotion.openCompat(this)) },
        onShutterSound = { studioSheet?.dismiss(); showShutterSounds() },
        onFocal = { studioSheet?.dismiss(); showFocalLengths() },
        onLightbox = { org.photoall.film.ui.PageMotion.start(this, Intent(this, org.photoall.film.gallery.LightboxActivity::class.java)) },
        onShelf = { org.photoall.film.ui.PageMotion.start(this, Intent(this, org.photoall.film.ui.ShelfActivity::class.java)) },
        open = { url -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } })
    studioSheet = org.photoall.film.ui.Sheet(this, "工具", android.widget.ScrollView(this).apply { addView(panel) }, fixedHeight = 0.82f)
    studioSheet?.show()
}

internal fun CameraActivity.takeAskedRaw() {
    val who = askedRawFor ?: return
    askedRawFor = null
    if (!rawCapture) {
        android.widget.Toast.makeText(this, "调参台要用 RAW：先在设置里打开「RAW（DNG）拍摄」，或从相册选一张", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    rawFor = who
    applyFinderTone()
    android.widget.Toast.makeText(this, "拍一张 RAW，拍完自动回到调参台", android.widget.Toast.LENGTH_LONG).show()
}

/** Worker thread: a copy of [dng] for the bench, which then opens on it. */
internal fun CameraActivity.handTuneShot(save: (File) -> Unit) {
    if (rawFor == null) return
    rawFor = null
    runCatching {
        val file = File(cacheDir, "tune_source.dng")
        save(file)
        main.post {
            applyFinderTone()
            tuneBench.launch(
                Intent(this, org.photoall.film.gallery.TuneActivity::class.java)
                    .putExtra(org.photoall.film.gallery.TuneActivity.EXTRA_DNG, file.path),
                org.photoall.film.ui.PageMotion.openCompat(this),
            )
        }
    }.onFailure { org.photoall.film.CrashReport.note(this, "调参台取 RAW 失败", it) }
}

internal fun CameraActivity.engine() = checkNotNull(engine) { "引擎未就绪" }

/** Engine thread: rebuild Vulkan FilmEngine after VK_ERROR_DEVICE_LOST and invalidate LUT state. */
internal fun CameraActivity.recreateEngine() {
    runCatching { engine?.close() }
    engine = FilmEngine.create(assets)
    appliedLut = -1 to -1f
}

/** The phone, the lens in use and its sensor, into a photo's record. */
internal fun CameraActivity.recordCamera(log: ShotLog, focal35: Int?) {
    val sec = "相机与镜头"
    log.put(sec, "手机", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}（${android.os.Build.DEVICE}）")
    log.put(sec, "Android", "${android.os.Build.VERSION.RELEASE}（API ${android.os.Build.VERSION.SDK_INT}）")
    log.put(sec, "应用版本", runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull())
    // which lens the photo really came from, as far as the camera says: a focal length of
    // another lens may be the main one cropped (a Galaxy at 3x and 10x for apps)
    val active = zsl?.activePhysical ?: exposure?.activePhysical
    log.put(sec, "格式", if (rawCapture) "RAW（主摄）" else if (lensJpeg) "JPEG（主摄 1 倍以外的焦段只拍 JPEG）" else "JPEG")
    active?.let { log.put(sec, "相机报告在用的镜头", it + (lensExpected?.let { e -> if (e == it) "（就是所选镜头）" else "（所选镜头是 $e）" } ?: "")) }
    val expected = lensExpected
    if (lensJpeg && expected != null && active != null && active != expected && toldLens.add("other:$expected"))
        main.post { android.widget.Toast.makeText(this, "这台手机在这个焦段没有切到那颗镜头，拍到的是镜头 $active 的画面（裁切）", android.widget.Toast.LENGTH_LONG).show() }
    val info = camera?.cameraInfo ?: return
    val c = Camera2CameraInfo.from(info)
    fun <T> ch(key: CameraCharacteristics.Key<T>): T? = runCatching { c.getCameraCharacteristic(key) }.getOrNull()
    log.put(sec, "摄像头 ID", c.cameraId)
    log.put(sec, "朝向", when (ch(CameraCharacteristics.LENS_FACING)) { 0 -> "前置"; 1 -> "后置"; 2 -> "外接"; else -> "?" })
    log.put(sec, "镜头按钮", zoomLabel.text)
    log.put(sec, "变焦倍数", info.zoomState.value?.zoomRatio)
    log.put(sec, "焦距（可用）", ch(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString(" ") { "%.2f mm".format(Locale.US, it) })
    log.put(sec, "等效焦距（当前变焦）", focal35?.let { "$it mm" })
    log.put(sec, "光圈（可用）", ch(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.joinToString(" ") { "f/%.2f".format(Locale.US, it) })
    log.put(sec, "传感器物理尺寸", ch(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.let { "%.2f × %.2f mm".format(Locale.US, it.width, it.height) })
    log.put(sec, "像素阵列 / 有效区域", "${ch(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)} / ${ch(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.flattenToString()}")
    log.put(sec, "传感器白电平", ch(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL))
    log.put(sec, "CFA 排列", when (ch(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)) {
        0 -> "RGGB"; 1 -> "GRBG"; 2 -> "GBRG"; 3 -> "BGGR"; 4 -> "RGB"; 5 -> "单色"; 6 -> "NIR"; else -> "?" })
    log.put(sec, "硬件级别", when (ch(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
        0 -> "LIMITED"; 1 -> "FULL"; 2 -> "LEGACY"; 3 -> "LEVEL_3"; 4 -> "EXTERNAL"; else -> "?" })
    log.put(sec, "最短对焦距离", ch(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)?.let { if (it > 0) "%.2f m".format(Locale.US, 1 / it) else "定焦" })
}

/** The film recipe and every setting at the shot. */
internal fun CameraActivity.recordRecipe(log: ShotLog, recipe: Map<String, Float>) {
    val sec = "胶片配方"
    val filmOn = recipe["stage film"] != 0f
    log.put(sec, "胶片", if (filmOn) shotFilmLabel(recipe) else "关（直出）")
    log.put(sec, "相纸", if (recipe["stage print"] != 0f) FilmEngine.papers.getOrNull(recipe["paper"]?.toInt() ?: -1) else "关（直接扫描）")
    log.put(sec, "LUT", "编号 ${(recipe[LUT_KEY] ?: 0f).toInt()}（0 = 无），强度 %.2f".format(Locale.US, recipe[LUT_STRENGTH_KEY] ?: 0f))
    for ((k, v) in recipe) if (k != LUT_KEY && k != LUT_STRENGTH_KEY && k != MIRROR_KEY && k != FORMAT_KEY && k != LAB_KEY) log.put("胶片参数（引擎）", k, "%.4g".format(Locale.US, v))
    for (setting in Settings.all) {
        val v = store[setting.key]
        val text = when (setting) {
            is Setting.Toggle -> if (v >= 0.5f) "开" else "关"
            is Setting.Slider -> setting.format.format(Locale.US, v)
            is Setting.Choice -> setting.options.getOrElse(v.toInt()) { "%.0f".format(Locale.US, v) }
        }
        log.put("全部设置", "[${setting.group}] ${setting.label}", text)
    }
}

/** EXIF of a JPEG still, before it is decoded. */
internal fun CameraActivity.jpegShot(image: ImageProxy): ShotInfo? {
    if (image.format != ImageFormat.JPEG) return null
    val buffer = image.planes[0].buffer.duplicate()
    val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
    return ShotInfo.fromStream(ByteArrayInputStream(bytes))
}

/**
 * A still that is not RAW (the stacked frames, or the phone's JPEG where frames are not to
 * be had) through the engine exactly as 导入 develops a picture: the phone's rendering
 * taken back (scene restore), the film, the print, its own exposure; the gain map for
 * EDR as 导入 makes it, at 导入's setting. Measured 2026-12-08: a LUT laid over the phone's
 * picture (its tone kept) stayed flat and noisy where the same picture imported did not.
 * Without 「JPEG 套用引擎」 it leaves as it came. Engine thread.
 */
internal fun CameraActivity.photoDevelop(
    photo: Bitmap,
    params: Map<String, Float>,
    stacked: String,
    recipe: Map<String, Float> = emptyMap(),
): org.photoall.film.engine.Developed {
    val note = "冲洗\t合成\t$stacked\n"
    if (!store.flag(Settings.JPEG_LUT)) return org.photoall.film.engine.Developed(photo, 0, 0L, 0.0, note + "冲洗\t方式\t直出，不经引擎")
    val filmOn = params["stage film"] != 0f
    val hasLut = (recipe[LUT_KEY] ?: 0f).toInt() != 0 && (recipe[LUT_STRENGTH_KEY] ?: 0f) > 0f
    // 直出 (Film OFF) with no creative LUT: keep the stacked phone picture untouched without scene-restore clipping.
    if (!filmOn && !hasLut) return org.photoall.film.engine.Developed(photo, 0, 0L, 0.0, note + "冲洗\t方式\t直出（无胶片、无 LUT），保持原图")
    val eng = engine ?: run {
        main.post { degraded("GPU 胶片引擎当前不可用，已自动改存原图 JPEG") }
        return org.photoall.film.engine.Developed(photo, 0, 0L, 0.0, note + "冲洗\t方式\tGPU 引擎停用，已自动直出保存原图")
    }
    val devParams = if (filmOn) {
        params + mapOf("stage restore" to 1f, "stage display" to 1f, "stage meter" to 1f)
    } else {
        // Film OFF + creative LUT only: pass through display space directly without scene-restore/auto-meter highlight clipping.
        params + mapOf("stage restore" to 0f, "stage display" to 1f, "stage meter" to 0f)
    }
    val devOpts = DevelopOptions(maxLongEdge = store.longEdge, seed = Random.nextInt(), displayP3 = false)
    val developed = try {
        eng.develop(photo, devParams, devOpts)
    } catch (e: RuntimeException) {
        if (e.message.orEmpty().let { "VkResult -4" in it || "DEVICE_LOST" in it }) {
            recreateEngine()
            engine().develop(photo, devParams, devOpts)
        } else throw e
    }
    val edr = getSharedPreferences("import_tune", MODE_PRIVATE).getFloat("edr", 1.5f)
    if (org.photoall.film.gallery.Edr.supported) org.photoall.film.gallery.Edr.attach(developed.bitmap, photo, edr)
    if (developed.bitmap !== photo) photo.recycle()
    return org.photoall.film.engine.Developed(developed.bitmap, developed.passes, developed.peakImageBytes, developed.gpuMs,
        note + (if (filmOn) "冲洗\t方式\t按图片冲洗（与导入相同）\n" else "冲洗\t方式\t直出套用创意 LUT\n") + developed.info)
}

/** A YUV frame carries no EXIF: the shot's exposure as metered, the lens's own data. */
internal fun CameraActivity.yuvShot(live: Exposure?): ShotInfo? = runCatching {
    // the lens the camera says it is using (a zoomed logical camera switches to the tele);
    // not said: the bound camera's lens, its focal length scaled by the zoom, no aperture
    val physical = exposure?.activePhysical?.let { id ->
        runCatching { getSystemService(android.hardware.camera2.CameraManager::class.java).getCameraCharacteristics(id) }.getOrNull()
    }
    val focalOf = { f: FloatArray? -> f?.firstOrNull()?.toDouble() }
    val fNumber: Double?
    val focalMm: Double?
    if (physical != null) {
        fNumber = physical.get(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()?.toDouble()
        focalMm = focalOf(physical.get(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS))
    } else {
        val c = boundInfo?.let { Camera2CameraInfo.from(it) }
        val zoom = boundInfo?.zoomState?.value?.zoomRatio ?: 1f
        fNumber = if (zoom < 1.05f) c?.getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()?.toDouble() else null
        focalMm = focalOf(c?.getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS))?.times(zoom)
    }
    ShotInfo(exposureNs = live?.timeNs, iso = live?.iso, fNumber = fNumber, focalMm = focalMm,
        make = android.os.Build.MANUFACTURER, model = android.os.Build.MODEL, takenMs = System.currentTimeMillis())
}.getOrNull()

internal fun CameraActivity.upright(image: ImageProxy): Bitmap {
    val rotation = image.imageInfo.rotationDegrees
    val frame = image.use { proxy ->
        if (proxy.format != ImageFormat.JPEG) return@use proxy.toBitmap().let { b ->
            val s = store.longEdge.toFloat() / maxOf(b.width, b.height)
            if (s >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * s).roundToInt(), (b.height * s).roundToInt(), true).also { b.recycle() }
        }
        val buffer = proxy.planes[0].buffer.duplicate()
        val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
        val want = store.longEdge
        var sample = 1
        while (maxOf(proxy.width, proxy.height) / (sample * 2) >= want) sample *= 2
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            ?: proxy.toBitmap()
    }
    if (rotation == 0) return frame
    return Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
        .also { if (it !== frame) frame.recycle() }
}

// Engine thread: develop, save, report.
internal fun CameraActivity.finish(stamp: String, recipe: Map<String, Float>, quality: Int, source: String, shot: ShotInfo?,
                   log: ShotLog?, colourOnly: Boolean = false, develop: () -> Developed) {
    val start = System.nanoTime()
    val message = try {
        // The creative LUT chosen at the shot (the engine may have moved on since).
        val lut = (recipe[LUT_KEY] ?: 0f).toInt() to (recipe[LUT_STRENGTH_KEY] ?: 0f)
        // A CCD camera: developed without the LUT, then the whole camera on the CPU (its
        // noise at this shot's ISO, blooming, fringing, noise reduction, sharpening). A
        // lens's JPEG ([colourOnly]) only takes its colour (its LUT): the phone's picture
        // gets no noise, blooming or sharpening of an old camera added.
        val digicam = LutLibrary.digicam(lut.first)?.takeIf { lut.second > 0f && !colourOnly }
        if (engine != null) applyLut(if (digicam != null) 0 to 0f else lut)
        val developed = develop()
        val ccdStart = System.nanoTime()
        val unturned = if (digicam == null) developed.bitmap else
            org.photoall.film.engine.Digicam.apply(this, developed.bitmap, digicam, iso = shot?.iso ?: 100,
                strength = lut.second, seed = Random.nextInt()).also { out ->
                if (android.os.Build.VERSION.SDK_INT >= 34 && developed.bitmap.hasGainmap()) {
                    runCatching { out.gainmap = developed.bitmap.gainmap }
                }
                if (out !== developed.bitmap) developed.bitmap.recycle()
            }
        // 前置镜像: the front camera's photo turned left-right, as the viewfinder showed it (before crop & frame)
        val mirrored = if (recipe[MIRROR_KEY] != 1f) unturned else
            Bitmap.createBitmap(unturned, 0, 0, unturned.width, unturned.height, Matrix().apply { postScale(-1f, 1f) }, false)
                .also { out ->
                    if (android.os.Build.VERSION.SDK_INT >= 34 && unturned.hasGainmap()) {
                        runCatching {
                            val gm = unturned.gainmap
                            val gb = gm?.gainmapContents
                            if (gm != null && gb != null && !gb.isRecycled) {
                                val flippedGb = Bitmap.createBitmap(gb, 0, 0, gb.width, gb.height, Matrix().apply { postScale(-1f, 1f) }, false)
                                out.gainmap = android.graphics.Gainmap(gm, flippedGb)
                            }
                        }
                    }
                    if (out !== unturned) unturned.recycle()
                }
        // 画幅裁切: centre-crop the final developed frame to the active film format (135 3:2, 半格 4:3, 645 4:3, 6x6 1:1, 6x7 5:4, 6x9 3:2)
        val shotFormat = (recipe[FORMAT_KEY] ?: currentFormat().toFloat()).toInt()
        val image = cropToFormat(mirrored, shotFormat)
        // Release the ~50 MB native last.rgba8 buffer right away now that pixels live in Bitmap.
        runCatching { engine?.dropResult() }
        val developedAt = System.nanoTime()
        val filmOn = recipe["stage film"] != 0f
        val labId = (recipe[LAB_KEY] ?: 0f).toInt()
        val stock = shotFilmLabel(recipe)
        val slug = (if (filmOn) stock.lowercase(Locale.US) else "digital").replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "film" }
        val name = "FILM_${stamp}_${slug}.jpg"
        val paper = FilmEngine.papers[recipe.getValue("paper").toInt().coerceIn(0, FilmEngine.papers.lastIndex)]
        // What the gallery shows as the photo's recipe.
        val text = recipeText(filmOn, recipe["stage print"] != 0f, stock, paper, lut.first)
        Photos.saveJpeg(this, image, name, quality, "$text · $source", shot,
            private = store.flag(Settings.PRIVATE_PHOTOS))
        saveFramed(image, name, quality, "$text · $source", shot, if (filmOn) stock else "直出")
        val savedAt = System.nanoTime()
        runOnUiThread { advanceRoll(); updateLabels() }
        if (log != null) {
            log.put("拍摄", "类型", source)
            log.put("胶片配方", "配方", text)
            log.putEngine(developed.info)
            val res = "冲洗结果"
            log.put(res, "文件", name)
            log.put(res, "成片尺寸", "${image.width}x${image.height}")
            if (digicam != null) log.put(res, "CCD 相机模拟", "%s · ISO %d · %.0f ms".format(Locale.US, digicam,
                (shot?.iso ?: 100).coerceIn(100, 1600), (developedAt - ccdStart) / 1e6))
            log.put(res, "JPEG 质量", quality)
            log.put(res, "冲洗用时", "%.2f 秒".format(Locale.US, (System.nanoTime() - start) / 1e9))
            log.put(res, "各段用时", "读取 RAW 并冲洗 %.0f ms，保存 JPEG %.0f ms".format(Locale.US,
                (developedAt - start) / 1e6, (savedAt - developedAt) / 1e6))
            log.put(res, "GPU 时间", "%.1f ms".format(Locale.US, developed.gpuMs))
            log.put(res, "GPU", runCatching { engine().deviceName }.getOrNull())
            shot?.let {
                val exif = "写入照片的 EXIF"
                log.put(exif, "快门", it.shutterText ?: "未写入")
                log.put(exif, "ISO", it.iso ?: "未写入")
                log.put(exif, "光圈", it.fNumber?.let { f -> "f/%.2f".format(Locale.US, f) })
                log.put(exif, "焦距 / 等效", "${it.focalMm?.let { f -> "%.2f mm".format(Locale.US, f) }} / ${it.focal35?.let { f -> "$f mm" }}")
                log.put(exif, "机型", listOfNotNull(it.make, it.model).joinToString(" "))
            }
            log.save(this, name)
        }
        val bitmap = image
        val outW = bitmap.width
        val outH = bitmap.height
        val thumb = Bitmap.createScaledBitmap(bitmap, 300, maxOf(1, 300 * outH / maxOf(1, outW)), true)
        bitmap.recycle()
        runOnUiThread {
            if (isFinishing || isDestroyed) { thumb.recycle(); return@runOnUiThread }
            // the new photo lands in the corner
            thumbnail.setImageBitmap(thumb)
            thumbnail.scaleX = 0.5f; thumbnail.scaleY = 0.5f; thumbnail.alpha = 0f
            thumbnail.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start()
        }
        "%s · %s · %dx%d · GPU %.0f ms · %s %.1f 秒".format(
            if (!filmOn) "直出" else if (labId != 0) stock else CanisterView.displayName(stock), source,
            outW, outH, developed.gpuMs, if (filmOn) "冲洗" else "处理", (System.nanoTime() - start) / 1e9)
    } catch (e: Throwable) {
        Log.e(TAG, "develop failed", e)
        org.photoall.film.CrashReport.note(this, "冲洗失败（$source）", e)
        // a RAW this app cannot read: say so plainly, and shoot JPEG on this lens from now on
        if (e.message?.let { it.contains("DNG") || it.contains("lossless JPEG") } == true) runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val id = boundInfo?.let { Camera2CameraInfo.from(it).cameraId }
            if (id != null) getSharedPreferences("camera_quirks", MODE_PRIVATE).edit().putBoolean("raw_unusable_$id", true).apply()
            degraded("这台手机的 RAW 格式暂时无法冲洗，已自动改用 JPEG 拍摄")
            zsl?.close(wait = true); zsl = null
            bindCamera()
        } else runOnUiThread {
            if (!isFinishing && !isDestroyed)
                android.widget.Toast.makeText(this, "冲洗失败：${e.message}", android.widget.Toast.LENGTH_LONG).show()
        }
        "${if (recipe["stage film"] != 0f) "冲洗" else "处理"}失败：${e.message}"
    }
    Log.i(TAG, message)
    val ok = !message.contains("失败")
    runOnUiThread {
        developing = maxOf(0, developing - 1)
        if (isDestroyed) {
            org.photoall.film.export.ExportQueue.cameraBusy = false
            return@runOnUiThread
        }
        status.text = message
        // Only while the camera is in front: a buzz from the pocket means nothing.
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
            haptics.play(if (ok) Haptics.Event.DEVELOPED else Haptics.Event.ERROR)
    }
}
