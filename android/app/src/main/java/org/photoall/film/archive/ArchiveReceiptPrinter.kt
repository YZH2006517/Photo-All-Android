package org.photoall.film.archive

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.photoall.film.ui.Haptics
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Real Three.js PBR 3D Bottom-Up Thermal Receipt Printer host view, matching the physical 3D
 * modelling pipeline of Photo All's 135 film cartridge (`assets/cartridge3d/printer.html` +
 * `printermodel.js`).
 *
 * - Sculpted beveled anodized aluminum 3D printer sits at the bottom with rotating knurled side
 *   wheel, matte rubber platen roller, extruded brushed-steel sawtooth tear blade, tactile 3D
 *   FEED/CUT keycaps, dual translucent LEDs, and grounded studio shadows.
 * - Paper feeds UPWARD out of the recessed top chute as a curved 3D ribbon with serrated top edge:
 *   1. [printDotMatrixTicket]: renders darkroom film/paper/format/optic blind-box receipts at true
 *      58mm vertical proportion (1:1.60) on crisp neutral thermal white paper with genuine dot-matrix
 *      print-head rasterization.
 *   2. [printShareCard]: feeds an unmodified QR share card Bitmap upward at its exact natural aspect
 *      ratio and paper color without altering the exported/shared card image.
 * - Drag upward / diagonally on the paper to peel & tear off along the sawtooth blade; drag
 *   horizontally on the printer body to inspect the 3D hardware.
 * - If WebGL fails on a device, automatically falls back to a clean static preview and informs the user.
 */
@SuppressLint("SetJavaScriptEnabled")
class ThermalReceiptPrinterView(context: Context) : FrameLayout(context) {

    data class TicketData(
        val orderNo: Int,
        val filmName: String,
        val filmMeta: String,
        val paperName: String,
        val formatName: String,
        val opticName: String,
        val palette: IntArray,
        val timestamp: String = SimpleDateFormat("HH:mm", Locale.US).format(Date()),
    )

    companion object {
        private val sharedEncodePool = Executors.newSingleThreadExecutor { r ->
            Thread(r, "printer-encode").apply { isDaemon = true }
        }
        private val poolMain = Handler(Looper.getMainLooper())
        private var warmWeb: WebView? = null
        private var warmReady = false
        private var warmProxy: BridgeProxy? = null

        private class BridgeProxy {
            @Volatile var target: ThermalReceiptPrinterView? = null
            @JavascriptInterface fun onReady() {
                poolMain.post {
                    val t = target
                    if (t != null) t.handleReady() else warmReady = true
                }
            }
            @JavascriptInterface fun onHapticTick() {
                poolMain.post { target?.let { Haptics.tick(it) } }
            }
            @JavascriptInterface fun onHapticConfirm() {
                poolMain.post { target?.let { Haptics.confirm(it) } }
            }
            @JavascriptInterface fun onPrinted() {
                poolMain.post { target?.handlePrinted() }
            }
            @JavascriptInterface fun onTorn() {
                poolMain.post { target?.handleTorn() }
            }
            @JavascriptInterface fun onWebGlError(msg: String) {
                poolMain.post { target?.handleWebGlError(msg) }
            }
        }

        private fun buildPrinterWebView(base: Context, proxy: BridgeProxy): WebView {
            val wrap = MutableContextWrapper(base)
            val wv = object : WebView(wrap) {
                override fun onTouchEvent(event: MotionEvent): Boolean {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    return super.onTouchEvent(event)
                }
            }
            wv.setBackgroundColor(Color.TRANSPARENT)
            wv.overScrollMode = View.OVER_SCROLL_NEVER
            wv.isVerticalScrollBarEnabled = false
            wv.isHorizontalScrollBarEnabled = false
            wv.settings.apply {
                javaScriptEnabled = true
                allowFileAccess = true
                domStorageEnabled = false
                useWideViewPort = false
                loadWithOverviewMode = false
            }
            wv.addJavascriptInterface(proxy, "AndroidPrinter")
            wv.webChromeClient = WebChromeClient()
            wv.loadUrl("file:///android_asset/cartridge3d/printer.html")
            return wv
        }

        /** Pre-compiles Three.js PBR shaders off-screen (demand-rendered: 0% idle GPU) so 胶片盲盒 appears on Frame 0. */
        fun prewarm(context: Context) {
            val app = context.applicationContext
            poolMain.post {
                if (warmWeb != null) return@post
                runCatching {
                    val proxy = BridgeProxy()
                    warmReady = false
                    warmProxy = proxy
                    warmWeb = buildPrinterWebView(app, proxy)
                }
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var encodeGen = 0

    private var web: WebView? = null
    private var activeProxy: BridgeProxy? = null
    private var webReady = false
    private var degraded = false
    private var pendingJs: String? = null
    private var onTornCallback: (() -> Unit)? = null
    private var onPrintedCallback: (() -> Unit)? = null

    private var printingState = false
    private var tornState = false

    // Fallback views (only instantiated if WebGL initialization fails)
    private var fallbackCard: Bitmap? = null
    private var fallbackTicket: TicketData? = null

    val isPrinting: Boolean get() = printingState
    val isTorn: Boolean get() = tornState

    init {
        setBackgroundColor(Color.TRANSPARENT)
        clipChildren = false
        clipToPadding = false
        initWebView()
    }

    private fun initWebView() {
        val reused = warmWeb
        val reusedProxy = warmProxy
        val alreadyReady = warmReady
        warmWeb = null
        warmProxy = null
        warmReady = false

        val wv = if (reused != null && reusedProxy != null) {
            (reused.parent as? ViewGroup)?.removeView(reused)
            (reused.context as? MutableContextWrapper)?.baseContext = context
            reusedProxy.target = this
            activeProxy = reusedProxy
            webReady = alreadyReady
            reused.onResume()
            reused
        } else {
            val proxy = BridgeProxy().also { it.target = this }
            activeProxy = proxy
            webReady = false
            buildPrinterWebView(context, proxy)
        }
        if (!webReady) {
            wv.alpha = 0f
            wv.translationY = 14f * resources.displayMetrics.density
        }
        addView(wv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        web = wv
        if (webReady) {
            wv.post { wv.evaluateJavascript("window.dispatchEvent(new Event('resize'));", null) }
        }
    }

    private fun handleReady() {
        val firstReady = !webReady
        webReady = true
        if (firstReady) {
            web?.let { wv ->
                if (wv.alpha < 0.99f) {
                    wv.animate().alpha(1f).translationY(0f).setDuration(240L)
                        .setInterpolator(ArchiveGlass.EASE_EMPHASIZED).withLayer().start()
                }
            }
        }
        pendingJs?.let { js ->
            pendingJs = null
            web?.evaluateJavascript(js, null)
        }
    }

    private fun handlePrinted() {
        printingState = false
        onPrintedCallback?.invoke()
    }

    private fun handleTorn() {
        printingState = false
        tornState = true
        onTornCallback?.invoke()
    }

    private fun handleWebGlError(msg: String) {
        enterFallbackMode("3D 打印机 WebGL 不可用，已降级为静态视图：$msg")
    }

    fun setOnTornListener(listener: () -> Unit) {
        onTornCallback = listener
    }

    fun setOnPrintedListener(listener: () -> Unit) {
        onPrintedCallback = listener
    }

    /** Cleanly stops and frees the Three.js WebView once the printer stage has exited. */
    fun releaseWebView() {
        encodeGen++
        main.removeCallbacksAndMessages(null)
        activeProxy?.target = null
        activeProxy = null
        web?.let {
            removeView(it)
            it.destroy()
        }
        web = null
        webReady = false
    }

    /** Prints a blind-box darkroom gear receipt using genuine dot-matrix thermal rasterization in 3D. */
    fun printDotMatrixTicket(data: TicketData, animate: Boolean = true) {
        fallbackTicket = data
        fallbackCard = null
        tornState = false
        printingState = animate

        if (degraded) {
            renderFallbackViews()
            if (animate) main.postDelayed({ printingState = false; onPrintedCallback?.invoke() }, 450L)
            else onPrintedCallback?.invoke()
            return
        }

        val palArr = JSONArray()
        for (c in data.palette) {
            palArr.put(String.format(Locale.US, "#%06x", c and 0xffffff))
        }
        val payload = JSONObject().apply {
            put("orderNo", data.orderNo)
            put("filmName", data.filmName)
            put("filmMeta", data.filmMeta)
            put("paperName", data.paperName)
            put("formatName", data.formatName)
            put("opticName", data.opticName)
            put("palette", palArr)
            put("timestamp", data.timestamp)
        }.toString()

        val js = "window.printTicket && window.printTicket(${JSONObject.quote(payload)}, $animate);"
        dispatchJs(js)
        if (animate) {
            main.postDelayed({ printingState = false }, 1200L)
        }
    }

    /**
     * Feeds an existing unmodified QR share card Bitmap upward out of the 3D thermal printer.
     * Encodes a compact WebP preview off the main thread (~20x smaller than raw 1080p PNG)
     * for instant JS bridge & WebGL upload while leaving the full-res [card] untouched.
     */
    fun printShareCard(card: Bitmap, tearPrompt: String = "↑ 向上拉撕下分享 ↑", animate: Boolean = true) {
        fallbackCard = card
        fallbackTicket = null
        tornState = false
        printingState = animate

        if (degraded) {
            renderFallbackViews()
            if (animate) main.postDelayed({ printingState = false; onPrintedCallback?.invoke() }, 450L)
            else onPrintedCallback?.invoke()
            return
        }

        val gen = ++encodeGen
        sharedEncodePool.execute {
            val dataUrl = runCatching {
                val maxW = 540
                val src = if (card.width > maxW) {
                    val h = ((card.height.toLong() * maxW) / card.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(card, maxW, h, true)
                } else card
                try {
                    val baos = ByteArrayOutputStream(24 * 1024)
                    val fmt = if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.JPEG
                    val mime = if (android.os.Build.VERSION.SDK_INT >= 30) "image/webp" else "image/jpeg"
                    src.compress(fmt, 86, baos)
                    "data:$mime;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                } finally {
                    if (src !== card) src.recycle()
                }
            }.getOrNull() ?: return@execute

            main.post {
                if (gen != encodeGen || web == null || degraded) return@post
                val js = "window.printShareCardData && window.printShareCardData(${JSONObject.quote(dataUrl)}, ${JSONObject.quote(tearPrompt)}, $animate);"
                dispatchJs(js)
                if (animate) {
                    main.postDelayed({ printingState = false }, 1200L)
                }
            }
        }
    }

    fun triggerTearOff() {
        if (printingState || tornState) return
        if (degraded) {
            tornState = true
            onTornCallback?.invoke()
            return
        }
        dispatchJs("window.triggerTearOff && window.triggerTearOff();")
    }

    private fun dispatchJs(js: String) {
        val wv = web ?: return
        if (webReady) {
            wv.evaluateJavascript(js, null)
        } else {
            pendingJs = js
        }
    }

    private fun enterFallbackMode(reason: String) {
        if (degraded) return
        degraded = true
        printingState = false
        Toast.makeText(context, reason, Toast.LENGTH_SHORT).show()
        web?.let { removeView(it); it.destroy() }
        web = null
        renderFallbackViews()
    }

    private fun renderFallbackViews() {
        removeAllViews()
        val card = fallbackCard
        if (card != null) {
            addView(ImageView(context).apply {
                setImageBitmap(card)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setOnClickListener { triggerTearOff() }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            return
        }
        val t = fallbackTicket ?: return
        addView(TextView(context).apply {
            text = "PHOTO ALL LAB · NO.${String.format(Locale.US, "%03d", t.orderNo)}\n" +
                "01 胶卷：${t.filmName} (${t.filmMeta})\n" +
                "02 相纸：${t.paperName}\n" +
                "03 画幅：${t.formatName}\n" +
                "04 工艺：${t.opticName}\n\n点击装机开拍"
            textSize = 13f
            setTextColor(0xff16181c.toInt())
            setBackgroundColor(0xfff6f7f5.toInt())
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { triggerTearOff() }
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    override fun onDetachedFromWindow() {
        encodeGen++
        main.removeCallbacksAndMessages(null)
        web?.let {
            removeView(it)
            it.destroy()
        }
        web = null
        webReady = false
        super.onDetachedFromWindow()
    }
}
