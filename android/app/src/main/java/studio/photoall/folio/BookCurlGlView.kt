package studio.photoall.folio

import android.content.Context
import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Immutable snapshot of the 3D `PhotoBookSimple` scene for lock-free UI -> GL thread handoff.
 */
data class BookRenderState(
    val surface: Surface,
    val deskColor: BookColor?,
    val binding: BookBinding,
    val coverMaterial: CoverMaterial,
    val paperMaterial: PaperMaterial,
    val coverColor: Int,
    val paperColor: Int,
    val insetTop: Float,
    val insetBottom: Float,
    val single: Boolean,
    val totalSheets: Int,
    val coverBitmap: Bitmap?,
    val fromLeft: Bitmap?,
    val fromRight: Bitmap?,
    val fromClosed: Boolean,
    val fromLeftSheets: Int,
    val fromRightSheets: Int,
    val turning: Boolean = false,
    val toLeft: Bitmap? = null,
    val toRight: Bitmap? = null,
    val toClosed: Boolean = false,
    val toLeftSheets: Int = 0,
    val toRightSheets: Int = 0,
    val progress: Float = 0f,
    val direction: Int = 1,
    val grab: Float = 0.73f,
    /** Camera elevation blend: 0 = reading (0.90 rad), 1 = overhead editing (1.54 rad). */
    val flat: Float = 0f,
)

/**
 * Dedicated-GL-Thread OpenGL ES 3.0 3D Photo-Book Renderer (1:1 port of `PhotoBookSimple` Metal engine):
 * - Pass 1: 1536×1536 depth shadow map FBO (`GL_DEPTH_COMPONENT24`)
 * - Pass 2: 4× MSAA (when available) 3D PBR lighting pass executing the exact GLSL ES 3.00 port of `Book.metal`:
 *   - 32-tap Poisson disk PCF soft shadows + receiver slope bias + blocker penumbra search + contact shadow
 *   - Procedural linen weave, compressed paperboard, uncoated cellulose fibers, satin photo pearl microrelief,
 *     laminated thick matte stock, and layered page-block cut-edge tinting
 *   - Exponential gutter AO `1 - 0.27·e^(-d/6.5) - 0.09·e^(-d/30)` + 24% side-edge darkening + edge contact shadow
 * - 8-slot LRU mipmapped GPU page texture pool with `glTexSubImage2D` reuse & idle background prewarming
 * - Coalesced lock-free frame dispatch on `HandlerThread("PhotoZine-GL")`: zero GL calls or texture stalls on UI thread.
 */
class BookCurlGlView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    @Volatile var gpuAvailable = true
        private set
    var onGpuFallback: ((String) -> Unit)? = null

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var eglConfig: EGLConfig? = null

    @Volatile private var viewW = 0
    @Volatile private var viewH = 0
    private var surfaceW = 0
    private var surfaceH = 0
    private var ready = false

    @Volatile private var latestState: BookRenderState? = null
    private val renderScheduled = AtomicBoolean(false)
    private val renderRunnable = Runnable {
        renderScheduled.set(false)
        renderCurrentStateOnGlThread()
    }

    // Programs & cached uniforms
    private var shadowProg = 0
    private var shLightLoc = -1

    private var bookProg = 0
    private var bkCameraLoc = -1
    private var bkLightLoc = -1
    private var bkEyeLoc = -1
    private var bkSunLoc = -1
    private var bkSettingsLoc = -1
    private var bkColorLoc = -1
    private var bkParamsLoc = -1
    private var bkOpticsLoc = -1
    private var bkArtLoc = -1
    private var bkShadowLoc = -1

    // Shadow map FBO & depth texture (768² + IGN-rotated 16-tap PCF gives smooth soft shadows at 120fps)
    // CPU emulation is not the shipping mobile GPU budget. Rasterize fewer
    // pixels here while keeping the same mesh, materials and physical model.
    private val softwarePreview=android.os.Build.HARDWARE.contains("ranchu",ignoreCase=true) ||
        android.os.Build.PRODUCT.startsWith("sdk_") || android.os.Build.MODEL.contains("Emulator",ignoreCase=true)
    private val shadowSize = if(softwarePreview)384 else 1536
    private var shadowFbo = 0
    private var shadowTex = 0

    // Dynamic mesh VBO / IBO + 1×1 white fallback texture
    private var vbo = 0
    private var ibo = 0
    private var vboCap = 0
    private var iboCap = 0
    private var whiteTex = 0

    // Reusable 3D mesh builder & scratch math arrays (zero per-frame large allocations)
    private val mesh = PhotoBookEngine.MeshBuilder()
    private val camMat = FloatArray(16)
    private val camView = FloatArray(16)
    private val camProj = FloatArray(16)
    private val camEye = FloatArray(3)
    private var cachedForm: PhotoBookEngine.BookForm? = null

    // Geometry & shadow dirty-tracking so camera-only glides (panel open/close, pitch tilt) skip mesh rebuild & shadow pass
    private var meshValid = false
    private var shadowValid = false
    private var lastBinding: BookBinding? = null
    private var lastPaperMat: PaperMaterial? = null
    private var lastTotalSheets = -1
    private var lastFromClosed = false
    private var lastFromLeftSheets = -1
    private var lastFromRightSheets = -1
    private var lastTurning = false
    private var lastToClosed = false
    private var lastToLeftSheets = -1
    private var lastToRightSheets = -1
    private var lastProgress = Float.NaN
    private var lastDirection = 0
    private var lastGrab = Float.NaN
    private var lastSurface: Surface? = null
    private var lastDeskColor: BookColor? = null
    private var lastCoverMat: CoverMaterial? = null
    private var lastCoverColor = 0
    private var lastPaperColor = 0
    private var lastCoverKey = 0L
    private var lastFromLeftKey = 0L
    private var lastFromRightKey = 0L
    private var lastToLeftKey = 0L
    private var lastToRightKey = 0L

    @Volatile private var pendingPrewarm: List<Bitmap> = emptyList()

    // 8-slot LRU GPU page texture pool (reuses GPU storage via glTexSubImage2D on matching dimensions)
    private class TexSlot(
        val texId: Int,
        var key: Long = 0L,
        var width: Int = 0,
        var height: Int = 0,
        var lastUsed: Long = 0L,
        var frameTag: Long = 0L,
    )
    private val pool = ArrayList<TexSlot>(8)
    private var useClock = 0L
    private var frameCounter = 0L

    init {
        holder.addCallback(this)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 1 && h > 1) {
            viewW = w
            viewH = h
            // Native resolution on real GPUs for razor-sharp 3D book edges (zero downsampling jaggies)
            val longEdge = max(w, h)
            val scale = if (softwarePreview) (520f / kotlin.math.min(w, h)).coerceAtMost(1f) else (3200f / longEdge).coerceAtMost(1f)
            val rw = max(2, ((w * scale).toInt()) and 1.inv())
            val rh = max(2, ((h * scale).toInt()) and 1.inv())
            holder.setFixedSize(rw, rh)
        }
    }

    fun submitState(state: BookRenderState) {
        latestState = state
        if (gpuAvailable) requestRender()
    }

    fun prewarmTextures(bitmaps: List<Bitmap>) {
        if (!gpuAvailable || bitmaps.isEmpty()) return
        val refs = bitmaps.filter { !it.isRecycled }
        if (refs.isEmpty()) return
        pendingPrewarm = refs
        val h = glHandler ?: return
        h.post {
            if (!ready || eglDisplay == EGL14.EGL_NO_DISPLAY) return@post
            if (latestState?.turning == true) return@post
            for (bmp in refs) {
                if (renderScheduled.get() || latestState?.turning == true) break
                if (!bmp.isRecycled) resolveTexture(bmp, prewarm = true)
            }
        }
    }

    private fun requestRender() {
        val h = glHandler ?: return
        if (renderScheduled.compareAndSet(false, true)) {
            h.post(renderRunnable)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val frame = holder.surfaceFrame
        val initW = frame.width()
        val initH = frame.height()
        val nativeSurface = holder.surface
        val thread = HandlerThread("PhotoZine-GL", android.os.Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
        val handler = Handler(thread.looper)
        glThread = thread
        glHandler = handler
        handler.post {
            if (initW > 1 && initH > 1) {
                surfaceW = initW
                surfaceH = initH
            }
            initEgl(nativeSurface)
            if (ready && surfaceW > 1 && surfaceH > 1 && latestState != null) {
                renderCurrentStateOnGlThread()
            }
            val queued = pendingPrewarm
            if (ready && queued.isNotEmpty()) {
                handler.post {
                    if (!ready || latestState?.turning == true) return@post
                    for (bmp in queued) {
                        if (renderScheduled.get() || latestState?.turning == true) break
                        if (!bmp.isRecycled) resolveTexture(bmp, prewarm = true)
                    }
                }
            }
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        glHandler?.post {
            surfaceW = width
            surfaceH = height
            if (ready && latestState != null) renderCurrentStateOnGlThread()
        }
        if(softwarePreview) android.util.Log.i("Folio","software emulator surface ${width}x$height")
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val h = glHandler
        val t = glThread
        glHandler = null
        glThread = null
        if (h != null) {
            val latch = CountDownLatch(1)
            h.post {
                releaseEgl()
                latch.countDown()
            }
            try { latch.await(300, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
        }
        t?.quitSafely()
    }

    // ---- EGL & GLES 3.0 Initialization (GL Thread Only) -----------------------------------------

    private fun chooseConfig(display: EGLDisplay): EGLConfig {
        val msaa4 = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 24,
            EGL14.EGL_SAMPLE_BUFFERS, 1, EGL14.EGL_SAMPLES, 4,
            EGL14.EGL_NONE,
        )
        val msaa2 = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 24,
            EGL14.EGL_SAMPLE_BUFFERS, 1, EGL14.EGL_SAMPLES, 2,
            EGL14.EGL_NONE,
        )
        val depth24 = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 24,
            EGL14.EGL_NONE,
        )
        val depth16 = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 16,
            EGL14.EGL_NONE,
        )
        // Always prefer hardware 4x MSAA (fast on-chip tile GMEM on Adreno/Mali) for silky smooth 3D book edges
        val attempts = if (softwarePreview) arrayOf(depth24, depth16) else arrayOf(msaa4, msaa2, depth24, depth16)
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        for (att in attempts) {
            if (EGL14.eglChooseConfig(display, att, 0, configs, 0, 1, num, 0) && num[0] > 0 && configs[0] != null) {
                return configs[0]!!
            }
        }
        error("no ES3 depth config")
    }

    private fun initEgl(nativeSurface: android.view.Surface) {
        try {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val vers = IntArray(2)
            check(EGL14.eglInitialize(eglDisplay, vers, 0, vers, 1)) { "eglInitialize failed" }
            eglConfig = chooseConfig(eglDisplay)
            eglContext = EGL14.eglCreateContext(
                eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
            )
            check(eglContext != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, nativeSurface, intArrayOf(EGL14.EGL_NONE), 0)
            check(eglSurface != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed" }
            check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) { "eglMakeCurrent failed" }
            // Choreographer/ValueAnimator already paces state submission at VSync; swapInterval(0) avoids double-VSync stalls
            EGL14.eglSwapInterval(eglDisplay, 0)

            // Compile & link PhotoBookSimple shaders
            shadowProg = linkProgram(SHADOW_VS, SHADOW_FS)
            shLightLoc = GLES30.glGetUniformLocation(shadowProg, "uLight")

            bookProg = linkProgram(BOOK_VS, BOOK_FS)
            bkCameraLoc = GLES30.glGetUniformLocation(bookProg, "uCamera")
            bkLightLoc = GLES30.glGetUniformLocation(bookProg, "uLight")
            bkEyeLoc = GLES30.glGetUniformLocation(bookProg, "uEye")
            bkSunLoc = GLES30.glGetUniformLocation(bookProg, "uSun")
            bkSettingsLoc = GLES30.glGetUniformLocation(bookProg, "uSettings")
            bkColorLoc = GLES30.glGetUniformLocation(bookProg, "uMatColor")
            bkParamsLoc = GLES30.glGetUniformLocation(bookProg, "uMatParams")
            bkOpticsLoc = GLES30.glGetUniformLocation(bookProg, "uMatOptics")
            bkArtLoc = GLES30.glGetUniformLocation(bookProg, "uArt")
            bkShadowLoc = GLES30.glGetUniformLocation(bookProg, "uShadow")

            // Buffers
            val bufs = IntArray(2)
            GLES30.glGenBuffers(2, bufs, 0)
            vbo = bufs[0]
            ibo = bufs[1]

            // Shadow map FBO (depth-only 1536×1536)
            val fbos = IntArray(1); GLES30.glGenFramebuffers(1, fbos, 0); shadowFbo = fbos[0]
            val texs = IntArray(2); GLES30.glGenTextures(2, texs, 0)
            shadowTex = texs[0]; whiteTex = texs[1]

            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex)
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24,
                shadowSize, shadowSize, 0, GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null,
            )
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_NONE)

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT,
                GLES30.GL_TEXTURE_2D, shadowTex, 0,
            )
            GLES30.glDrawBuffers(1, intArrayOf(GLES30.GL_NONE), 0)
            GLES30.glReadBuffer(GLES30.GL_NONE)
            val fboStatus = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            check(fboStatus == GLES30.GL_FRAMEBUFFER_COMPLETE) { "shadow FBO incomplete: $fboStatus" }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

            // 1×1 white fallback texture
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, whiteTex)
            val whitePx = ByteBuffer.allocateDirect(4).put(byteArrayOf(-1, -1, -1, -1)).apply { position(0) }
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, 1, 1, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, whitePx)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)

            // 8-slot LRU mipmapped artwork texture pool
            val poolIds = IntArray(8)
            GLES30.glGenTextures(8, poolIds, 0)
            pool.clear()
            for (id in poolIds) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
                pool += TexSlot(id)
            }

            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthFunc(GLES30.GL_LEQUAL)
            GLES30.glDisable(GLES30.GL_BLEND)
            ready = true
        } catch (t: Throwable) {
            gpuAvailable = false
            ready = false
            releaseEgl()
            val msg = t.message ?: "OpenGL ES 3.0 不可用"
            post {
                visibility = GONE
                onGpuFallback?.invoke(msg)
            }
        }
    }

    private fun releaseEgl() {
        ready = false
        meshValid = false
        shadowValid = false
        cachedForm = null
        vboCap = 0
        iboCap = 0
        pool.clear()
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    private fun bmpKey(bmp: Bitmap?): Long =
        if (bmp == null || bmp.isRecycled) 0L
        else (System.identityHashCode(bmp).toLong() shl 32) or (bmp.generationId.toLong() and 0xffffffffL)

    private fun resolveTexture(bmp: Bitmap?, prewarm: Boolean = false): Int {
        if (bmp == null || bmp.isRecycled) return 0
        val key = (System.identityHashCode(bmp).toLong() shl 32) or (bmp.generationId.toLong() and 0xffffffffL)
        for (slot in pool) {
            if (slot.key == key) {
                slot.lastUsed = ++useClock
                if (!prewarm) slot.frameTag = frameCounter
                return slot.texId
            }
        }
        var victim: TexSlot? = null
        for (slot in pool) {
            if (!prewarm && slot.frameTag == frameCounter) continue
            if (victim == null || slot.lastUsed < victim.lastUsed) victim = slot
        }
        val slot = victim ?: pool[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, slot.texId)
        val bw = bmp.width; val bh = bmp.height
        if (slot.width == bw && slot.height == bh && slot.key != 0L) {
            GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bmp)
        } else {
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
            slot.width = bw; slot.height = bh
        }
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        slot.key = key
        slot.lastUsed = ++useClock
        if (!prewarm) slot.frameTag = frameCounter
        return slot.texId
    }

    // ---- 2-Pass PhotoBookSimple Frame Renderer (GL Thread Only) ---------------------------------

    private var turnLast=0L
    private val turnIntervals=ArrayList<Double>(160)

    private fun renderCurrentStateOnGlThread() {
        val st = latestState ?: return
        if (!ready || surfaceW <= 1 || surfaceH <= 1) return

        frameCounter++
        val w = if (viewW > 1) viewW.toFloat() else surfaceW.toFloat()
        val h = if (viewH > 1) viewH.toFloat() else surfaceH.toFloat()

        val shadowChanged = !shadowValid ||
            st.binding != lastBinding ||
            st.paperMaterial != lastPaperMat ||
            st.totalSheets != lastTotalSheets ||
            st.fromClosed != lastFromClosed ||
            st.fromLeftSheets != lastFromLeftSheets ||
            st.fromRightSheets != lastFromRightSheets ||
            st.turning != lastTurning ||
            st.toClosed != lastToClosed ||
            st.toLeftSheets != lastToLeftSheets ||
            st.toRightSheets != lastToRightSheets ||
            st.progress != lastProgress ||
            st.direction != lastDirection ||
            st.grab != lastGrab

        val coverKey = bmpKey(st.coverBitmap)
        val fromLeftKey = bmpKey(st.fromLeft)
        val fromRightKey = bmpKey(st.fromRight)
        val toLeftKey = bmpKey(st.toLeft)
        val toRightKey = bmpKey(st.toRight)

        val meshChanged = !meshValid || shadowChanged || cachedForm == null ||
            st.surface != lastSurface ||
            st.deskColor != lastDeskColor ||
            st.coverMaterial != lastCoverMat ||
            st.coverColor != lastCoverColor ||
            st.paperColor != lastPaperColor ||
            coverKey != lastCoverKey ||
            fromLeftKey != lastFromLeftKey ||
            fromRightKey != lastFromRightKey ||
            toLeftKey != lastToLeftKey ||
            toRightKey != lastToRightKey

        val form = if (meshChanged) {
            val built = PhotoBookEngine.buildMesh(st, mesh)
            cachedForm = built
            lastBinding = st.binding
            lastPaperMat = st.paperMaterial
            lastTotalSheets = st.totalSheets
            lastFromClosed = st.fromClosed
            lastFromLeftSheets = st.fromLeftSheets
            lastFromRightSheets = st.fromRightSheets
            lastTurning = st.turning
            lastToClosed = st.toClosed
            lastToLeftSheets = st.toLeftSheets
            lastToRightSheets = st.toRightSheets
            lastProgress = st.progress
            lastDirection = st.direction
            lastGrab = st.grab
            lastSurface = st.surface
            lastDeskColor = st.deskColor
            lastCoverMat = st.coverMaterial
            lastCoverColor = st.coverColor
            lastPaperColor = st.paperColor
            lastCoverKey = coverKey
            lastFromLeftKey = fromLeftKey
            lastFromRightKey = fromRightKey
            lastToLeftKey = toLeftKey
            lastToRightKey = toRightKey
            built
        } else {
            cachedForm!!
        }
        if (mesh.vertexCount == 0 || mesh.indexCount == 0) return

        // Camera matching PhotoBookStage.camera (reading 0.90 rad <-> overhead 1.54 rad)
        val p = if (st.turning) PhotoBookEngine.unit(st.progress) else 0f
        val isTurning = st.turning && p > 0.0005f && p < 0.9995f
        val effectiveClosed = if (st.turning && p >= 0.9995f) st.toClosed else st.fromClosed
        val rightRect = if (isTurning) {
            BookScene.interpolatedRight(w, h, st.insetTop, st.insetBottom, st.fromClosed, st.toClosed, p, st.single)
        } else {
            BookScene.frame(w, h, st.insetTop, st.insetBottom, effectiveClosed, st.single)
        }
        val motion = p * p * (3f - 2f * p)
        val startH = form.restingFaceHeight(st.fromClosed, st.fromRightSheets)
        val endH = if (st.turning) form.restingFaceHeight(st.toClosed, st.toRightSheets) else startH
        val pageH = startH + (endH - startH) * motion
        val flat = st.flat.coerceIn(0f, 1f)
        val camSurfaceH = form.readingCameraHeight + (pageH - form.readingCameraHeight) * flat

        val cam = PhotoBookEngine.camera(rightRect, w, h, camSurfaceH, flat)
        cam.computeViewProj(w / max(1f, h), camMat, camEye, camView, camProj)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)

        // Upload dynamic mesh into VBO / IBO ONLY when geometry/materials changed (zero upload on camera-only glides)
        if (meshChanged) {
            val vBuf = mesh.vertexBuffer()
            val iBuf = mesh.indexBuffer()
            val vBytes = vBuf.remaining() * 4
            val iBytes = iBuf.remaining() * 4
            if (vBytes > vboCap) {
                vboCap = (vBytes * 5) / 4
                GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vboCap, null, GLES30.GL_DYNAMIC_DRAW)
            } else {
                GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vboCap, null, GLES30.GL_DYNAMIC_DRAW)
            }
            GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, vBytes, vBuf)
            if (iBytes > iboCap) {
                iboCap = (iBytes * 5) / 4
                GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, iboCap, null, GLES30.GL_DYNAMIC_DRAW)
            } else {
                GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, iboCap, null, GLES30.GL_DYNAMIC_DRAW)
            }
            GLES30.glBufferSubData(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0, iBytes, iBuf)
            meshValid = true
        }

        val stride = 12 * 4

        // ---- Pass 1: Shadow Depth Map (skipped completely on camera-only panel open/close & pitch glides) ----
        if (shadowChanged) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
            GLES30.glViewport(0, 0, shadowSize, shadowSize)
            GLES30.glColorMask(false, false, false, false)
            GLES30.glDepthMask(true)
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthFunc(GLES30.GL_LEQUAL)
            GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glPolygonOffset(2.4f, 4.0f)
            GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)

            GLES30.glUseProgram(shadowProg)
            GLES30.glUniformMatrix4fv(shLightLoc, 1, false, PhotoBookEngine.Light.matrix, 0)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 4, GLES30.GL_FLOAT, false, stride, 0)
            for (part in mesh.parts) {
                if (part.castsShadow) {
                    GLES30.glDrawElements(GLES30.GL_TRIANGLES, part.indexCount, GLES30.GL_UNSIGNED_INT, part.indexStart * 4)
                }
            }
            GLES30.glDisableVertexAttribArray(0)
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
            shadowValid = true
        }

        // ---- Pass 2: Main 3D PBR Book Pass ------------------------------------------------------
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, surfaceW, surfaceH)
        GLES30.glColorMask(true, true, true, true)
        val deskArgb = st.deskColor?.argb ?: st.surface.light
        GLES30.glClearColor(
            ((deskArgb ushr 16) and 0xff) / 255f,
            ((deskArgb ushr 8) and 0xff) / 255f,
            (deskArgb and 0xff) / 255f,
            1f,
        )
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        GLES30.glUseProgram(bookProg)
        GLES30.glUniformMatrix4fv(bkCameraLoc, 1, false, camMat, 0)
        GLES30.glUniformMatrix4fv(bkLightLoc, 1, false, PhotoBookEngine.Light.matrix, 0)
        GLES30.glUniform4f(bkEyeLoc, camEye[0], camEye[1], camEye[2], 1f)
        GLES30.glUniform4f(bkSunLoc, PhotoBookEngine.Light.dir[0], PhotoBookEngine.Light.dir[1], PhotoBookEngine.Light.dir[2], 0f)
        // Scale penumbra radius in texels proportionally with shadowSize (14 @ 1536 -> 4 @ 384)
        GLES30.glUniform4f(bkSettingsLoc, 1f / shadowSize, if (softwarePreview) 4.0f else 14.0f, 0f, 0f)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex)
        GLES30.glUniform1i(bkShadowLoc, 1)
        GLES30.glUniform1i(bkArtLoc, 0)

        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(0, 4, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, stride, 16)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, stride, 32)

        for (part in mesh.parts) {
            val texId = resolveTexture(part.artwork)
            val fin = part.finish
            val pr = fin.props
            GLES30.glUniform4f(bkColorLoc, fin.r, fin.g, fin.b, 1f)
            GLES30.glUniform4f(bkParamsLoc, fin.kind.toFloat(), fin.detail, if (texId != 0) 1f else 0f, fin.cutCode)
            GLES30.glUniform4f(bkOpticsLoc, pr.gx, pr.gy, pr.roughness, pr.grazing)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, if (texId != 0) texId else whiteTex)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, part.indexCount, GLES30.GL_UNSIGNED_INT, part.indexStart * 4)
        }

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDisableVertexAttribArray(2)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)

        if(EGL14.eglSwapBuffers(eglDisplay, eglSurface)){
            val now=System.nanoTime()
            if(st.turning){
                if(turnLast>0L)turnIntervals.add((now-turnLast)/1e6)
                turnLast=now
            } else if(turnIntervals.isNotEmpty()) {
                val a=turnIntervals.sorted()
                val p95=a[(a.size*0.95).toInt().coerceAtMost(a.lastIndex)]
                android.util.Log.i("Folio","GLES swap samples=${a.size+1} fps=${1000/a.average()} p95Ms=$p95 worstMs=${a.last()}")
                turnIntervals.clear();turnLast=0
            }
        }
    }

    private fun linkProgram(vs: String, fs: String): Int {
        val v = compileShader(GLES30.GL_VERTEX_SHADER, vs)
        val f = compileShader(GLES30.GL_FRAGMENT_SHADER, fs)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, v); GLES30.glAttachShader(p, f)
        GLES30.glLinkProgram(p)
        val ok = IntArray(1); GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(p)
            GLES30.glDeleteProgram(p)
            error("GL link failed: $log")
        }
        GLES30.glDeleteShader(v); GLES30.glDeleteShader(f)
        return p
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1); GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(s)
            GLES30.glDeleteShader(s)
            error("GL compile failed: $log")
        }
        return s
    }

    companion object {
        internal const val SHADOW_VS = """#version 300 es
layout(location = 0) in vec4 aPos;
uniform mat4 uLight;
void main() {
    gl_Position = uLight * aPos;
}
"""
        internal const val SHADOW_FS = """#version 300 es
precision highp float;
void main() {}
"""

        private const val BOOK_VS = """#version 300 es
layout(location = 0) in vec4 aPos;
layout(location = 1) in vec4 aNorm;
layout(location = 2) in vec4 aCoord;
uniform mat4 uCamera;
uniform mat4 uLight;
out vec3 vWorld;
out vec3 vNorm;
out vec4 vCoord;
out vec3 vLight;
void main() {
    gl_Position = uCamera * aPos;
    vWorld = aPos.xyz;
    vNorm = aNorm.xyz;
    vCoord = aCoord;
    vec4 lp = uLight * aPos;
    vLight = vec3(lp.xy, lp.z * 0.5 + 0.5);
}
"""

        /** Exact GLSL ES 3.00 port of `PhotoBookSimple/Shaders/Book.metal`. */
        internal const val BOOK_FS = """#version 300 es
precision highp float;
precision highp sampler2D;

in vec3 vWorld;
in vec3 vNorm;
in vec4 vCoord;
in vec3 vLight;

uniform vec4 uEye;
uniform vec4 uSun;
uniform vec4 uSettings;
uniform vec4 uMatColor;
uniform vec4 uMatParams;
uniform vec4 uMatOptics;
uniform sampler2D uArt;
uniform sampler2D uShadow;

out vec4 fragColor;

const vec2 DISK[16] = vec2[16](
    vec2(0.0, 0.0), vec2(-0.39, 0.30), vec2(0.24, -0.39), vec2(0.45, 0.20),
    vec2(-0.25, -0.47), vec2(-0.77, -0.12), vec2(0.12, 0.78), vec2(0.66, -0.54),
    vec2(-0.61, 0.66), vec2(-0.18, -0.93), vec2(0.88, 0.47), vec2(0.44, 0.68),
    vec2(-0.99, 0.15), vec2(0.91, -0.10), vec2(-0.42, -0.77), vec2(-0.64, -0.43)
);

float saturate(float x) { return clamp(x, 0.0, 1.0); }

vec3 srgbToLinear(vec3 c) {
    vec3 lo = c / 12.92;
    vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));
    return mix(hi, lo, lessThanEqual(c, vec3(0.04045)));
}

vec3 linearToSrgb(vec3 c) {
    c = clamp(c, 0.0, 1.0);
    vec3 lo = c * 12.92;
    vec3 hi = 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055;
    return mix(hi, lo, lessThanEqual(c, vec3(0.0031308)));
}

vec2 visibility(vec3 n) {
    // Fast world-space AABB reject: 60%+ of outer desk pixels cannot receive any book shadow -> 0 shadow fetches
    if (vWorld.x < -320.0 || vWorld.x > 220.0 || vWorld.z < -170.0 || vWorld.z > 235.0) {
        return vec2(1.0);
    }
    vec2 uv = vLight.xy * 0.5 + 0.5;
    if (uv.x <= 0.01 || uv.y <= 0.01 || uv.x >= 0.99 || uv.y >= 0.99 || vLight.z <= 0.0 || vLight.z >= 1.0) {
        return vec2(1.0);
    }
    float facing = saturate(dot(n, uSun.xyz));
    // Surfaces facing away from or nearly grazing the sun cannot receive valid direct shadow — skip self-shadow acne
    if (facing <= 0.02) {
        return vec2(0.0, 1.0);
    }
    vec2 dx = dFdx(vLight.xy), dy = dFdy(vLight.xy);
    vec2 dz = vec2(dFdx(vLight.z), dFdy(vLight.z));
    float det = dx.x * dy.y - dx.y * dy.x;
    vec2 slope = abs(det) > 1e-8 ? vec2(dy.y * dz.x - dx.y * dz.y, dx.x * dz.y - dy.x * dz.x) / det : vec2(0.0);
    float slopeLimit = mix(0.55, 2.4, uSettings.z);
    slope = clamp(slope, vec2(-slopeLimit), vec2(slopeLimit)) * vec2(1.6, 1.6);
    float texel = uSettings.x;
    float radius = uSettings.y;
    // Generous grazing normal bias prevents thin turning leaves from self-shadowing dark bands near 55°-95°
    float bias = mix(0.0024, 0.00032, smoothstep(0.0, 0.42, facing));
    float receiverBias = texel * (abs(slope.x) + abs(slope.y)) * 0.78 + 0.00012;
    float z = vLight.z - mix(bias, max(bias, receiverBias), uSettings.z);

    // Per-pixel Interleaved Gradient Noise rotation eliminates banding at half the texture fetches
    float ign = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    float ang = ign * 6.2831853;
    float ca = cos(ang), sa = sin(ang);
    mat2 rot = mat2(ca, -sa, sa, ca);

    float d0 = texture(uShadow, uv).r;
    float blocker = 0.0, weight = 0.0;
    for (int i = 0; i < 6; ++i) {
        vec2 off = (rot * DISK[i * 2 + 1]) * texel * (3.0 + 0.65 * radius);
        float d = texture(uShadow, uv + off).r;
        float gap = z + dot(slope, off) - d;
        float w = smoothstep(0.00020, 0.0018, gap);
        blocker += w * max(0.0, gap);
        weight += w;
    }
    // Completely unoccluded open-light early-out skips all 16 PCF fetches on lit pages & lit desk
    if (weight < 0.001 && (z - d0) <= 0.00025) {
        return vec2(1.0);
    }
    float depthGap = blocker / max(0.45, weight);
    float penumbra = 1.4 + radius * smoothstep(0.0, 0.30, depthGap);
    float lit = 0.0;
    for (int i = 0; i < 16; ++i) {
        vec2 off = (rot * DISK[i]) * texel * penumbra;
        float d = texture(uShadow, uv + off).r;
        float refZ = z + dot(slope, off);
        lit += (refZ <= d) ? 1.0 : 0.0;
    }
    lit *= 0.0625;
    // Gate contact shadow by facing & minimum depthGap so a 0.2mm sheet's own front/back faces never crush ambient to black
    float contactGate = smoothstep(0.06, 0.28, facing) * smoothstep(0.0006, 0.0022, depthGap);
    float contact = (1.0 - lit) * contactGate * (1.0 - smoothstep(0.003, 0.027, depthGap));
    float fade = smoothstep(0.01, 0.044, 0.5 - max(abs(uv.x - 0.5), abs(uv.y - 0.5)));
    return vec2(mix(1.0, lit, fade), 1.0 - contact * fade);
}

float hash21(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

float noise2(vec2 p) {
    vec2 i = floor(p), f = fract(p);
    f *= f * (3.0 - 2.0 * f);
    return mix(mix(hash21(i), hash21(i + vec2(1.0, 0.0)), f.x),
               mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), f.x), f.y);
}

struct TextureDetail { float gain, roughness, anisotropy, grazes; vec2 slope; };

float resolved(float sampleSpan) { return 1.0 - smoothstep(0.20, 0.63, sampleSpan); }
float layerBell(float dist, float w) { float t = dist / w; return exp(-(t * t)); }

TextureDetail linen(vec2 p, vec2 footprint, vec4 optics) {
    vec2 spacing = optics.xy;
    vec2 q = p / spacing;
    vec2 coverage = vec2(resolved(footprint.x / spacing.x), resolved(footprint.y / spacing.y));
    vec2 warpJitter = vec2(noise2(p * vec2(4.6, 0.31)), noise2(p * vec2(0.38, 4.9))) - 0.5;
    vec2 pitch = q + warpJitter * 0.31;
    vec2 crossYarn = fract(pitch) - 0.5;
    vec2 identity = floor(pitch);
    vec2 width = vec2(0.288, 0.31) + 0.085 * (vec2(noise2(p * vec2(3.0, 0.70)), noise2(p * vec2(0.66, 3.7))) - 0.5);
    vec2 cyw = crossYarn / width;
    vec2 yarn = exp(-(cyw * cyw));
    float crossing = cos((pitch.x - 0.5) * 3.14159265) * cos((pitch.y - 0.5) * 3.14159265);
    float above = 0.5 + 0.5 * crossing;
    vec2 top = vec2(mix(0.31, 0.98, above), mix(0.98, 0.31, above));
    vec2 dye = vec2(hash21(vec2(identity.x, 11.0)), hash21(vec2(29.0, identity.y))) - 0.5;
    vec2 yarnSignal = (yarn - 0.47) * top * coverage;
    float lengthVar = (noise2(p * vec2(0.16, 0.22)) - 0.5) * 0.086;
    float fuzz = (noise2(p * vec2(18.0, 22.0)) - 0.5) * 0.15 * resolved(max(footprint.x, footprint.y) * 22.0);
    float lint = smoothstep(0.73, 0.95, noise2(p * vec2(10.0, 1.7))) * resolved(footprint.x * 10.0);
    vec2 ridgeSlope = -2.0 * crossYarn * yarn / (width * width) * top * coverage;
    TextureDetail m;
    m.gain = 1.0 + dot(yarnSignal, 0.53 + dye * 0.17) + lengthVar + fuzz + lint * 0.032;
    m.roughness = clamp(optics.z - dot(yarnSignal, vec2(0.17)) + fuzz * 0.45, 0.48, 0.83);
    m.anisotropy = 0.72;
    m.grazes = optics.w;
    m.slope = ridgeSlope * 0.24;
    return m;
}

vec3 grainGrad(vec2 p) {
    vec2 i = floor(p), f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f), du = 6.0 * f * (1.0 - f);
    float a = hash21(i), b = hash21(i + vec2(1.0, 0.0)), c = hash21(i + vec2(0.0, 1.0)), d = hash21(i + vec2(1.0, 1.0));
    return vec3(mix(mix(a, b, u.x), mix(c, d, u.x), u.y),
                du.x * mix(b - a, d - c, u.y), du.y * mix(c - a, d - b, u.x));
}

TextureDetail paperSurface(int kind, vec2 p, vec2 footprint, vec4 optics) {
    vec2 q = p / optics.xy;
    float scale = max(footprint.x / optics.x, footprint.y / optics.y);
    float visible = resolved(scale);
    vec3 speck = grainGrad(q);
    TextureDetail m;
    m.gain = 1.0; m.roughness = optics.z; m.anisotropy = 0.0; m.grazes = optics.w; m.slope = vec2(0.0);
    if (kind == 3) {
        vec3 fibers = grainGrad(vec2(q.x + 0.35 * q.y, q.y * 0.83));
        vec3 trans = grainGrad(vec2(p.y * 6.7 - p.x * 1.15, p.x * 2.8));
        float showLong = resolved(max(footprint.x / optics.x, footprint.y * 2.3));
        float showCross = resolved(max(footprint.y * 6.7, footprint.x * 2.8));
        float pulp = smoothstep(0.48, 0.91, fibers.x) - 0.32;
        m.gain += pulp * 0.17 * showLong + (trans.x - 0.5) * 0.10 * showCross;
        m.slope = fibers.yz * showLong * vec2(0.37, 0.18) + trans.zy * showCross * 0.15;
        m.roughness += (fibers.x - 0.5) * showLong * 0.12;
        m.anisotropy = 0.10;
    } else if (kind == 4) {
        vec3 pebbles = grainGrad(p * vec2(5.0, 5.8));
        float pv = resolved(max(footprint.x, footprint.y) * 5.8);
        m.gain += (pebbles.x - 0.5) * 0.031 * pv + (speck.x - 0.5) * 0.028 * visible;
        m.slope = pebbles.yz * 0.085 * pv + speck.yz * 0.043 * visible;
        m.roughness += (pebbles.x - 0.5) * pv * 0.12;
    } else if (kind == 5) {
        vec3 tooth = grainGrad(p * 4.6);
        float tv = resolved(max(footprint.x, footprint.y) * 4.6);
        m.gain += (tooth.x - 0.5) * 0.081 * tv + (speck.x - 0.5) * 0.10 * visible;
        m.slope = tooth.yz * 0.15 * tv + speck.yz * 0.16 * visible;
        m.roughness += (speck.x - 0.5) * visible * 0.10;
    } else {
        vec3 pressed = grainGrad(p * vec2(2.4, 4.1));
        float coarse = resolved(max(footprint.x, footprint.y) * 4.1);
        float pit = smoothstep(0.53, 0.92, speck.x);
        m.gain += (pressed.x - 0.5) * coarse * 0.126 - (pit - 0.24) * visible * 0.18;
        m.slope = speck.yz * visible * 0.23 + pressed.yz * coarse * 0.12;
        m.roughness += (pit - 0.25) * visible * 0.14;
    }
    return m;
}

vec3 cutTint(vec2 p, vec2 footprint, float caliper, int stock) {
    if (caliper <= 0.0) return vec3(1.0);
    float seen = resolved(footprint.y / caliper);
    float z = fract(p.y / caliper + 0.0002);
    float fibers = noise2(p * vec2(7.5, 17.0));
    float gv = resolved(max(footprint.x * 7.5, footprint.y * 17.0));
    float edge = abs(z - 0.5) * 2.0;
    if (stock == 2) {
        float coat = smoothstep(0.48, 0.80, edge) * seen;
        float seam = (layerBell(z - 0.12, 0.036) + layerBell(z - 0.88, 0.036)) * seen;
        vec3 core = vec3(0.84, 0.807, 0.745) + (fibers - 0.5) * 0.12 * gv;
        return mix(mix(vec3(0.93), core, seen), vec3(1.05, 1.045, 1.02), coat) - seam * 0.115;
    }
    float parting = smoothstep(0.72, 1.0, edge) * seen;
    if (stock == 1) return vec3(1.02, 1.03, 1.045) - parting * 0.16 + (fibers - 0.5) * 0.032 * gv;
    return vec3(1.0, 0.984, 0.947) - parting * 0.11 + (fibers - 0.5) * 0.10 * gv;
}

float sheenLobe(vec3 h, vec3 n, vec3 t, vec3 b, TextureDetail m) {
    float axis = max(0.06, m.roughness * m.roughness);
    float ax = axis * (1.0 - 0.53 * m.anisotropy);
    float ay = axis * (1.0 + 0.70 * m.anisotropy);
    vec3 local = vec3(dot(t, h) / ax, dot(b, h) / ay, max(0.0, dot(n, h)));
    float d = max(0.04, dot(local, local));
    return 1.0 / (d * d * max(0.08, ax * ay * 3.14159265));
}

void main() {
    int kind = int(uMatParams.x + 0.5);
    vec2 p = vCoord.xy;
    // Fast desk path: skips tangent-frame derivatives, view-vector & specular math on 65% of screen pixels
    if (kind == 0) {
        vec2 shadow = visibility(vec3(0.0, 1.0, 0.0));
        float broad = exp(-dot(vWorld.xz / 385.0, vWorld.xz / 385.0));
        vec3 base = uMatColor.xyz * (0.70 + 0.32 * broad + (noise2(p * 0.077) - 0.5) * 0.018);
        float rake = uSettings.z;
        float ambient = 0.67 * (1.0 - rake * 0.08);
        float direct = (0.07 + mix(0.35, 0.64, rake) * saturate(uSun.y)) * shadow.x;
        float exposure = ambient * mix(0.58, 1.0, shadow.y) + direct;
        fragColor = vec4(linearToSrgb(base * exposure), 1.0);
        return;
    }

    vec3 n = normalize(vNorm);
    vec2 dx = dFdx(p), dy = dFdy(p);
    vec2 footprint = abs(dx) + abs(dy);
    vec3 wx = dFdx(vWorld), wy = dFdy(vWorld);
    float det = dx.x * dy.y - dx.y * dy.x;
    vec3 rawT = abs(det) > 1e-9 ? (wx * dy.y - wy * dx.y) / det : vec3(1.0, 0.0, 0.0);
    vec3 rawB = abs(det) > 1e-9 ? (wy * dx.x - wx * dy.x) / det : vec3(0.0, 0.0, 1.0);
    rawT -= n * dot(n, rawT);
    vec3 tangentFallback = cross(abs(n.y) > 0.95 ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 1.0, 0.0), n);
    vec3 t = normalize(dot(rawT, rawT) > 1e-10 ? rawT : tangentFallback);
    vec3 b = cross(n, t);
    b *= dot(b, rawB) < 0.0 ? -1.0 : 1.0;

    TextureDetail m;
    m.gain = 1.0; m.roughness = uMatOptics.z; m.anisotropy = 0.0; m.grazes = uMatOptics.w; m.slope = vec2(0.0);
    if (kind == 1) m = linen(p, footprint, uMatOptics);
    else if (kind >= 2 && kind <= 5) m = paperSurface(kind, p, footprint, uMatOptics);

    vec3 v = normalize(uEye.xyz - vWorld);
    vec3 l = uSun.xyz;
    vec3 h = normalize(v + l);
    vec2 shadow = visibility(n);
    vec3 base = uMatColor.xyz * m.gain;
    float ink = 0.0;
    if (uMatParams.z > 0.5) {
        vec4 texel = texture(uArt, vCoord.zw);
        vec3 imgLin = srgbToLinear(texel.rgb);
        ink = texel.a;
        float carrier = (kind == 1 || kind == 2) ? 0.39 : (kind == 4 ? 0.015 : 0.095);
        base = mix(base, imgLin * (1.0 + (m.gain - 1.0) * carrier), ink);
    }
    if (kind == 6) base *= cutTint(p, footprint, uMatParams.y, int(uMatParams.w + 0.5));

    float textureRelief = 1.0 - ink * (kind == 4 ? 0.91 : (kind >= 3 ? 0.80 : 0.38));
    vec3 ns = normalize(n - (t * m.slope.x + b * m.slope.y) * textureRelief);
    float facing = saturate(dot(ns, l));
    float ambient = 0.48 + 0.19 * saturate(0.52 + n.y * 0.48);
    float spineDistance = length(vec2(vWorld.x, max(0.0, vWorld.y - 3.5)));
    float edgeOcclusion = 1.0 - 0.27 * exp(-spineDistance / 6.5) - 0.09 * exp(-spineDistance / 30.0);
    float rake = uSettings.z;
    ambient *= 1.0 - rake * 0.16;
    float direct = (0.07 + mix(0.35, 0.64, rake) * facing) * shadow.x;
    float exposure = (ambient * mix(0.62, 1.0, shadow.y) + direct) * edgeOcclusion;
    float side = 1.0 - saturate(abs(n.y));
    exposure *= 1.0 - (kind == 6 ? 0.24 : 0.14) * side;
    if (kind == 6) exposure *= 1.0 - 0.20 * exp(-max(0.0, p.y) / 0.9) * side;
    exposure = mix(exposure, mix(0.91, 1.0, min(1.0, exposure)), ink * shadow.x * 0.64);

    float glancing = pow(1.0 - saturate(dot(v, ns)), 3.3);
    float spec = sheenLobe(h, ns, t, b, m) * (0.15 + glancing * 0.85) * max(0.08, facing);
    spec = spec / (1.0 + 0.9 * spec);
    float warpGrazing = (kind == 1) ? pow(saturate(1.0 - abs(dot(h, t))), 6.0) * glancing * 0.21 : 0.0;
    float reflectance = (spec + warpGrazing) * m.grazes * shadow.x;
    float colorProtection = (kind == 4) ? 0.58 : 0.26;
    reflectance *= 1.0 - ink * colorProtection;
    fragColor = vec4(linearToSrgb(base * exposure + reflectance), 1.0);
}
"""
    }
}
