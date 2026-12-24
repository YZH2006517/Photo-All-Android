package studio.photoall.folio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.opengl.GLUtils
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A book's portrait for the shelf: the bound volume itself, standing, turned a little so its spine
 * shows, lit in a studio and drawn once (off screen, on the caller's worker thread) at twice the
 * size it is shown at, then kept as a picture with a clear ground.
 *
 * The case is one sheet of board and cloth swept round the book, as a binder makes it: front board,
 * French groove, rounded spine, groove, back board, its edges turned in. The page block stands
 * inside it, short of the boards, with a head band at the spine; the title is stamped on the spine.
 */
object BookPortrait {
    /** Raise when the model or its light changes: the pictures kept are drawn again. */
    private const val VERSION = 4

    private val memCache = object : android.util.LruCache<String, Bitmap>(36 * 1024 * 1024) {
        override fun sizeOf(k: String, b: Bitmap) = b.allocationByteCount
    }

    private fun cacheKey(book: PhotoBook, width: Int, centered: Boolean): String =
        "$VERSION|$width|$centered|${book.pages.size}|${book.binding}|${book.coverMaterial}|${book.material}|${book.editionID}|${Json.head(book)}"

    private fun file(context: Context, book: PhotoBook, width: Int, centered: Boolean): File {
        val key = cacheKey(book, width, centered)
        val hash = java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).take(10).joinToString("") { "%02x".format(it) }
        return File(File(context.cacheDir, "book_portraits").apply { mkdirs() }, "${book.id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }}_$hash.webp")
    }

    /** Instant in-memory lookup (UI thread safe). */
    fun cachedInMemory(book: PhotoBook, width: Int, centered: Boolean = false): Bitmap? =
        memCache.get(cacheKey(book, width, centered))?.takeIf { !it.isRecycled }

    /** The portrait kept in memory or on disk for [book] as it is now, or null. */
    fun kept(context: Context, book: PhotoBook, width: Int, centered: Boolean = false): Bitmap? {
        val k = cacheKey(book, width, centered)
        memCache.get(k)?.takeIf { !it.isRecycled }?.let { return it }
        return file(context, book, width, centered).takeIf { it.exists() }
            ?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
            ?.also { memCache.put(k, it) }
    }

    /** Persistent GLES3 offscreen session for fast sequential batch rendering on a single worker thread. */
    class Session : AutoCloseable {
        private var studio: Studio? = null

        fun getOrRender(context: Context, book: PhotoBook, store: BookStore, width: Int, centered: Boolean = false): Bitmap {
            kept(context, book, width, centered)?.let { return it }
            val s = studio ?: Studio().also { studio = it }
            val h = (width / BookArt.RATIO).toInt().coerceAtLeast(1)
            val out = s.shoot(book, store, width, h, centered)
            val k = cacheKey(book, width, centered)
            memCache.put(k, out)
            val f = file(context, book, width, centered)
            runCatching {
                f.parentFile?.listFiles { x -> x.name.startsWith(f.name.substringBeforeLast('_') + "_") }?.forEach { it.delete() }
                f.outputStream().use { @Suppress("DEPRECATION") out.compress(Bitmap.CompressFormat.WEBP, 96, it) }
            }
            return out
        }

        override fun close() {
            runCatching { studio?.close() }
            studio = null
        }
    }

    /** Draws [book]'s portrait, [width] wide in the covers' proportion, and keeps it. Throws when the GPU cannot. */
    fun draw(context: Context, book: PhotoBook, store: BookStore, width: Int, centered: Boolean = false): Bitmap {
        return Session().use { it.getOrRender(context, book, store, width, centered) }
    }

    // ---- the model ------------------------------------------------------------------------------

    private const val W = PhotoBookEngine.PAGE_WIDTH_MM
    private const val L = PhotoBookEngine.HALF_HEIGHT_MM
    private const val KIND_BAND = 11
    private const val KIND_STEEL = 12

    /** The measures of one bound book, in millimetres: x from the spine to the fore edge, y up, z to the reader. */
    private class Shape(book: PhotoBook) {
        val booklet = book.binding == BookBinding.BOOKLET
        val form = PhotoBookEngine.BookForm(book.binding, book.material, max(1, (book.pages.size + 1) / 2))
        /** The page block. A thin book is given a little body: at the shelf's size a true one is a card. */
        val block = if (booklet) max(3f, form.blockThickness) else max(14f, form.blockThickness)
        val board = if (booklet) 0.6f else form.board
        val over = form.overhang
        val mid = block / 2 + 0.15f + board / 2
        val boardW = W + over
        val half = L + over
        val corner = if (booklet) 2f else 3.2f
        val groove = if (booklet) 0f else 1.5f
        val bulge = if (booklet) mid else min(5.5f, mid * 0.6f)

        // the spine's curve, by length along it
        private val at = FloatArray(97)
        val arc: Float
        init {
            var px = 0f; var pz = mid
            for (i in 1..96) {
                val a = PI.toFloat() * i / 96
                val x = -bulge * sin(a); val z = mid * cos(a)
                at[i] = at[i - 1] + hypot(x - px, z - pz)
                px = x; pz = z
            }
            arc = at[96]
        }
        /** The case's far end along its length: s runs over the front board (0..boardW), back round the spine, then over the back board. */
        val sEnd get() = -arc - boardW

        /** How far the cloth is pressed into the groove at [x] from the spine. */
        fun dip(x: Float): Float { val t = (x - 6.6f) / 2.5f; return groove * exp(-t * t) }
        private fun slope(x: Float): Float { val t = (x - 6.6f) / 2.5f; return groove * exp(-t * t) * -2f * t / 2.5f }

        /** The case's middle at [s]: x, z, its outward normal (nx, nz) and the way of growing s (tx, tz). */
        fun case(s: Float, o: FloatArray) {
            if (s >= 0f) {
                val d = slope(s); val l = sqrt(1 + d * d)
                o[0] = s; o[1] = mid - dip(s); o[2] = d / l; o[3] = 1f / l
            } else if (s <= -arc) {
                val x = -arc - s; val d = slope(x); val l = sqrt(1 + d * d)
                o[0] = x; o[1] = -mid + dip(x); o[2] = d / l; o[3] = -1f / l
            } else {
                var i = 1; while (i < 96 && at[i] < -s) i++
                val k = ((-s - at[i - 1]) / max(1e-5f, at[i] - at[i - 1])).coerceIn(0f, 1f)
                val a = PI.toFloat() * (i - 1 + k) / 96
                o[0] = -bulge * sin(a); o[1] = mid * cos(a)
                val nx = -sin(a) / bulge; val nz = cos(a) / mid; val l = hypot(nx, nz)
                o[2] = nx / l; o[3] = nz / l
            }
            o[4] = o[3]; o[5] = -o[2]
        }
        fun inner(z: Float): Float { val t = (z / (block / 2)).coerceIn(-1f, 1f); return -max(0.2f, bulge - board / 2 - 0.5f) * sqrt(1 - t * t) }
        fun fore(z: Float): Float { val t = z / (block / 2); return W - (if (booklet) -0.4f else 1.8f) * (1 - t * t) }
    }

    private fun steps(a: Float, b: Float, vararg dense: Triple<Float, Float, Float>, step: Float): FloatArray {
        val all = sortedSetOf(a, b)
        fun fill(lo: Float, hi: Float, by: Float) { val n = max(1, kotlin.math.ceil((hi - lo) / by).toInt()); for (i in 0..n) all += lo + (hi - lo) * i / n }
        fill(a, b, step)
        for ((lo, hi, by) in dense) if (min(hi, b) > max(lo, a)) fill(max(lo, a), min(hi, b), by)
        val out = ArrayList<Float>()
        for (v in all) if (v in a..b && (out.isEmpty() || v - out.last() > 0.02f || v == b)) out += v
        return out.toFloatArray()
    }

    private fun build(s: Shape, book: PhotoBook, wrap: Bitmap, mesh: PhotoBookEngine.MeshBuilder) {
        mesh.reset()
        val c = PhotoBookEngine.argbToLinear(book.coverPaper)
        val cloth = PhotoBookEngine.Finish(if (book.coverMaterial == CoverMaterial.CLOTH) PhotoBookEngine.KIND_LINEN else PhotoBookEngine.KIND_BOARD, c[0], c[1], c[2])
        val page = PhotoBookEngine.argbToLinear(book.paperColor?.argb ?: book.style.paper)
        val edge = PhotoBookEngine.Finish(PhotoBookEngine.KIND_EDGE, page[0] * 0.95f, page[1] * 0.94f, page[2] * 0.91f, s.form.caliper, book.material)
        val o = FloatArray(6)
        val r = s.corner; val t = s.board / 2
        fun vertex(si: Float, yi: Float, ds: Float, dy: Float, e: Float, lift: Float, up: Float) {
            val ss = si + ds * e; val y = yi + dy * e
            s.case(ss, o)
            val side = sqrt(max(0f, 1 - up * up))
            mesh.emitVertex(o[0] + o[2] * lift, y, o[1] + o[3] * lift,
                o[2] * up + o[4] * ds * side, dy * side, o[3] * up + o[5] * ds * side,
                ss, y, (ss + s.arc) / (s.arc + s.boardW), (s.half - y) / (2 * s.half))
        }
        val ss = steps(s.sEnd + r, s.boardW - r, Triple(-s.arc, 0f, s.arc / 48), Triple(0f, 15f, 0.5f), Triple(-s.arc - 15f, -s.arc, 0.5f), step = 12f)
        val ys = steps(-s.half + r, s.half - r, step = 12f)
        // outside and inside of the case
        for (face in floatArrayOf(1f, -1f)) mesh.surface(ss.size - 1, ys.size - 1, cloth, wrap) { i, j -> vertex(ss[i], ys[j], 0f, 0f, 0f, t * face, face) }
        // its edges, all the way round: flat up to the edge, then rolled over it
        val loop = ArrayList<FloatArray>()
        fun turn(x: Float, y: Float, from: Float) { for (k in 0..8) { val a = from + PI.toFloat() / 2 * k / 8; loop += floatArrayOf(x, y, cos(a), sin(a)) } }
        val x0 = ss.first(); val x1 = ss.last(); val y0 = ys.first(); val y1 = ys.last(); val q = PI.toFloat() / 2
        turn(x1, y0, -q); for (y in ys) loop += floatArrayOf(x1, y, 1f, 0f)
        turn(x1, y1, 0f); for (x in ss.reversed()) loop += floatArrayOf(x, y1, 0f, 1f)
        turn(x0, y1, q); for (y in ys.reversed()) loop += floatArrayOf(x0, y, -1f, 0f)
        turn(x0, y0, 2 * q); for (x in ss) loop += floatArrayOf(x, y0, 0f, -1f)
        loop += loop.first()
        val round = 12
        mesh.surface(loop.size - 1, round + 2, cloth, wrap) { i, j ->
            val p = loop[i]
            when (j) {
                0 -> vertex(p[0], p[1], p[2], p[3], 0f, t, 1f)
                round + 2 -> vertex(p[0], p[1], p[2], p[3], 0f, -t, -1f)
                else -> { val a = q - PI.toFloat() * (j - 1) / round; vertex(p[0], p[1], p[2], p[3], r - t + t * cos(a), t * sin(a), sin(a)) }
            }
        }
        // the page block: head and tail, then the fore edge, a little hollow
        val hb = s.block / 2
        for (end in floatArrayOf(1f, -1f)) mesh.surface(60, 24, edge) { i, j ->
            val zt = -1f + 2f * j / 24; val u = i / 60f
            val a = s.inner(zt * hb); val b = s.fore(zt * hb)
            val x = a + (b - a) * u * u * (2f - u) // closer together towards the spine
            mesh.emitVertex(x, L * end, zt * (hb - s.dip(x)), 0f, end, 0f, x, (zt + 1) * hb, zt, 0f)
        }
        mesh.surface(2, 24, edge) { i, j ->
            val z = hb * (-1f + 2f * j / 24); val d = (if (s.booklet) -0.8f else 3.6f) * z / (hb * hb); val l = sqrt(1 + d * d)
            mesh.emitVertex(s.fore(z), L * (i - 1), z, 1 / l, 0f, -d / l, L * (i - 1), z + hb, z / hb, 0f)
        }
        if (!s.booklet) {
            // head bands: silk over a cord, at the block's two ends by the spine
            val band = PhotoBookEngine.Finish(KIND_BAND, c[0], c[1], c[2])
            for (end in floatArrayOf(1f, -1f)) mesh.surface(40, 10, band) { i, j ->
                val z = hb * 0.96f * (-1f + 2f * i / 40); val a = PI.toFloat() * j / 10
                mesh.emitVertex(s.inner(z) + 1.0f - 1.0f * cos(a), end * (L + 1.15f * sin(a)), z, -cos(a), end * sin(a), 0f, z, a, 0f, 0f)
            }
        } else {
            val steel = PhotoBookEngine.Finish(KIND_STEEL, 0.62f, 0.62f, 0.64f)
            for (y in floatArrayOf(L * 0.45f, -L * 0.45f)) mesh.surface(12, 8, steel) { i, j ->
                val k = -1f + 2f * i / 12; val a = PI.toFloat() * j / 8
                val x = -s.bulge - t - 0.35f * sin(a) * sqrt(max(0f, 1 - abs(k * k * k * k * k)))
                mesh.emitVertex(x, y + 6.5f * k, 0.38f * cos(a), -sin(a), 0f, cos(a), y, k, 0f, 0f)
            }
        }
        val ground = PhotoBookEngine.Finish(PhotoBookEngine.KIND_DESK, 0f, 0f, 0f)
        mesh.surface(1, 1, ground, castsShadow = false) { i, j -> mesh.emitVertex(W / 2 + (i * 2 - 1) * 500f, -s.half, (j * 2 - 1) * 500f, 0f, 1f, 0f, 0f, 0f, 0f, 0f) }
    }

    /** The case's printing from the spine's back to the fore edge: the cover where it lies on the board, the title down the spine. */
    private fun wrap(s: Shape, book: PhotoBook, store: BookStore): Bitmap {
        val mm = 1400f / s.boardW
        val spine = s.arc * mm
        val out = Bitmap.createBitmap((spine + 1400).toInt(), (2 * s.half * mm).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(book.coverPaper or (0xff shl 24))
        val art = BookArt(book) { id, e -> store.image(id, e) }.render(0, 1400)
        c.drawBitmap(art, null, android.graphics.RectF(spine, 0f, out.width.toFloat(), out.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        art.recycle()
        if (s.arc < 14f) return out // a booklet has no spine to print on
        val title = book.displayTitle
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = book.coverInk; typeface = Typeface.create(Typeface.SERIF, 600, false); textAlign = Paint.Align.CENTER
            textSize = min(9f, s.arc * 0.36f) * mm
        }
        val room = out.height * 0.66f; val top = out.height * 0.09f; val cx = spine * 0.60f // a little to the reader's side: the spine is seen from the front
        val stacked = title.any { Character.isIdeographic(it.code) || it in '぀'..'ヿ' || it in '가'..'힣' }
        if (stacked) {
            val signs = title.codePoints().toArray().map { String(Character.toChars(it)) }.filter { it.isNotBlank() }
            val step = min(p.textSize * 1.16f, room / signs.size)
            p.textSize = min(p.textSize, step)
            var y = top - p.ascent() * 0.9f
            for (g in signs) { c.drawText(g, cx, y, p); y += step }
        } else {
            p.textAlign = Paint.Align.LEFT; p.letterSpacing = 0.04f
            val wide = p.measureText(title); if (wide > room) p.textSize *= room / wide
            c.save(); c.translate(cx, top); c.rotate(90f); c.drawText(title, 0f, -(p.ascent() + p.descent()) / 2, p); c.restore()
        }
        // a short rule near the foot
        val ry = out.height * 0.9f
        c.drawRect(cx - p.textSize * 0.5f, ry, cx + p.textSize * 0.5f, ry + 0.5f * mm, p)
        return out
    }

    // ---- the studio -----------------------------------------------------------------------------

    private class Studio : AutoCloseable {
        private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private var context = EGL14.EGL_NO_CONTEXT
        private var surface = EGL14.EGL_NO_SURFACE
        private var shadowProg = 0
        private var bookProg = 0
        private var shadowTex = 0
        private var shadowFbo = 0
        private var maxRbSize = 4096
        private var maxSamples = 4
        private val shadowSize = 2048

        init {
            val v = IntArray(2)
            check(EGL14.eglInitialize(display, v, 0, v, 1)) { "eglInitialize" }
            val configs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE), 0, configs, 0, 1, n, 0)
            check(n[0] > 0) { "no ES3 config" }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE), 0)
            if (context == EGL14.EGL_NO_CONTEXT || !EGL14.eglMakeCurrent(display, surface, surface, context)) { close(); error("no GL context") }

            val limit = IntArray(2)
            GLES30.glGetIntegerv(GLES30.GL_MAX_RENDERBUFFER_SIZE, limit, 0)
            GLES30.glGetIntegerv(GLES30.GL_MAX_SAMPLES, limit, 1)
            maxRbSize = limit[0].coerceAtLeast(1024)
            maxSamples = limit[1].coerceAtLeast(1)

            shadowProg = program(BookCurlGlView.SHADOW_VS, BookCurlGlView.SHADOW_FS)
            bookProg = program(VS, BookCurlGlView.BOOK_FS.substringBefore("void main() {") + LIGHTING)

            shadowTex = one { GLES30.glGenTextures(1, it, 0) }
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24, shadowSize, shadowSize, 0, GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null)
            for (f in intArrayOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, f, GLES30.GL_NEAREST)
            for (f in intArrayOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, f, GLES30.GL_CLAMP_TO_EDGE)
            shadowFbo = one { GLES30.glGenFramebuffers(1, it, 0) }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_TEXTURE_2D, shadowTex, 0)
            GLES30.glDrawBuffers(1, intArrayOf(GLES30.GL_NONE), 0); GLES30.glReadBuffer(GLES30.GL_NONE)
            check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "shadow buffer" }
        }

        override fun close() {
            if (context != EGL14.EGL_NO_CONTEXT && surface != EGL14.EGL_NO_SURFACE) {
                if (EGL14.eglMakeCurrent(display, surface, surface, context)) {
                    if (shadowFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(shadowFbo), 0)
                    if (shadowTex != 0) GLES30.glDeleteTextures(1, intArrayOf(shadowTex), 0)
                    if (shadowProg != 0) GLES30.glDeleteProgram(shadowProg)
                    if (bookProg != 0) GLES30.glDeleteProgram(bookProg)
                }
            }
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }

        private fun program(vs: String, fs: String): Int {
            val p = GLES30.glCreateProgram(); val ok = IntArray(1)
            val shaders = ArrayList<Int>(2)
            for ((kind, src) in listOf(GLES30.GL_VERTEX_SHADER to vs, GLES30.GL_FRAGMENT_SHADER to fs)) {
                val s = GLES30.glCreateShader(kind)
                GLES30.glShaderSource(s, src); GLES30.glCompileShader(s)
                GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
                check(ok[0] != 0) { "shader: " + GLES30.glGetShaderInfoLog(s) }
                GLES30.glAttachShader(p, s); shaders += s
            }
            GLES30.glLinkProgram(p); GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "link: " + GLES30.glGetProgramInfoLog(p) }
            for (s in shaders) GLES30.glDeleteShader(s)
            return p
        }
        private fun one(make: (IntArray) -> Unit) = IntArray(1).also(make)[0]

        fun shoot(book: PhotoBook, store: BookStore, w: Int, h: Int, centered: Boolean): Bitmap {
            val s = Shape(book)
            val wrap = wrap(s, book, store)
            val mesh = PhotoBookEngine.MeshBuilder()
            build(s, book, wrap, mesh)
            val verts = mesh.vertexBuffer(); val idx = mesh.indexBuffer()

            val scale = min(2f, min(maxRbSize, 4096) / h.toFloat())
            val rw = (w * scale).toInt().coerceAtLeast(1)
            val rh = (h * scale).toInt().coerceAtLeast(1)

            // Studio camera: dramatic three-quarter standing hardcover angle
            val view = FloatArray(16); val proj = FloatArray(16); val cam = FloatArray(16)
            val yaw = Math.toRadians(if (centered) 26.5 else 24.5).toFloat()
            val pitch = Math.toRadians(if (centered) 15.5 else 17.0).toFloat()
            val far = 2300f
            val tx = W * 0.48f
            val eye = floatArrayOf(tx - far * sin(yaw) * cos(pitch), far * sin(pitch), far * cos(yaw) * cos(pitch))
            PhotoBookEngine.lookAtColumnMajor(eye[0], eye[1], eye[2], tx, 0f, 0f, view)
            proj[0] = 1f; proj[5] = 1f; proj[10] = -(4000f + 1000f) / 3000f; proj[11] = -1f; proj[14] = -2f * 4000f * 1000f / 3000f
            PhotoBookEngine.mul4x4(proj, view, cam)
            var x0 = 9f; var x1 = -9f; var y0 = 9f; var y1 = -9f
            for (i in 0 until mesh.vertexCount - 4) {
                val x = verts.get(i * 12); val y = verts.get(i * 12 + 1); val z = verts.get(i * 12 + 2)
                val cw = cam[3] * x + cam[7] * y + cam[11] * z + cam[15]
                val px = (cam[0] * x + cam[4] * y + cam[8] * z + cam[12]) / cw
                val py = (cam[1] * x + cam[5] * y + cam[9] * z + cam[13]) / cw
                x0 = min(x0, px); x1 = max(x1, px); y0 = min(y0, py); y1 = max(y1, py)
            }
            val fillW = if (centered) 0.86f else 0.90f
            val fillH = if (centered) 0.90f else 0.92f
            val k = min(fillW * w / (x1 - x0), fillH * h / (y1 - y0))
            val sx = 2 * k / w; val sy = -2 * k / h
            val ox = if (centered) -(x0 + x1) * 0.5f * sx else (-1f + 2f * 0.03f - x0 * sx)
            val oy = if (centered) (-1f + 2f * 0.025f - y1 * sy) else (-1f + 2f * 0.015f - y1 * sy)
            for (i in 0 until 4) {
                cam[i * 4] = cam[i * 4] * sx + cam[i * 4 + 3] * ox
                cam[i * 4 + 1] = cam[i * 4 + 1] * sy + cam[i * 4 + 3] * oy
            }
            val sun = floatArrayOf(-0.14f, 0.64f, 0.76f).also { v -> val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); for (i in 0..2) v[i] /= l }
            val light = FloatArray(16)
            PhotoBookEngine.lookAtColumnMajor(W / 2 + sun[0] * 500, sun[1] * 500, sun[2] * 500, W / 2, 0f, 0f, view)
            proj.fill(0f); proj[0] = 1f / 190f; proj[5] = 1f / 190f; proj[10] = -2f / 1000f; proj[14] = -1f; proj[15] = 1f
            PhotoBookEngine.mul4x4(proj, view, light)

            val bufs = IntArray(2); GLES30.glGenBuffers(2, bufs, 0)
            val art = one { GLES30.glGenTextures(1, it, 0) }
            val rb = IntArray(3); GLES30.glGenRenderbuffers(3, rb, 0)
            val fb = IntArray(2); GLES30.glGenFramebuffers(2, fb, 0)
            try {
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, bufs[0]); GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.remaining() * 4, verts, GLES30.GL_STATIC_DRAW)
                GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, bufs[1]); GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, idx.remaining() * 4, idx, GLES30.GL_STATIC_DRAW)
                for (i in 0..2) { GLES30.glEnableVertexAttribArray(i); GLES30.glVertexAttribPointer(i, 4, GLES30.GL_FLOAT, false, 48, i * 16) }
                GLES30.glEnable(GLES30.GL_DEPTH_TEST); GLES30.glDepthFunc(GLES30.GL_LEQUAL)

                // Shadow pass
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
                GLES30.glViewport(0, 0, shadowSize, shadowSize); GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
                GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL); GLES30.glPolygonOffset(1.2f, 2f)
                GLES30.glUseProgram(shadowProg)
                GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(shadowProg, "uLight"), 1, false, light, 0)
                for (part in mesh.parts) if (part.castsShadow) GLES30.glDrawElements(GLES30.GL_TRIANGLES, part.indexCount, GLES30.GL_UNSIGNED_INT, part.indexStart * 4)
                GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)

                // Cover texture
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, art); GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, wrap, 0); GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
                for (f in intArrayOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, f, GLES30.GL_CLAMP_TO_EDGE)

                // MSAA color pass
                val samples = min(4, maxSamples)
                GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rb[0]); GLES30.glRenderbufferStorageMultisample(GLES30.GL_RENDERBUFFER, samples, GLES30.GL_RGBA8, rw, rh)
                GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rb[1]); GLES30.glRenderbufferStorageMultisample(GLES30.GL_RENDERBUFFER, samples, GLES30.GL_DEPTH_COMPONENT24, rw, rh)
                GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rb[2]); GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_RGBA8, rw, rh)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb[1]); GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_RENDERBUFFER, rb[2])
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb[0])
                GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_RENDERBUFFER, rb[0])
                GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, rb[1])
                check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "picture buffer" }
                GLES30.glViewport(0, 0, rw, rh); GLES30.glClearColor(0f, 0f, 0f, 0f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
                GLES30.glUseProgram(bookProg)
                fun at(name: String) = GLES30.glGetUniformLocation(bookProg, name)
                GLES30.glUniformMatrix4fv(at("uCamera"), 1, false, cam, 0); GLES30.glUniformMatrix4fv(at("uLight"), 1, false, light, 0)
                GLES30.glUniform4f(at("uEye"), eye[0], eye[1], eye[2], 1f); GLES30.glUniform4f(at("uSun"), sun[0], sun[1], sun[2], 0f)
                GLES30.glUniform4f(at("uBook"), W + s.over, s.half, s.mid + s.board / 2, s.block / 2)
                GLES30.glUniform4f(at("uPage"), rw.toFloat(), rh.toFloat(), s.groove, s.bulge)
                val cover = book.coverPaper
                GLES30.glUniform4f(at("uCloth"), (cover shr 16 and 255) / 255f, (cover shr 8 and 255) / 255f, (cover and 255) / 255f, 1f)
                GLES30.glUniform1i(at("uArt"), 0); GLES30.glUniform1i(at("uShadow"), 1)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, art)
                for (part in mesh.parts) {
                    val f = part.finish
                    GLES30.glUniform4f(at("uMatColor"), f.r, f.g, f.b, 1f)
                    GLES30.glUniform4f(at("uMatParams"), f.kind.toFloat(), f.detail, if (part.artwork != null) 1f else 0f, f.cutCode)
                    GLES30.glUniform4f(at("uMatOptics"), f.props.gx, f.props.gy, f.props.roughness, f.props.grazing)
                    GLES30.glDrawElements(GLES30.GL_TRIANGLES, part.indexCount, GLES30.GL_UNSIGNED_INT, part.indexStart * 4)
                }
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, fb[0]); GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, fb[1])
                GLES30.glBlitFramebuffer(0, 0, rw, rh, 0, 0, rw, rh, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb[1])
                val px = ByteBuffer.allocateDirect(rw * rh * 4).order(ByteOrder.nativeOrder())
                GLES30.glReadPixels(0, 0, rw, rh, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, px)
                val e = GLES30.glGetError(); check(e == GLES30.GL_NO_ERROR) { "GL error $e" }
                val big = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(px) }
                return if (rw == w) big else Bitmap.createScaledBitmap(big, w, h, true).also { big.recycle() }
            } finally {
                wrap.recycle()
                GLES30.glDeleteFramebuffers(2, fb, 0)
                GLES30.glDeleteRenderbuffers(3, rb, 0)
                GLES30.glDeleteTextures(1, intArrayOf(art), 0)
                GLES30.glDeleteBuffers(2, bufs, 0)
            }
        }
    }

    private const val VS = """#version 300 es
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
    vWorld = aPos.xyz; vNorm = aNorm.xyz; vCoord = aCoord;
    vec4 lp = uLight * aPos;
    vLight = lp.xyz * 0.5 + 0.5;
}
"""

    /** Over the reader's own surfaces (linen, boards, cut edges): a large soft key from the upper left, a sky, a bounce. */
    private const val LIGHTING = """
uniform vec4 uBook;   // board width, half height, half thickness, half block
uniform vec4 uPage;   // picture size, groove depth, spine's bulge
uniform vec4 uCloth;  // the cover's colour as printed

float ign() { return fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))); }

/** Light reaching here from the key: 1 all of it. A wide lamp: the further the thing in its way, the softer. */
float keyLight(vec3 n, float most) {
    float a = ign() * 6.2831853, ca = cos(a), sa = sin(a);
    mat2 rot = mat2(ca, -sa, sa, ca);
    float z = vLight.z - mix(0.0016, 0.0004, saturate(dot(n, uSun.xyz)));
    float gap = 0.0, hits = 0.0;
    for (int i = 0; i < 24; ++i) {
        float r = sqrt((float(i) + 0.5) / 24.0), t = float(i) * 2.3999632;
        float d = texture(uShadow, vLight.xy + rot * vec2(cos(t), sin(t)) * r * most).r;
        if (d < z) { gap += z - d; hits += 1.0; }
    }
    if (hits < 0.5) return 1.0;
    float wide = clamp(gap / hits * 0.62, 0.0007, most);
    float lit = 0.0;
    for (int i = 0; i < 40; ++i) {
        float r = sqrt((float(i) + 0.5) / 40.0), t = float(i) * 2.3999632;
        lit += texture(uShadow, vLight.xy + rot * vec2(cos(t), sin(t)) * r * wide).r < z ? 0.0 : 1.0;
    }
    return lit / 40.0;
}

float press(vec2 uv) { return smoothstep(0.03, 0.13, distance(texture(uArt, uv).rgb, uCloth.rgb)); }

void main() {
    int kind = int(uMatParams.x + 0.5);
    if (kind == 0) {
        // the ground is whatever the shelf lies on: only the shadow is drawn
        vec2 m = min(vLight.xy, 1.0 - vLight.xy);
        float s = mix(1.0, keyLight(vec3(0.0, 1.0, 0.0), 0.06), smoothstep(0.06, 0.12, min(m.x, m.y)) * step(0.0, vLight.z) * step(vLight.z, 0.999));
        vec2 c = vec2((uBook.x - uPage.w) * 0.5, 0.0), hs = vec2((uBook.x + uPage.w) * 0.5, uBook.z);
        vec2 q = abs(vWorld.xz - c) - hs;
        float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0);
        float o = 0.34 * (1.0 - s) + 0.42 * exp(-max(d, 0.0) / 2.6) + 0.20 * exp(-max(d, 0.0) / 16.0);
        vec2 e = min(gl_FragCoord.xy, uPage.xy - gl_FragCoord.xy) / uPage.x;
        o *= smoothstep(0.0, 0.05, e.x) * smoothstep(0.0, 0.03, e.y);
        o = saturate(o) * 0.82;
        fragColor = vec4(vec3(0.075, 0.062, 0.07) * o, o);
        return;
    }
    vec2 p = vCoord.xy;
    vec3 n = normalize(vNorm);
    vec3 v = normalize(uEye.xyz - vWorld);
    vec2 dx = dFdx(p), dy = dFdy(p);
    vec2 foot = abs(dx) + abs(dy);
    vec3 wx = dFdx(vWorld), wy = dFdy(vWorld);
    float det = dx.x * dy.y - dx.y * dy.x;
    vec3 t = abs(det) > 1e-9 ? (wx * dy.y - wy * dx.y) / det : vec3(1.0, 0.0, 0.0);
    t -= n * dot(n, t);
    t = dot(t, t) > 1e-8 ? normalize(t) : normalize(cross(vec3(0.0, 1.0, 0.0), n) + vec3(1e-4, 0.0, 0.0));
    vec3 b = cross(n, t);

    TextureDetail m;
    m.gain = 1.0; m.roughness = 0.8; m.anisotropy = 0.0; m.grazes = 0.04; m.slope = vec2(0.0);
    vec3 base = uMatColor.xyz;
    float fuzz = 0.0, occ = 1.0, gloss = 0.0;
    if (kind == 1 || kind == 2) {
        // the weave is drawn coarser than life: at the shelf's size the true thread is finer than a pixel
        float big = kind == 1 ? 2.9 : 1.6;
        if (kind == 1) m = linen(p / big, foot / big, uMatOptics); else m = paperSurface(2, p / big, foot / big, uMatOptics);
        m.gain = 1.0 + (m.gain - 1.0) * (kind == 1 ? 0.62 : 0.8);
        m.gain *= 1.0 + (noise2(p * 0.045) - 0.5) * 0.05;
        vec3 tx = texture(uArt, vCoord.zw).rgb;
        vec2 px = 1.6 / vec2(textureSize(uArt, 0));
        float ink = press(vCoord.zw);
        vec2 g = vec2(press(vCoord.zw + vec2(px.x, 0.0)) - press(vCoord.zw - vec2(px.x, 0.0)),
                      press(vCoord.zw - vec2(0.0, px.y)) - press(vCoord.zw + vec2(0.0, px.y)));
        base = mix(base * m.gain, srgbToLinear(tx) * (1.0 + (m.gain - 1.0) * 0.30), ink);
        m.slope *= 1.0 - 0.72 * ink;
        m.slope -= g * 0.34; // stamped in: its edges turn down
        fuzz = (kind == 1 ? 1.0 : 0.25) * (1.0 - ink); gloss = ink;
        // the groove and the foot keep some light out
        float gx = (vWorld.x - 6.6) / 2.6;
        occ *= 1.0 - 0.20 * uPage.z * exp(-gx * gx) * step(0.0, p.x);
        occ *= 1.0 - 0.30 * exp(-(vWorld.y + uBook.y) / 7.0);
    } else if (kind == 6) {
        // sheets: each its own hair's breadth out of line, in bundles
        base *= mix(vec3(1.0), cutTint(p, foot, uMatParams.y, int(uMatParams.w + 0.5)), 0.85);
        float lines = noise2(vec2(p.x * 0.012, p.y * 1.55)) * 0.5 + noise2(vec2(p.x * 0.03 + 7.0, p.y * 3.4)) * 0.5;
        base *= 0.80 + 0.36 * lines;
        m.slope.y += (lines - 0.5) * 0.5; m.roughness = 0.9;
        occ *= 1.0 - 0.45 * exp(-uBook.w * (1.0 - abs(vCoord.z)) / 1.1);
    } else if (kind == 11) {
        float stripe = smoothstep(0.35, 0.65, abs(fract(p.x * 0.46) * 2.0 - 1.0));
        base = mix(vec3(0.86, 0.82, 0.72), mix(uMatColor.xyz * 0.55, vec3(0.30, 0.05, 0.04), 0.35), stripe);
        m.roughness = 0.45;
    } else if (kind == 12) { m.roughness = 0.28; }

    vec3 ns = normalize(n - t * m.slope.x - b * m.slope.y);
    vec3 l = uSun.xyz, h = normalize(v + l);
    float sh = keyLight(n, 0.030);
    float ndl = mix(saturate(dot(ns, l)), saturate((dot(ns, l) + 0.25) / 1.25), 0.45);
    // the key stands near: its light falls away over the cover, from its upper left corner
    float away = length((vWorld - vec3(-20.0, uBook.y * 0.9, 0.0)) / vec3(310.0, 400.0, 400.0));
    float near = mix(1.20, 0.66, smoothstep(0.0, 1.10, away));
    vec3 key = vec3(1.0, 0.975, 0.94) * 0.86 * ndl * sh * near;
    vec3 sky = mix(vec3(0.40, 0.385, 0.37), vec3(0.62, 0.64, 0.67), ns.y * 0.5 + 0.5);
    sky += vec3(0.07) * saturate(ns.z) - vec3(0.22) * saturate(-ns.x);
    vec3 col = base * (key + sky * 0.74 * mix(0.66, 1.0, sh) * occ);

    float ndv = saturate(dot(ns, v));
    float a = max(0.05, m.roughness * m.roughness);
    a = mix(a, 0.16, gloss * 0.7);
    float nh = saturate(dot(ns, h)), dn = nh * nh * (a * a - 1.0) + 1.0;
    float spec = a * a / (3.14159 * dn * dn) / max(0.35, 4.0 * max(ndl, ndv) * 0.8);
    float fres = kind == 12 ? 0.7 : 0.04 + 0.96 * pow(1.0 - saturate(dot(h, v)), 5.0);
    col += vec3(1.0, 0.98, 0.95) * spec * fres * ndl * sh * near * 1.1;
    // a tall window of light at the left, seen in whatever is smooth enough
    vec3 r = reflect(-v, ns);
    float win = (1.0 - smoothstep(0.15, 0.75, abs(r.y - 0.25))) * smoothstep(-0.15, 0.45, -r.x) * (1.0 - smoothstep(0.7, 1.0, -r.x));
    col += vec3(0.95, 0.98, 1.0) * win * (0.018 + 0.05 * gloss + (kind == 2 ? 0.03 : 0.0) + (kind == 12 ? 0.5 : 0.0)) * occ;
    // cloth's bloom where it turns away
    col += (base * 0.5 + 0.10) * fuzz * pow(1.0 - ndv, 3.2) * 0.42 * occ * mix(0.5, 1.0, sh);
    fragColor = vec4(linearToSrgb(col), 1.0);
}
"""
}
