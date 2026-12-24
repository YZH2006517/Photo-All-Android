package org.photoall.film.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.photoall.film.archive.ThermalReceiptPrinterView
import xyz.photoall.qrgarden.InlineQrGardenView
import java.io.File
import java.util.concurrent.Executors

/**
 * Compact thermal-printer QR share dialog (used by LUT Atelier's WebView bridge).
 * Prints the QR receipt upward out of the 3D Thermal Receipt Printer, then smoothly
 * morphs in-place inside that same printer slot into a randomized, chrome-free 3D diorama
 * (InlineQrGardenView) — never displaying a standalone QR Garden page.
 */
object QrGardenDialog {
    private val EASE = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val renderPool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "qr-dialog-render").apply { isDaemon = true }
    }

    @JvmStatic
    @JvmOverloads
    fun show(
        activity: Activity,
        title: String = "分享二维码",
        initialText: String = "",
        initialTheme: Int = 0,
        copyLink: String? = null,
        classicLabel: String? = null,
        onClassic: (() -> Unit)? = null,
        receiptSubtitle: String = "用手机相机或 Photo All 扫码导入",
        receiptCardAsync: (() -> Bitmap?)? = null,
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val main = Handler(Looper.getMainLooper())
        val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        val displayTitle = title.ifBlank { "分享二维码" }
        val payload = initialText.ifBlank { copyLink.orEmpty() }

        var cardBitmap: Bitmap? = null
        var closing = false
        var handedOff = false
        var fallback: Runnable? = null

        val diorama = InlineQrGardenView(activity, payload, true).apply {
            alpha = 0f
            scaleX = 0.90f
            scaleY = 0.90f
            translationY = dp(16f).toFloat()
        }
        val printer = ThermalReceiptPrinterView(activity)
        val printerSlot = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            addView(diorama, FrameLayout.LayoutParams(-1, -1))
            addView(printer, FrameLayout.LayoutParams(-1, -1))
        }

        fun handoffTo3D(delayMs: Long) {
            if (handedOff || closing) return
            handedOff = true
            fallback?.let { main.removeCallbacks(it) }
            main.postDelayed({
                if (closing) return@postDelayed
                Haptics.confirm(printerSlot)
                printer.animate().cancel()
                printer.animate()
                    .alpha(0f)
                    .translationY(dp(64f).toFloat())
                    .scaleX(0.88f)
                    .scaleY(0.88f)
                    .setDuration(420L)
                    .setInterpolator(EASE)
                    .withEndAction {
                        printer.visibility = View.GONE
                        printer.releaseWebView()
                    }
                    .start()
                diorama.animate().cancel()
                diorama.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(440L)
                    .setInterpolator(EASE)
                    .start()
                diorama.revealFromPrint()
            }, delayMs)
        }

        fun shareCardNow() {
            val c = cardBitmap ?: return
            runCatching {
                val dir = File(activity.cacheDir, "share").apply { mkdirs() }
                val file = File(dir, "PhotoAll_QR_${System.currentTimeMillis() / 1000}.png")
                file.outputStream().use { c.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
                activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    if (payload.isNotBlank()) putExtra(Intent.EXTRA_TEXT, "$displayTitle\n$payload")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "分享二维码"))
            }.onFailure { Toast.makeText(activity, "分享失败", Toast.LENGTH_SHORT).show() }
        }

        fun key(text: String, filled: Boolean, onClick: (TextView) -> Unit) = TextView(activity).apply {
            this.text = text
            textSize = 14f
            typeface = Style.medium
            gravity = Gravity.CENTER
            isSingleLine = true
            setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_SP)
            setTextColor(if (filled) Style.BG else Style.TEXT)
            background = Style.surface(activity, fill = if (filled) Style.ACCENT else Style.SURFACE_2, radiusDp = 14f)
            Style.pressable(this)
            setOnClickListener { onClick(this) }
        }

        fun done(k: TextView, said: String) {
            val was = k.text
            k.animate().cancel()
            k.text = said
            Haptics.confirm(k)
            k.scaleX = 0.94f; k.scaleY = 0.94f
            k.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(OvershootInterpolator(2f)).start()
            k.postDelayed({ k.text = was }, 1500)
        }

        val shade = FrameLayout(activity)
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20f), dp(20f), dp(20f), dp(20f))
            background = Style.surface(activity, fill = Style.SURFACE, radiusDp = 26f, stroke = Style.HAIRLINE)
            elevation = dp(12f).toFloat()
            isClickable = true
            addView(TextView(activity).apply {
                text = "分享二维码"; textSize = 12f; setTextColor(Style.TEXT_3); gravity = Gravity.CENTER
            })
            addView(TextView(activity).apply {
                text = displayTitle; textSize = 19f; typeface = Style.medium; setTextColor(Style.TEXT); gravity = Gravity.CENTER
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2f), 0, dp(10f))
            })
            addView(printerSlot, LinearLayout.LayoutParams(dp(292f), dp(356f)))
            addView(TextView(activity).apply {
                text = receiptSubtitle; textSize = 12f; setTextColor(Style.TEXT_2); gravity = Gravity.CENTER
                setPadding(0, dp(10f), 0, dp(12f))
            })
            addView(LinearLayout(activity).apply {
                if (payload.isNotBlank()) {
                    addView(key("复制链接", false) { k ->
                        (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                            ?.setPrimaryClip(ClipData.newPlainText(displayTitle, payload))
                        done(k, "已复制 ✓")
                    }, LinearLayout.LayoutParams(0, dp(44f), 1f))
                }
                addView(key("存到相册", false) { k ->
                    val c = cardBitmap ?: return@key
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, "PhotoAll_QR_${System.currentTimeMillis() / 1000}.png")
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Photo All")
                    }
                    val ok = runCatching {
                        val uri = activity.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
                        activity.contentResolver.openOutputStream(uri)!!.use { c.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }.isSuccess
                    done(k, if (ok) "已存好 ✓" else "没能存")
                }, LinearLayout.LayoutParams(0, dp(44f), 1f).apply {
                    if (payload.isNotBlank()) marginStart = dp(8f)
                })
                addView(key("分享", true) { _ -> shareCardNow() }, LinearLayout.LayoutParams(0, dp(44f), 1f).apply {
                    marginStart = dp(8f)
                })
            }, LinearLayout.LayoutParams(-1, -2))
        }

        fun close() {
            if (closing) return
            closing = true
            fallback?.let { main.removeCallbacks(it) }
            shade.animate().setDuration(200).withEndAction { runCatching { dialog.dismiss() } }
                .setUpdateListener { shade.setBackgroundColor(((1 - it.animatedFraction) * 0x99).toInt() shl 24) }.start()
            panel.animate().scaleX(0.92f).scaleY(0.92f).alpha(0f).translationY(dp(18f).toFloat())
                .setDuration(200).setInterpolator(EASE).start()
        }

        printer.setOnPrintedListener { handoffTo3D(360L) }
        printer.setOnTornListener { handoffTo3D(0L) }

        shade.addView(panel, FrameLayout.LayoutParams(dp(324f), -2, Gravity.CENTER))
        shade.setOnClickListener { close() }
        dialog.setContentView(shade)
        dialog.window?.setLayout(-1, -1)
        dialog.setOnKeyListener { _, code, e ->
            if (code == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) { close(); true } else false
        }
        dialog.setOnDismissListener {
            closing = true
            fallback?.let { main.removeCallbacks(it) }
            printer.releaseWebView()
            diorama.release()
        }

        panel.alpha = 0f
        panel.scaleX = 0.92f
        panel.scaleY = 0.92f
        panel.translationY = dp(18f).toFloat()
        dialog.show()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240
            addUpdateListener { shade.setBackgroundColor(((it.animatedValue as Float) * 0x99).toInt() shl 24) }
        }.start()
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
            .setDuration(300).setInterpolator(EASE).start()

        renderPool.execute {
            val bmp = runCatching {
                receiptCardAsync?.invoke() ?: buildDefaultReceiptCard(displayTitle, receiptSubtitle, payload)
            }.getOrNull()
            main.post {
                if (closing || handedOff) return@post
                cardBitmap = bmp
                if (bmp != null) {
                    printer.printShareCard(bmp, tearPrompt = "", animate = true)
                    val guard = Runnable { handoffTo3D(0L) }
                    fallback = guard
                    main.postDelayed(guard, 2900L)
                } else {
                    handoffTo3D(0L)
                }
            }
        }
    }

    /** Synthesizes a crisp thermal-white QR share receipt card when no custom card is supplied. */
    private fun buildDefaultReceiptCard(title: String, subtitle: String, payload: String): Bitmap? {
        if (payload.isBlank()) return null
        val qr = runCatching { QrCode.encode(payload, QrCode.Ecc.M) }
            .recoverCatching { QrCode.encode(payload, QrCode.Ecc.L) }
            .getOrNull() ?: return null
        val scale = maxOf(4, 960 / (qr.size + 8))
        val qrBmp = qr.bitmap(scale)
        val pad = scale * 2
        val textH = scale * 10
        val out = Bitmap.createBitmap(qrBmp.width + pad * 2, qrBmp.height + pad * 2 + textH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        c.drawBitmap(qrBmp, pad.toFloat(), pad.toFloat(), null)
        qrBmp.recycle()
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff1c1c1e.toInt()
            textAlign = Paint.Align.CENTER
            textSize = scale * 4.0f
            typeface = Style.medium
        }
        val cleanTitle = if (title.length > 22) title.take(21) + "…" else title
        c.drawText("Photo All · $cleanTitle", out.width / 2f, qrBmp.height + pad + textH * 0.45f, p)
        p.textSize = scale * 2.6f
        p.color = 0xff8e8e93.toInt()
        p.typeface = Style.regular
        c.drawText(subtitle, out.width / 2f, qrBmp.height + pad + textH * 0.80f, p)
        return out
    }
}
