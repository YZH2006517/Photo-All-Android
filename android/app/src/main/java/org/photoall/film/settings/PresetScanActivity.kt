package org.photoall.film.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors
import org.photoall.film.ui.hapticFeedback

/**
 * A shared preset's QR code scanned in the app (ZXing, Apache-2.0): the back camera, or a
 * picture of the code from the album. A Photo All preset goes on to [PresetLinkActivity]
 * (what it holds shown, kept only on the user's tap); anything else is said and scanning goes on.
 */
class PresetScanActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var surface: SurfaceView
    private lateinit var hint: TextView
    private lateinit var frame: Frame
    private var provider: ProcessCameraProvider? = null
    @Volatile private var done = false
    private var lastWrong = 0L
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.CHARACTER_SET to "UTF-8",
        DecodeHintType.TRY_HARDER to true,
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        org.photoall.film.ui.Style.apply(this)
        super.onCreate(savedInstanceState)
        FilmLab.init(this)
        surface = SurfaceView(this)
        hint = TextView(this).apply {
            text = "把预设二维码放进框里"
            setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 1f, 0x99000000.toInt())
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            clipChildren = true
            addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            addView(Frame(this@PresetScanActivity).also { frame = it }, FrameLayout.LayoutParams(-1, -1))
            addView(hint, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { topMargin = dp(190) })
            addView(TextView(this@PresetScanActivity).apply {
                text = "✕"; textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                background = pillBg(); contentDescription = "关闭"
                setOnClickListener { finish(); @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out) }
            }, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.START).apply { leftMargin = dp(16); topMargin = dp(44) })
            addView(TextView(this@PresetScanActivity).apply {
                text = "扫码导入"; textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(-1, dp(44), Gravity.TOP).apply { topMargin = dp(44) })
            addView(TextView(this@PresetScanActivity).apply {
                text = "从相册选二维码图片"; textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                background = pillBg(); setPadding(dp(22), 0, dp(22), 0)
                setOnClickListener {
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), PICK)
                }
            }, FrameLayout.LayoutParams(-2, dp(48), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(64) })
        }
        setContentView(root)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), PERMISSION)
    }

    private fun pillBg() = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(24).toFloat(); setColor(0x66000000); setStroke(dp(1), 0x40ffffff)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != PERMISSION) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) start()
        else hint.text = "没有相机权限：可以从相册选二维码图片"
    }

    /** The back camera: a preview on the surface (cropped to fill it) and frames read for a code. */
    private fun start() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val p = runCatching { future.get() }.getOrElse { hint.text = "相机打不开：可以从相册选二维码图片"; return@addListener }
            provider = p
            val preview = Preview.Builder().build()
            preview.setSurfaceProvider(ContextCompat.getMainExecutor(this)) { request ->
                val res = request.resolution
                fit(res.width, res.height)
                val holder = surface.holder
                fun give() {
                    request.provideSurface(holder.surface, ContextCompat.getMainExecutor(this)) {}
                }
                holder.setFixedSize(res.width, res.height)
                if (holder.surface?.isValid == true) give()
                else holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) {}
                    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
                        if (width == res.width && height == res.height) { holder.removeCallback(this); give() }
                    }
                    override fun surfaceDestroyed(h: SurfaceHolder) {}
                })
            }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(worker) { image -> image.use { read(it) } }
            runCatching {
                p.unbindAll()
                p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }.onFailure { hint.text = "相机打不开：可以从相册选二维码图片" }
        }, ContextCompat.getMainExecutor(this))
    }

    /** The preview (sensor-wide, shown upright in portrait) covering the screen, its middle seen. */
    private fun fit(bufferW: Int, bufferH: Int) {
        val parent = surface.parent as View
        val pw = parent.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val ph = parent.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        // portrait: the buffer's long side runs down the screen
        val cw = minOf(bufferW, bufferH).toFloat(); val ch = maxOf(bufferW, bufferH).toFloat()
        val k = maxOf(pw / cw, ph / ch)
        surface.layoutParams = FrameLayout.LayoutParams((cw * k).toInt(), (ch * k).toInt(), Gravity.CENTER)
    }

    private fun read(image: ImageProxy) {
        if (done) return
        val plane = image.planes[0]
        val buf = plane.buffer
        val stride = plane.rowStride
        val w = image.width; val h = image.height
        // a Y plane padded past its width: rows [stride] apart (the last one may come short)
        val data = ByteArray(stride * h)
        buf.get(data, 0, minOf(buf.remaining(), data.size))
        val source = runCatching { PlanarYUVLuminanceSource(data, stride, h, 0, 0, w, h, false) }.getOrNull() ?: return
        decode(source)?.let { found(it) }
    }

    private fun decode(source: LuminanceSource): String? {
        val reader = QRCodeReader()
        for (bin in listOf(HybridBinarizer(source), GlobalHistogramBinarizer(source), HybridBinarizer(source.invert()))) {
            val r = runCatching { reader.decode(BinaryBitmap(bin), hints) }.getOrNull()
            reader.reset()
            if (r != null) return r.text
        }
        return null
    }

    private fun normalizeLink(raw: String): String? {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase()
        val presetIdx = lower.indexOf(Presets.LINK_PREFIX)
        if (presetIdx >= 0) {
            val payload = trimmed.substring(presetIdx + Presets.LINK_PREFIX.length)
                .takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
            return Presets.LINK_PREFIX + payload
        }
        return null
    }

    private fun found(text: String) {
        val parsed = normalizeLink(text)
        val cleanLink = parsed ?: text.trim()
        val presetObj = if (parsed != null) Presets.fromLink(cleanLink) else null
        if (presetObj == null) {
            runOnUiThread {
                val now = System.currentTimeMillis()
                if (now - lastWrong > 2500) {
                    lastWrong = now
                    hint.text = if (parsed != null) "这个预设二维码已损坏" else "这不是 Photo All 的预设二维码"
                }
            }
            return
        }
        done = true
        val label = "找到预设「${presetObj.name}」"
        runOnUiThread {
            window.decorView.hapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
            hint.animate().alpha(0f).setDuration(150).withEndAction { hint.text = label; hint.animate().alpha(1f).setDuration(200).start() }.start()
            // the frame closes on the code and turns to a tick, then routes straight to PresetLinkActivity
            frame.lock {
                provider?.unbindAll()
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cleanLink)).setClass(this, PresetLinkActivity::class.java)
                    .putExtra(PresetLinkActivity.EXTRA_STAY, intent.getBooleanExtra(PresetLinkActivity.EXTRA_STAY, false)))
                @Suppress("DEPRECATION") overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                finish()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != PICK || resultCode != RESULT_OK || uri == null) return
        hint.text = "正在读取图片…"
        worker.execute {
            val text = runCatching { pictureCode(uri) }.getOrNull()
            if (text == null) runOnUiThread { hint.text = "这张图片里没找到二维码" }
            else found(text)
        }
    }

    /** The code in a picture: read at a size ZXing handles well, then larger & cropped bottom region for 2:3 film cards. */
    private fun pictureCode(uri: Uri): String? {
        for (side in intArrayOf(1600, 3000)) {
            val bmp = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                val big = maxOf(info.size.width, info.size.height)
                if (big > side) d.setTargetSize(info.size.width * side / big, info.size.height * side / big)
            }
            val sw = bmp.copy(Bitmap.Config.ARGB_8888, false)
            if (sw !== bmp) bmp.recycle()
            val w = sw.width; val h = sw.height
            val px = IntArray(w * h)
            sw.getPixels(px, 0, w, 0, 0, w, h)
            decode(RGBLuminanceSource(w, h, px))?.let { sw.recycle(); return it }
            // Also probe bottom half (where 2:3 exported preset cards place compact QR blocks)
            if (h > 400) {
                val top = h / 2
                val ch = h - top
                val cpx = IntArray(w * ch)
                sw.getPixels(cpx, 0, w, 0, top, w, ch)
                decode(RGBLuminanceSource(w, ch, cpx))?.let { sw.recycle(); return it }
            }
            sw.recycle()
        }
        return null
    }

    override fun onDestroy() {
        provider?.unbindAll()
        worker.shutdown()
        super.onDestroy()
    }

    /**
     * The square to aim with: four corners, the rest dimmed a little, a line of light sweeping
     * down it while it looks. Found: the corners close in, turn the accent and a tick is drawn.
     */
    private class Frame(context: android.content.Context) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = resources.displayMetrics.density
        private var sweep = 0f
        private var locked = 0f
        private var tick = 0f
        private val accent = org.photoall.film.ui.Style.ACCENT
        private val looking = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1800; repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { sweep = it.animatedValue as Float; invalidate() }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); if (locked == 0f) looking.start() }
        override fun onDetachedFromWindow() { looking.cancel(); super.onDetachedFromWindow() }

        /** Found: closes in and ticks, then [then]. */
        fun lock(then: () -> Unit) {
            looking.cancel()
            android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260; interpolator = android.view.animation.OvershootInterpolator(1.6f)
                addUpdateListener { locked = it.animatedValue as Float; invalidate() }
                start()
            }
            android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = 180; duration = 300; interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { tick = it.animatedValue as Float; invalidate() }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: android.animation.Animator) { postDelayed({ then() }, 220) }
                })
                start()
            }
        }

        override fun onDraw(c: Canvas) {
            val full = minOf(width, height) * 0.68f
            val side = full * (1f - 0.12f * locked)
            val cy = height / 2f - 40 * d
            val r = RectF((width - side) / 2, cy - side / 2, (width + side) / 2, cy + side / 2)
            p.shader = null
            p.style = Paint.Style.FILL; p.color = ((0x59 + (0x40 * locked).toInt()).coerceAtMost(0xff) shl 24)
            c.drawRect(0f, 0f, width.toFloat(), r.top, p)
            c.drawRect(0f, r.bottom, width.toFloat(), height.toFloat(), p)
            c.drawRect(0f, r.top, r.left, r.bottom, p)
            c.drawRect(r.right, r.top, width.toFloat(), r.bottom, p)
            // the sweeping line of light
            if (locked == 0f) {
                val y = r.top + 10 * d + (r.height() - 20 * d) * sweep
                p.shader = android.graphics.LinearGradient(r.left, 0f, r.right, 0f,
                    intArrayOf(0x00ffffff, (accent and 0x00ffffff) or 0xcc000000.toInt(), 0x00ffffff), null, android.graphics.Shader.TileMode.CLAMP)
                c.drawRect(r.left + 12 * d, y - 1.2f * d, r.right - 12 * d, y + 1.2f * d, p)
                p.shader = android.graphics.LinearGradient(0f, y, 0f, y - 36 * d,
                    intArrayOf((accent and 0x00ffffff) or 0x33000000, 0x00ffffff), null, android.graphics.Shader.TileMode.CLAMP)
                c.drawRect(r.left + 12 * d, y - 36 * d, r.right - 12 * d, y, p)
                p.shader = null
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = 4 * d; p.strokeCap = Paint.Cap.ROUND
            p.color = blend(Color.WHITE, accent, locked.coerceIn(0f, 1f))
            val l = 26 * d
            for ((x, y, sx, sy) in listOf(listOf(r.left, r.top, 1f, 1f), listOf(r.right, r.top, -1f, 1f),
                    listOf(r.left, r.bottom, 1f, -1f), listOf(r.right, r.bottom, -1f, -1f))) {
                c.drawLine(x, y, x + l * sx, y, p); c.drawLine(x, y, x, y + l * sy, p)
            }
            if (tick > 0f) {
                // a round of the accent and a tick drawn in it
                val rr = 34 * d * minOf(1f, tick * 1.4f)
                p.style = Paint.Style.FILL; p.color = accent
                c.drawCircle(r.centerX(), r.centerY(), rr, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 5 * d; p.color = 0xff111114.toInt()
                val path = android.graphics.Path().apply {
                    moveTo(r.centerX() - 14 * d, r.centerY() + 1 * d)
                    lineTo(r.centerX() - 4 * d, r.centerY() + 11 * d)
                    lineTo(r.centerX() + 16 * d, r.centerY() - 10 * d)
                }
                val m = android.graphics.PathMeasure(path, false)
                val part = android.graphics.Path()
                m.getSegment(0f, m.length * tick, part, true)
                c.drawPath(part, p)
            }
        }

        private fun blend(a: Int, b: Int, t: Float): Int {
            fun ch(s: Int) = (((a shr s) and 255) * (1 - t) + ((b shr s) and 255) * t).toInt() shl s
            return 0xff000000.toInt() or ch(16) or ch(8) or ch(0)
        }
    }

    companion object {
        private const val PERMISSION = 7
        private const val PICK = 8
    }
}
