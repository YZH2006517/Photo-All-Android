package studio.photoall.folio

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 1:1 Kotlin port of the `PhotoBookSimple` 3D photo-book engine (CC BY-NC 4.0):
 * - Physical book proportions (`180 × 240 mm`, rounded 2.5 mm page corners, board overhang 2.55 / 0.5 mm)
 * - Separated closed display block thickness (`min..26 mm`) vs real thin turning leaf caliper (`0.19 / 0.27 / 1.02 mm`)
 * - Shared gutter root curve family `φ(s) = θ + α·e^(-s/k)` for resting blocks, gutter valley, and turning leaf
 * - Perspective camera (`0.90 rad` reading pitch <-> `1.54 rad` overhead editing pitch, clamped `250..900 mm`)
 * - Analytic raycast `layoutPoint` mapping tilted screen touches back to overhead 2D layout space.
 */
object PhotoBookEngine {
    const val PAGE_WIDTH_MM = 180f
    const val PAGE_HEIGHT_MM = 240f
    const val HALF_HEIGHT_MM = 120f
    const val DESK_CLEARANCE_MM = 0.22f
    const val PAGE_CORNER_MM = 2.5f
    const val PASTEDOWN_CLEARANCE_MM = 0.05f

    const val READING_ELEVATION = 0.90f
    const val OVERHEAD_ELEVATION = 1.54f

    const val KIND_DESK = 0
    const val KIND_LINEN = 1
    const val KIND_BOARD = 2
    const val KIND_UNCOATED = 3
    const val KIND_SATIN = 4
    const val KIND_MOUNTED = 5
    const val KIND_EDGE = 6

    data class SurfaceProps(val gx: Float, val gy: Float, val roughness: Float, val grazing: Float)

    fun coverProps(m: CoverMaterial): SurfaceProps = when (m) {
        CoverMaterial.CLOTH -> SurfaceProps(0.34f, 0.27f, 0.64f, 0.26f)
        CoverMaterial.PAPER -> SurfaceProps(0.21f, 0.18f, 0.87f, 0.052f)
    }

    fun paperProps(m: PaperMaterial): SurfaceProps = when (m) {
        PaperMaterial.MATTE -> SurfaceProps(0.17f, 0.49f, 0.83f, 0.073f)
        PaperMaterial.GLOSS -> SurfaceProps(0.072f, 0.088f, 0.41f, 0.15f)
        PaperMaterial.COTTON -> SurfaceProps(0.12f, 0.14f, 0.91f, 0.043f)
    }

    fun paperWhiteLinear(m: PaperMaterial): FloatArray = when (m) {
        PaperMaterial.MATTE -> srgbToLinear(245f / 255f, 241f / 255f, 232f / 255f)
        PaperMaterial.GLOSS -> srgbToLinear(244f / 255f, 246f / 255f, 249f / 255f)
        PaperMaterial.COTTON -> srgbToLinear(241f / 255f, 238f / 255f, 232f / 255f)
    }

    fun srgbDecode(v: Float): Float {
        val c = v.coerceIn(0f, 1f)
        return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

    fun srgbToLinear(r: Float, g: Float, b: Float): FloatArray =
        floatArrayOf(srgbDecode(r), srgbDecode(g), srgbDecode(b))

    fun argbToLinear(argb: Int): FloatArray =
        srgbToLinear(Color.red(argb) / 255f, Color.green(argb) / 255f, Color.blue(argb) / 255f)

    fun unit(v: Float): Float = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
    fun blend(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    fun smoothstep(t: Float): Float { val x = unit(t); return x * x * (3f - 2f * x) }

    class BookForm(
        val binding: BookBinding,
        val paper: PaperMaterial,
        val totalLeaves: Int,
    ) {
        val board: Float = binding.boardThickness
        val liner: Float = if (binding == BookBinding.BOOKLET) 0.11f else 0.31f
        val overhang: Float = if (binding == BookBinding.BOOKLET) 0.5f else 2.55f
        val caliper: Float = paper.thicknessMm
        val blockThickness: Float = run {
            val minBlock = when (binding) {
                BookBinding.CLOTH -> 8f
                BookBinding.LAYFLAT -> 12f
                BookBinding.BOOKLET -> 2.2f
            }
            min(26f, max(minBlock, max(1, totalLeaves) * caliper))
        }
        val blockBase: Float = DESK_CLEARANCE_MM + board + liner + PASTEDOWN_CLEARANCE_MM
        val closedTop: Float = blockBase + blockThickness + 0.08f + board
        val minimumGutter: Float = when (binding) {
            BookBinding.CLOTH -> 8f
            BookBinding.LAYFLAT -> 2.5f
            BookBinding.BOOKLET -> 6f
        }
        val maximumRootAngle: Float = when (binding) {
            BookBinding.CLOTH -> 1.0f
            BookBinding.LAYFLAT -> 1.3f
            BookBinding.BOOKLET -> 0.9f
        }
        val stiffness: Float = paper.flexibility
        val readingCameraHeight: Float = blockBase + blockThickness * 0.5f

        fun blockHeight(sheets: Int): Float {
            val total = max(1, totalLeaves).toFloat()
            return blockThickness * max(0, sheets).toFloat() / total
        }

        fun restingFaceHeight(closed: Boolean, rightSheets: Int): Float =
            if (closed) closedTop else blockBase + blockHeight(rightSheets)

        fun gutterScale(h: Float): Float = max(minimumGutter, h / si(maximumRootAngle))

        fun rootAngle(height: Float, k: Float): Float {
            val target = min(height / max(k, 1e-4f), si(1.5f))
            var lo = 0f; var hi = 1.5f
            repeat(14) {
                val mid = (lo + hi) * 0.5f
                if (si(mid) < target) lo = mid else hi = mid
            }
            return (lo + hi) * 0.5f
        }

        fun excess(alpha: Float, k: Float): Float {
            var sum = 0f
            val n = 20
            val span = k * 6f
            val ds = span / n
            for (i in 0 until n) {
                val s = (i + 0.5f) * ds
                sum += 1f - cos(alpha * exp(-s / k))
            }
            return sum * ds
        }

        fun bend(): Float {
            val p = 0.12f + 0.42f * stiffness
            return if (binding == BookBinding.LAYFLAT) p * 0.35f else p
        }

        private fun si(x: Float): Float {
            val x2 = x * x
            return x * (1f - x2 / 18f * (1f - x2 * 3f / 100f * (1f - x2 * 25f / 1176f)))
        }
    }

    // ---- Camera & Raycast (1:1 port of PhotoBookStage.camera / layoutPoint) ---------------------

    data class Camera(
        val targetX: Float, val targetY: Float, val targetZ: Float,
        val distance: Float,
        val elevation: Float,
        val fov: Float,
    ) {
        fun computeViewProj(
            aspect: Float,
            outMat: FloatArray,
            outEye: FloatArray,
            view: FloatArray = FloatArray(16),
            proj: FloatArray = FloatArray(16),
        ) {
            val pitch = elevation.coerceIn(0.06f, 1.54f)
            val radius = distance.coerceIn(16f, 2200f)
            val ex = targetX
            val ey = targetY + radius * sin(pitch)
            val ez = targetZ + radius * cos(pitch)
            outEye[0] = ex; outEye[1] = ey; outEye[2] = ez

            lookAtColumnMajor(ex, ey, ez, targetX, targetY, targetZ, view)

            val scale = 1f / tan(fov.coerceIn(0.12f, 1.30f) * 0.5f)
            val near = 40f; val far = 3000f
            proj.fill(0f)
            proj[0] = scale / max(aspect, 0.01f)
            proj[5] = scale
            proj[10] = -(far + near) / (far - near)
            proj[11] = -1f
            proj[14] = -(2f * far * near) / (far - near)

            mul4x4(proj, view, outMat)
        }
    }

    fun camera(rightPage: RectF, viewW: Float, viewH: Float, surface: Float, flat: Float): Camera {
        val k = max(0.01f, rightPage.width() / PAGE_WIDTH_MM)
        val h = max(1f, viewH)
        val distance = (h / (2f * k * tan(0.3f))).coerceIn(250f, 900f)
        val fov = 2f * atan(h / (2f * distance * k))
        val f = flat.coerceIn(0f, 1f)
        val elevation = READING_ELEVATION + (OVERHEAD_ELEVATION - READING_ELEVATION) * f
        val ox = (rightPage.centerX() - viewW * 0.5f) / k
        val oy = (rightPage.centerY() - viewH * 0.5f) / k
        val pitch = elevation.coerceIn(0.06f, 1.54f)
        return Camera(
            targetX = PAGE_WIDTH_MM * 0.5f - ox,
            targetY = surface + oy * cos(pitch),
            targetZ = -oy * sin(pitch),
            distance = distance,
            elevation = elevation,
            fov = fov,
        )
    }

    /**
     * Maps a touch on the tilted 3D book back onto the overhead 2D layout coordinate space
     * so selection, dragging, pinching, and dashed guides align tightly with the rendered pages.
     */
    fun layoutPoint(
        x: Float, y: Float,
        rightPage: RectF, viewW: Float, viewH: Float,
        surface: Float, plane: Float, flat: Float,
    ): PointF {
        if (flat >= 0.999f || viewW <= 1f || viewH <= 1f) return PointF(x, y)
        val cam = camera(rightPage, viewW, viewH, surface, flat)
        val pitch = cam.elevation.coerceIn(0.06f, 1.54f)
        val ex = cam.targetX
        val ey = cam.targetY + cam.distance * sin(pitch)
        val ez = cam.targetZ + cam.distance * cos(pitch)

        // back = normalize(eye - target)
        var bx = ex - cam.targetX; var by = ey - cam.targetY; var bz = ez - cam.targetZ
        val bl = sqrt(bx * bx + by * by + bz * bz).coerceAtLeast(1e-6f)
        bx /= bl; by /= bl; bz /= bl
        // right = normalize(cross((0,1,0), back)) = normalize(bz, 0, -bx)
        var rx = bz; var ry = 0f; var rz = -bx
        val rl = sqrt(rx * rx + rz * rz).coerceAtLeast(1e-6f)
        rx /= rl; rz /= rl
        // up = cross(back, right)
        val ux = by * rz - bz * ry
        val uy = bz * rx - bx * rz
        val uz = bx * ry - by * rx

        val half = tan(cam.fov * 0.5f)
        val aspect = viewW / viewH
        val ndcX = (x / viewW) * 2f - 1f
        val ndcY = 1f - (y / viewH) * 2f

        var rayX = -bx + rx * ndcX * half * aspect + ux * ndcY * half
        var rayY = -by + ry * ndcX * half * aspect + uy * ndcY * half
        var rayZ = -bz + rz * ndcX * half * aspect + uz * ndcY * half
        val rayL = sqrt(rayX * rayX + rayY * rayY + rayZ * rayZ).coerceAtLeast(1e-6f)
        rayX /= rayL; rayY /= rayL; rayZ /= rayL

        if (rayY >= -1e-4f) return PointF(x, y)
        val t = (plane - ey) / rayY
        val hitX = ex + rayX * t
        val hitZ = ez + rayZ * t
        val k = rightPage.width() / PAGE_WIDTH_MM
        return PointF(rightPage.left + hitX * k, rightPage.centerY() + hitZ * k)
    }

    /**
     * The way back of [layoutPoint]: where the page laid flat as [rightPage] lies on the screen with
     * its paper at height [plane], as a matrix from layout to screen coordinates.
     */
    fun layoutToScreen(
        rightPage: RectF, viewW: Float, viewH: Float,
        surface: Float, plane: Float, flat: Float,
    ): android.graphics.Matrix {
        val out = android.graphics.Matrix()
        if (flat >= 0.999f || viewW <= 1f || viewH <= 1f) return out
        val m = FloatArray(16)
        camera(rightPage, viewW, viewH, surface, flat).computeViewProj(viewW / viewH, m, FloatArray(3))
        val k = rightPage.width() / PAGE_WIDTH_MM
        val from = floatArrayOf(rightPage.left, rightPage.top, rightPage.right, rightPage.top,
            rightPage.right, rightPage.bottom, rightPage.left, rightPage.bottom)
        val to = FloatArray(8)
        for (i in 0 until 4) {
            val x = (from[i * 2] - rightPage.left) / k
            val z = (from[i * 2 + 1] - rightPage.centerY()) / k
            val w = m[3] * x + m[7] * plane + m[11] * z + m[15]
            to[i * 2] = ((m[0] * x + m[4] * plane + m[8] * z + m[12]) / w + 1f) * 0.5f * viewW
            to[i * 2 + 1] = (1f - (m[1] * x + m[5] * plane + m[9] * z + m[13]) / w) * 0.5f * viewH
        }
        out.setPolyToPoly(from, 0, to, 0, 4)
        return out
    }

    /** Studio directional light (matching `BookLight.direction` & orthographic shadow projection for OpenGL NDC [-1,1]). */
    object Light {
        val dir: FloatArray = run {
            val x = 0.46f; val y = 0.82f; val z = -0.34f
            val l = sqrt(x * x + y * y + z * z)
            floatArrayOf(x / l, y / l, z / l)
        }
        val matrix: FloatArray = run {
            val view = FloatArray(16)
            lookAtColumnMajor(dir[0] * 360f, dir[1] * 360f, dir[2] * 360f, 0f, 0f, 0f, view)
            // Maps view x,y in [-308,308] -> [-1,1] and view z in [-650,0] -> [-1,1] (so win z in [0,1])
            val proj = FloatArray(16)
            proj[0] = 1f / 308f
            proj[5] = 1f / 308f
            proj[10] = -2f / 650f
            proj[14] = -1f
            proj[15] = 1f
            FloatArray(16).also { mul4x4(proj, view, it) }
        }
    }

    fun lookAtColumnMajor(
        ex: Float, ey: Float, ez: Float,
        tx: Float, ty: Float, tz: Float,
        out: FloatArray,
    ) {
        var bx = ex - tx; var by = ey - ty; var bz = ez - tz
        val bl = sqrt(bx * bx + by * by + bz * bz).coerceAtLeast(1e-6f)
        bx /= bl; by /= bl; bz /= bl
        var rx = bz; var ry = 0f; var rz = -bx
        val rl = sqrt(rx * rx + rz * rz).coerceAtLeast(1e-6f)
        rx /= rl; rz /= rl
        val ux = by * rz - bz * ry
        val uy = bz * rx - bx * rz
        val uz = bx * ry - by * rx

        // Column-major layout for OpenGL ES
        out[0] = rx; out[1] = ux; out[2] = bx; out[3] = 0f
        out[4] = ry; out[5] = uy; out[6] = by; out[7] = 0f
        out[8] = rz; out[9] = uz; out[10] = bz; out[11] = 0f
        out[12] = -(rx * ex + ry * ey + rz * ez)
        out[13] = -(ux * ex + uy * ey + uz * ez)
        out[14] = -(bx * ex + by * ey + bz * ez)
        out[15] = 1f
    }

    fun mul4x4(a: FloatArray, b: FloatArray, out: FloatArray) {
        for (col in 0 until 4) {
            val b0 = b[col * 4]; val b1 = b[col * 4 + 1]; val b2 = b[col * 4 + 2]; val b3 = b[col * 4 + 3]
            for (row in 0 until 4) {
                out[col * 4 + row] = a[row] * b0 + a[4 + row] * b1 + a[8 + row] * b2 + a[12 + row] * b3
            }
        }
    }

    // ---- Mesh & Procedural Geometry Builder (1:1 port of PhotoBookGeometry.swift) ---------------

    class Finish(
        val kind: Int,
        val r: Float, val g: Float, val b: Float,
        val detail: Float = 0f,
        val cutStock: PaperMaterial? = null,
    ) {
        val props: SurfaceProps = when (kind) {
            KIND_LINEN -> coverProps(CoverMaterial.CLOTH)
            KIND_BOARD -> coverProps(CoverMaterial.PAPER)
            KIND_UNCOATED -> paperProps(PaperMaterial.MATTE)
            KIND_SATIN -> paperProps(PaperMaterial.GLOSS)
            KIND_MOUNTED -> paperProps(PaperMaterial.COTTON)
            KIND_EDGE -> paperProps(cutStock ?: PaperMaterial.MATTE)
            else -> SurfaceProps(1f, 1f, 0.81f, 0.04f)
        }
        val cutCode: Float = when (cutStock) {
            null, PaperMaterial.MATTE -> 0f
            PaperMaterial.GLOSS -> 1f
            PaperMaterial.COTTON -> 2f
        }
    }

    class Part(
        val indexStart: Int,
        val indexCount: Int,
        val finish: Finish,
        val artwork: Bitmap?,
        val castsShadow: Boolean,
    )

    /** Reusable mesh container avoiding large per-frame heap reallocations. */
    class MeshBuilder {
        // 12 floats per vertex: pos(4), normal(4), coords(4)
        private var verts = FloatArray(16384 * 12)
        @PublishedApi internal var idxs = IntArray(32768 * 3)
        var vertexCount = 0; private set
        @PublishedApi internal var indexCount = 0
        val parts = ArrayList<Part>(32)

        private var nativeVerts: FloatBuffer? = null
        private var nativeIdxs: IntBuffer? = null

        fun reset() {
            vertexCount = 0
            indexCount = 0
            parts.clear()
        }

        @PublishedApi internal fun ensureVerts(extra: Int) {
            val need = (vertexCount + extra) * 12
            if (need > verts.size) {
                var cap = verts.size
                while (cap < need) cap *= 2
                verts = verts.copyOf(cap)
            }
        }

        @PublishedApi internal fun ensureIdxs(extra: Int) {
            val need = indexCount + extra
            if (need > idxs.size) {
                var cap = idxs.size
                while (cap < need) cap *= 2
                idxs = idxs.copyOf(cap)
            }
        }

        fun emitVertex(
            px: Float, py: Float, pz: Float,
            nx: Float, ny: Float, nz: Float,
            cx: Float, cy: Float, u: Float, v: Float,
        ) {
            ensureVerts(1)
            val o = vertexCount * 12
            verts[o] = px; verts[o + 1] = py; verts[o + 2] = pz; verts[o + 3] = 1f
            verts[o + 4] = nx; verts[o + 5] = ny; verts[o + 6] = nz; verts[o + 7] = 0f
            verts[o + 8] = cx; verts[o + 9] = cy; verts[o + 10] = u; verts[o + 11] = v
            vertexCount++
        }

        inline fun surface(
            columns: Int, rows: Int, finish: Finish, artwork: Bitmap? = null,
            castsShadow: Boolean = true,
            point: (Int, Int) -> Unit,
        ) {
            val base = vertexCount
            val start = indexCount
            ensureVerts((columns + 1) * (rows + 1))
            for (row in 0..rows) {
                for (col in 0..columns) point(col, row)
            }
            val w = columns + 1
            ensureIdxs(columns * rows * 6)
            var idx = indexCount
            for (row in 0 until rows) {
                for (col in 0 until columns) {
                    val a = base + row * w + col
                    idxs[idx++] = a
                    idxs[idx++] = a + w
                    idxs[idx++] = a + 1
                    idxs[idx++] = a + 1
                    idxs[idx++] = a + w
                    idxs[idx++] = a + w + 1
                }
            }
            indexCount = idx
            parts += Part(start, idx - start, finish, artwork, castsShadow)
        }

        fun vertexBuffer(): FloatBuffer {
            val needed = vertexCount * 12
            var buf = nativeVerts
            if (buf == null || buf.capacity() < needed) {
                var cap = 16384 * 12
                while (cap < needed) cap *= 2
                buf = ByteBuffer.allocateDirect(cap * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                nativeVerts = buf
            }
            buf.clear()
            buf.put(verts, 0, needed)
            buf.flip()
            return buf
        }

        fun indexBuffer(): IntBuffer {
            val needed = indexCount
            var buf = nativeIdxs
            if (buf == null || buf.capacity() < needed) {
                var cap = 32768 * 3
                while (cap < needed) cap *= 2
                buf = ByteBuffer.allocateDirect(cap * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
                nativeIdxs = buf
            }
            buf.clear()
            buf.put(idxs, 0, needed)
            buf.flip()
            return buf
        }
    }

    private class Curve(
        sx: Float, sy: Float,
        val length: Float,
        steps: Int = 200,
        angle: (Float) -> Float,
    ) {
        private val px = FloatArray(steps + 1)
        private val py = FloatArray(steps + 1)
        private val ang = FloatArray(steps + 1)
        private val step = length / steps

        init {
            var x = sx; var y = sy
            px[0] = x; py[0] = y; ang[0] = angle(0f)
            for (i in 0 until steps) {
                val mid = angle((i + 0.5f) * step)
                x += cos(mid) * step
                y += sin(mid) * step
                px[i + 1] = x; py[i + 1] = y
                ang[i + 1] = angle((i + 1) * step)
            }
        }

        /** Writes (px, py, nx, ny, tx, ty) into [out] (length >= 6). */
        fun at(s: Float, out: FloatArray) {
            val maxIdx = px.size - 1
            val f = (s / step).coerceIn(0f, maxIdx.toFloat())
            val i = min(maxIdx - 1, f.toInt())
            val k = f - i
            out[0] = px[i] + (px[i + 1] - px[i]) * k
            out[1] = py[i] + (py[i + 1] - py[i]) * k
            val a = ang[i] + (ang[i + 1] - ang[i]) * k
            val tx = cos(a); val ty = sin(a)
            out[2] = -ty; out[3] = tx
            out[4] = tx; out[5] = ty
        }
    }

    private fun samples(a: Float, b: Float, step: Float, r1Lo: Float, r1Hi: Float, r1Fine: Float, r2Lo: Float, r2Hi: Float, r2Fine: Float): FloatArray {
        val raw = ArrayList<Float>(64)
        raw += a; raw += b
        val count = max(1, ceil((b - a) / step).toInt())
        for (i in 1 until count) raw += a + (b - a) * i / count
        fun refine(lo0: Float, hi0: Float, fine: Float) {
            val lo = max(a, lo0); val hi = min(b, hi0)
            if (hi <= lo) return
            val n = max(1, ceil((hi - lo) / fine).toInt())
            for (i in 0..n) raw += lo + (hi - lo) * i / n
        }
        refine(r1Lo, r1Hi, r1Fine)
        refine(r2Lo, r2Hi, r2Fine)
        raw.sort()
        val out = ArrayList<Float>(raw.size)
        for (v in raw) {
            if (out.isEmpty() || v - out[out.size - 1] > 0.02f) out += v
        }
        if (out.isNotEmpty() && out[out.size - 1] != b) out[out.size - 1] = b
        return FloatArray(out.size) { out[it] }
    }

    private fun rounded(px: Float, py: Float, fore: Float, halfLength: Float, radius: Float, out: FloatArray) {
        val cx = fore - radius; val cz = halfLength - radius
        var vx = px - cx; var vy = abs(py) - cz
        if (vx <= 0f || vy <= 0f) { out[0] = px; out[1] = py; return }
        val len = hypot(vx, vy)
        if (len > radius) { val k = radius / len; vx *= k; vy *= k }
        out[0] = cx + vx
        out[1] = (if (py < 0f) -1f else 1f) * (cz + vy)
    }

    private class Rim(val px: FloatArray, val py: FloatArray, val nx: FloatArray, val ny: FloatArray, val along: FloatArray)

    private fun outline(fore: Float, halfLength: Float, radius: Float, ss: FloatArray, zs: FloatArray): Rim {
        val head = ss.filter { it <= fore - radius }
        val foreZ = zs.filter { abs(it) <= halfLength - radius }
        val arc = 10
        val cap = head.size * 2 + foreZ.size + (arc - 1) * 2
        val px = FloatArray(cap); val py = FloatArray(cap)
        val nx = FloatArray(cap); val ny = FloatArray(cap)
        val along = FloatArray(cap)
        var k = 0
        for (s in head) { px[k] = s; py[k] = -halfLength; nx[k] = 0f; ny[k] = -1f; k++ }
        for (i in 1 until arc) {
            val a = (PI * 0.5 * i / arc).toFloat()
            val cnx = sin(a); val cny = -cos(a)
            px[k] = fore - radius + cnx * radius; py[k] = -(halfLength - radius) + cny * radius
            nx[k] = cnx; ny[k] = cny; k++
        }
        for (z in foreZ) { px[k] = fore; py[k] = z; nx[k] = 1f; ny[k] = 0f; k++ }
        for (i in 1 until arc) {
            val a = (PI * 0.5 * i / arc).toFloat()
            val cnx = cos(a); val cny = sin(a)
            px[k] = fore - radius + cnx * radius; py[k] = (halfLength - radius) + cny * radius
            nx[k] = cnx; ny[k] = cny; k++
        }
        for (i in head.indices.reversed()) { px[k] = head[i]; py[k] = halfLength; nx[k] = 0f; ny[k] = 1f; k++ }
        var total = 0f
        for (i in 0 until k) {
            if (i > 0) total += hypot(px[i] - px[i - 1], py[i] - py[i - 1])
            along[i] = total
        }
        return Rim(px, py, nx, ny, along)
    }

    private fun appendSheet(
        mesh: MeshBuilder, curve: Curve, halfLength: Float, thickness: Float, radius: Float,
        front: Finish, back: Finish, edge: Finish,
        frontArtwork: Bitmap? = null, backArtwork: Bitmap? = null, fine: Boolean = false, flat: Boolean = false,
        centerBias: Float = 0f,
    ) {
        val w = curve.length; val half = thickness * 0.5f
        val ss = if (flat) {
            samples(0f, w, 45f, 0f, 0f, 10f, w - radius, w, radius * 0.45f)
        } else {
            samples(0f, w, if (fine) 8f else 14f, 0f, 28f, if (fine) 2.5f else 4f, w - radius, w, radius * 0.4f)
        }
        val zs = samples(-halfLength, halfLength, if (flat) 48f else 30f, -halfLength, -halfLength + radius, radius * 0.45f, halfLength - radius, halfLength, radius * 0.45f)
        val q = FloatArray(2); val cv = FloatArray(6)

        // centerBias in [-1, +1] shifts sheet along its normal: -1 aligns front face exactly on curve (t=0), +1 aligns back face exactly on curve (t=1)
        val shift = half * centerBias
        for (face in floatArrayOf(1f, -1f)) {
            mesh.surface(ss.size - 1, zs.size - 1, if (face > 0f) front else back, if (face > 0f) frontArtwork else backArtwork) { c, row ->
                rounded(ss[c], zs[row], w, halfLength, radius, q)
                curve.at(q[0], cv)
                val off = half * face + shift
                val ax = cv[0] + cv[2] * off
                val ay = cv[1] + cv[3] * off
                val u = q[0] / w
                val v = (q[1] + halfLength) / (2f * halfLength)
                mesh.emitVertex(ax, ay, q[1], cv[2] * face, cv[3] * face, 0f, q[0], q[1], if (face > 0f) u else 1f - u, v)
            }
        }
        val rim = outline(w, halfLength, radius, ss, zs)
        mesh.surface(rim.px.size - 1, 1, edge) { c, row ->
            curve.at(rim.px[c], cv)
            val off = (if (row == 0) -half else half) + shift
            val ax = cv[0] + cv[2] * off
            val ay = cv[1] + cv[3] * off
            var ox = cv[4] * rim.nx[c]; var oy = cv[5] * rim.nx[c]; var oz = rim.ny[c]
            val ol = sqrt(ox * ox + oy * oy + oz * oz).coerceAtLeast(1e-6f)
            ox /= ol; oy /= ol; oz /= ol
            mesh.emitVertex(ax, ay, rim.py[c], ox, oy, oz, rim.along[c], if (row == 0) 0f else thickness, 0f, 0f)
        }
        // Spine-side end of sheet
        mesh.surface(1, 1, edge) { c, row ->
            curve.at(0f, cv)
            val off = (if (row == 0) -half else half) + shift
            mesh.emitVertex(cv[0] + cv[2] * off, cv[1] + cv[3] * off, if (c == 0) -halfLength else halfLength, -cv[4], -cv[5], 0f, 0f, row * thickness, 0f, 0f)
        }
    }

    private fun appendBlock(
        mesh: MeshBuilder, form: BookForm, side: Float, height: Float, k: Float,
        squareBack: Float, top: Finish, edge: Finish, artwork: Bitmap?,
    ) {
        if (height <= 0.04f) return
        val wPage = PAGE_WIDTH_MM; val l = HALF_HEIGHT_MM; val r = PAGE_CORNER_MM
        val yb = form.blockBase
        val rowFrac = floatArrayOf(0f, 0.5f, 1f)
        val layers = Array(rowFrac.size) { i ->
            val u = rowFrac[i]
            val rise = u * height * (1f - squareBack)
            val alpha = form.rootAngle(rise, k)
            val len = wPage + form.excess(alpha, k)
            Curve(0f, yb + u * height * squareBack, len, steps = 120) { s -> alpha * exp(-s / k) }
        }
        val topLayer = layers[layers.lastIndex]
        val w = topLayer.length
        val ss = samples(0f, w, 14f, 0f, max(12f, k * 4f), 2.5f, w - r, w, r * 0.4f)
        val zs = samples(-l, l, 30f, -l, -l + r, r * 0.45f, l - r, l, r * 0.45f)
        val flip = side < 0f
        val q = FloatArray(2); val cv = FloatArray(6)

        mesh.surface(ss.size - 1, zs.size - 1, top, artwork) { c, row ->
            rounded(ss[c], zs[row], w, l, r, q)
            topLayer.at(q[0], cv)
            val u = q[0] / w
            val v = (q[1] + l) / (2f * l)
            mesh.emitVertex(cv[0] * side, cv[1], q[1], cv[2] * side, cv[3], 0f, q[0] * side, q[1], if (flip) 1f - u else u, v)
        }
        val rim = outline(w, l, r, ss, zs)
        mesh.surface(rim.px.size - 1, rowFrac.size - 1, edge) { c, row ->
            val layer = layers[row]
            val s = rim.px[c] * layer.length / w
            layer.at(s, cv)
            var ox = cv[4] * rim.nx[c] * side; var oy = cv[5] * rim.nx[c]; var oz = rim.ny[c]
            val ol = sqrt(ox * ox + oy * oy + oz * oz).coerceAtLeast(1e-6f)
            ox /= ol; oy /= ol; oz /= ol
            mesh.emitVertex(cv[0] * side, cv[1], rim.py[c], ox, oy, oz, rim.along[c], cv[1] - yb, 0f, 0f)
        }
        if (squareBack > 0.001f) {
            mesh.surface(1, 1, edge) { c, row ->
                val y = yb + row * height * squareBack
                mesh.emitVertex(0f, y, if (c == 0) -l else l, -side, 0f, 0f, c * 2f * l, y - yb, 0f, 0f)
            }
        }
    }

    private fun appendSpine(mesh: MeshBuilder, desk: Float, height: Float, bulge: Float, halfLength: Float, finish: Finish) {
        val steps = 10
        val px = FloatArray(steps + 1); val py = FloatArray(steps + 1)
        val nx = FloatArray(steps + 1); val ny = FloatArray(steps + 1)
        for (i in 0..steps) {
            val v = i.toFloat() / steps
            px[i] = -bulge * sin(PI * v).toFloat()
            py[i] = desk + v * height
            val dx = (-bulge * PI * cos(PI * v)).toFloat()
            val dy = height
            val dl = hypot(dx, dy)
            if (dl > 1e-5f) { nx[i] = -dy / dl; ny[i] = dx / dl } else { nx[i] = -1f; ny[i] = 0f }
        }
        mesh.surface(steps, 1, finish) { c, row ->
            val z = if (row == 0) -halfLength else halfLength
            mesh.emitVertex(px[c], py[c], z, nx[c], ny[c], 0f, z, py[c] - desk, 0f, 0f)
        }
        for (z in floatArrayOf(-halfLength, halfLength)) {
            val nz = if (z > 0f) 1f else -1f
            mesh.surface(steps, 1, finish) { c, row ->
                val x = if (row == 0) 0f else px[c]
                mesh.emitVertex(x, py[c], z, 0f, 0f, nz, x, py[c] - desk, 0f, 0f)
            }
        }
    }

    /** Builds the complete 3D photo-book mesh (desk + boards + spine + blocks + turning leaf) into [mesh]. */
    fun buildMesh(state: BookRenderState, mesh: MeshBuilder): BookForm {
        mesh.reset()
        val totalLeaves = max(1, state.totalSheets)
        val form = BookForm(state.binding, state.paperMaterial, totalLeaves)
        val w = PAGE_WIDTH_MM; val l = HALF_HEIGHT_MM; val r = PAGE_CORNER_MM
        val board = form.board; val overhang = form.overhang
        val caliper = form.caliper; val desk = DESK_CLEARANCE_MM; val yb = form.blockBase

        val covLin = argbToLinear(state.coverColor)
        val cover = Finish(if (state.coverMaterial == CoverMaterial.CLOTH) KIND_LINEN else KIND_BOARD, covLin[0], covLin[1], covLin[2])
        val paperKind = when (state.paperMaterial) {
            PaperMaterial.MATTE -> KIND_UNCOATED
            PaperMaterial.GLOSS -> KIND_SATIN
            PaperMaterial.COTTON -> KIND_MOUNTED
        }
        val pBase = argbToLinear(state.paperColor)
        val pWhite = paperWhiteLinear(state.paperMaterial)
        val uWhite = paperWhiteLinear(PaperMaterial.MATTE)
        val paper = Finish(
            paperKind,
            pBase[0] * pWhite[0] / uWhite[0],
            pBase[1] * pWhite[1] / uWhite[1],
            pBase[2] * pWhite[2] / uWhite[2],
        )
        val endpaper = Finish(KIND_UNCOATED, 0.65f, 0.66f, 0.625f)
        val blockEdge = Finish(KIND_EDGE, paper.r * 0.93f, paper.g * 0.92f, paper.b * 0.89f, caliper, state.paperMaterial)

        // Desk finish (exact PhotoBookGeometry table color)
        val tableRgb = if (state.deskColor != null) {
            argbToLinear(state.deskColor.desk.first)
        } else if (state.surface == Surface.LIMESTONE) {
            floatArrayOf(0.54f, 0.515f, 0.471f)
        } else {
            argbToLinear(state.surface.light)
        }
        val deskFinish = Finish(KIND_DESK, tableRgb[0], tableRgb[1], tableRgb[2])
        mesh.surface(1, 1, deskFinish, castsShadow = false) { x, z ->
            val px = (x * 2 - 1) * 6000f
            val pz = (z * 2 - 1) * 6000f
            mesh.emitVertex(px, 0f, pz, 0f, 1f, 0f, px, pz, 0f, 0f)
        }

        // Resolve pose: pair == 0 means cover turn (closed <-> open first spread)
        val p = if (state.turning) unit(state.progress) else 0f
        val isTurning = state.turning && p > 0.0005f && p < 0.9995f
        val effectiveClosed = if (state.turning && p >= 0.9995f) state.toClosed else state.fromClosed
        val turningCover = (isTurning && (state.fromClosed || state.toClosed)) || (!isTurning && effectiveClosed)
        // phase: 0 = right closed / start of forward turn, 1 = left open / end of forward turn
        val phase = when {
            !isTurning -> if (effectiveClosed) 0f else 0f
            state.direction > 0 -> p
            else -> 1f - p
        }
        val openAmount = if (turningCover) phase else 1f
        val opened = smoothstep(openAmount)

        // Back board and rear pastedown (stationary flat rigid planes on right)
        val boardW = w + overhang; val boardH = l + overhang; val boardR = r + overhang
        appendSheet(mesh, Curve(0f, desk + board * 0.5f, boardW, steps = 8) { 0f },
            boardH, board, boardR, cover, cover, cover, flat = true)
        val liner = form.liner
        appendSheet(mesh, Curve(0.6f, desk + board + 0.01f + liner * 0.5f, w - 0.6f, steps = 8) { 0f },
            l, liner, r, endpaper, endpaper, endpaper, flat = true)

        // Spine: rounded back when closed, folding flat under the gutter as cover opens
        val closedTop = form.closedTop
        val spineHeight = blend(closedTop - desk, board, opened)
        val bulge = blend(min(2.6f, (closedTop - desk) * 0.2f), 0f, opened)
        appendSpine(mesh, desk, spineHeight, bulge, boardH, cover)

        // Front board: rigid, hinged at top of spine
        val hingeY = desk + spineHeight - board * 0.5f
        val coverAngle = (PI * openAmount).toFloat()
        val coverBmp = when {
            state.coverBitmap != null -> state.coverBitmap
            state.fromClosed -> state.fromRight
            state.toClosed -> state.toRight
            else -> null
        }
        appendSheet(
            mesh, Curve(0f, hingeY, boardW, steps = 8) { coverAngle },
            boardH, board, boardR, cover, endpaper, cover,
            frontArtwork = coverBmp, backArtwork = null, flat = true,
        )

        if (turningCover) {
            // Whole block sits on right: square-backed brick when closed, eases into gutter as cover opens
            val h = form.blockThickness
            val underRightBmp = when {
                !isTurning && effectiveClosed -> null
                state.direction > 0 -> state.toRight
                else -> state.fromRight
            }
            appendBlock(mesh, form, 1f, h, form.gutterScale(h), 1f - opened, paper, blockEdge, underRightBmp)
        } else if (!isTurning) {
            val curLeft = if (state.turning && p >= 0.9995f) state.toLeft else state.fromLeft
            val curRight = if (state.turning && p >= 0.9995f) state.toRight else state.fromRight
            val curLs = if (state.turning && p >= 0.9995f) state.toLeftSheets else state.fromLeftSheets
            val curRs = if (state.turning && p >= 0.9995f) state.toRightSheets else state.fromRightSheets
            val hRight = form.blockHeight(curRs)
            val hLeft = form.blockHeight(curLs)
            appendBlock(mesh, form, 1f, hRight, form.gutterScale(hRight), 0f, paper, blockEdge, curRight)
            appendBlock(mesh, form, -1f, hLeft, form.gutterScale(hLeft), 0f, paper, blockEdge, curLeft)
        } else {
            // Active inner-leaf turn: map (a, b) so a is the lower-index spread and b is the higher-index spread
            val aLeftBmp = if (state.direction > 0) state.fromLeft else state.toLeft
            val aRightBmp = if (state.direction > 0) state.fromRight else state.toRight
            val bLeftBmp = if (state.direction > 0) state.toLeft else state.fromLeft
            val bRightBmp = if (state.direction > 0) state.toRight else state.fromRight
            val aLs = if (state.direction > 0) state.fromLeftSheets else state.toLeftSheets
            val aRs = if (state.direction > 0) state.fromRightSheets else state.toRightSheets
            val bLs = if (state.direction > 0) state.toLeftSheets else state.fromLeftSheets
            val bRs = if (state.direction > 0) state.toRightSheets else state.fromRightSheets

            val rightBefore = form.blockHeight(aRs)
            val rightAfter = form.blockHeight(bRs)
            val leftBefore = form.blockHeight(aLs)
            val leftAfter = form.blockHeight(bLs)
            val leaf = min(caliper, max(0f, rightBefore - rightAfter))
            val kRightStart = form.gutterScale(rightBefore)
            val kLeftEnd = form.gutterScale(leftAfter)
            // Right block settles strictly while covered during the opening half (phase 0..0.48);
            // Left block only rises strictly beneath the descending leaf (and when leftBefore==0, stays hidden until leaf covers it at phase>=0.88 so zero ghost cream page flashes on Page 1->2!)
            val rightTransfer = smoothstep(phase / 0.48f)
            val leftTransfer = if (leftBefore <= 0.04f) {
                if (phase < 0.88f) 0f else smoothstep((phase - 0.88f) / 0.12f)
            } else {
                smoothstep((phase - 0.52f) / 0.48f)
            }
            val rightHeight = blend(max(0f, rightBefore - leaf), rightAfter, rightTransfer)
            val leftHeight = blend(leftBefore, max(0f, leftAfter - leaf), leftTransfer)

            // Match resting block gutterScale continuously at t=0 and t=1 (eliminates post-turn spine micro-snap)
            val kRightBlock = form.gutterScale(rightHeight)
            val kLeftBlock = form.gutterScale(leftHeight)
            appendBlock(mesh, form, 1f, rightHeight, kRightBlock, 0f, paper, blockEdge, bRightBmp)
            appendBlock(mesh, form, -1f, leftHeight, kLeftBlock, 0f, paper, blockEdge, aLeftBmp)

            // Turning thin leaf rooted at gutter bottom (x=0, y=yb):
            // Top visible face matches exact resting rightBefore curve at t=0 (centerBias=-1)
            // and exact resting leftAfter curve at t=1 (centerBias=+1) with identical 120-step integration (0.000mm snap!)
            val alphaRight = form.rootAngle(rightBefore, kRightStart)
            val alphaLeft = form.rootAngle(leftAfter, kLeftEnd)
            val t = phase
            val theta = (PI * t).toFloat()
            val root = alphaRight + t * (PI.toFloat() - alphaLeft - alphaRight)
            val k = blend(kRightStart, kLeftEnd, t)
            val forward = if (state.direction >= 0) 1f else -1f
            val trail = -forward * form.bend() * sin(PI * t).toFloat()
            val lenRight = w + form.excess(alphaRight, kRightStart)
            val lenLeft = w + form.excess(alphaLeft, kLeftEnd)
            val len = blend(lenRight, lenLeft, t)
            val curve = Curve(0f, yb, len, steps = 120) { s ->
                val u = s / len
                theta + (root - theta) * exp(-s / k) + trail * u.pow(1.6f)
            }
            val bias = blend(-1f, 1f, smoothstep(t))
            // Keep front & back faces safely separated in mid-air (zero Z-fighting at vertical crossing), smoothly converging to exact leaf caliper at t=0 and t=1
            val renderThickness = max(0.12f, leaf) + 0.22f * sin(PI * t).toFloat()
            appendSheet(
                mesh, curve, l, renderThickness, r,
                paper, paper, blockEdge,
                frontArtwork = aRightBmp, backArtwork = bLeftBmp, fine = true, centerBias = bias,
            )
        }
        return form
    }
}
