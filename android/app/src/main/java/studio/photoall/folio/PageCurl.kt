package studio.photoall.folio

import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Physical arc-length-preserving page curl geometry (1:1 port of iOS PhotoZine `PageCurl.swift`).
 * Supports cylindrical/conical pinch curl (`grab` in [0, 1]), binding-dependent flexibility, rigid
 * hardcover board rotation, subtle overhead lift (`-z * 0.105`), and painter's depth sorting.
 */
object PageCurl {
    class Edge(val top: PointF, val bottom: PointF, val depth: Float)

    class Strip(
        val u: Float,
        val end: Float,
        val topLeft: PointF,
        val topRight: PointF,
        val bottomRight: PointF,
        val bottomLeft: PointF,
        val front: Boolean,
        val shade: Float,
        val depth: Float,
        val angle: Float = 0f,
    )

    fun strips(
        rect: RectF,
        progress: Float,
        direction: Int,
        grab: Float = 0.73f,
        flex: Float = 1.38f,
        rigid: Boolean = false,
    ): List<Strip> {
        val count = if (rigid) 12 else 32
        val step = 1f / count
        val sign = if (direction > 0) 1f else -1f
        val p = progress.coerceIn(0f, 1f)
        val sweep = sin(PI * p).toFloat()
        val baseAngle = (PI * p).toFloat()
        val peak = if (rigid) 0f else sweep * flex
        val corner = grab.coerceIn(0f, 1f) - 0.5f
        val distance = max(rect.width() * 3.9f, 1f)
        val midY = rect.centerY()
        val segLen = rect.width() * step

        fun project(x: Float, z: Float, y: Float): PointF {
            val scale = distance / max(distance - z, distance * 0.62f)
            val sx = rect.left + sign * x * scale
            val sy = midY + (y - midY) * scale - z * 0.105f
            return PointF(sx, sy)
        }

        val edges = ArrayList<Edge>(count + 1)
        val angles = FloatArray(count)
        edges += Edge(PointF(rect.left, rect.top), PointF(rect.left, rect.bottom), 0f)

        var topX = 0f; var topZ = 0f
        var botX = 0f; var botZ = 0f
        for (i in 0 until count) {
            val uMid = (i + 0.5f) * step
            val angle = baseAngle + peak * (uMid - 0.46f)
            val skew = peak * corner * uMid * 0.52f
            val topA = angle + skew
            val botA = angle - skew
            topX += segLen * cos(topA); topZ += segLen * sin(topA)
            botX += segLen * cos(botA); botZ += segLen * sin(botA)
            angles[i] = angle
            edges += Edge(project(topX, topZ, rect.top), project(botX, botZ, rect.bottom), (topZ + botZ) * 0.5f)
        }

        val out = ArrayList<Strip>(count)
        for (i in 0 until count) {
            val a = edges[i]
            val b = edges[i + 1]
            val advance = 0.5f * ((b.top.x - a.top.x) + (b.bottom.x - a.bottom.x))
            if (abs(advance) <= 0.025f) continue
            val front = (advance * sign) > 0f
            val light = sweep * sin(angles[i])
            val shade = max(0f, light) * if (front) 0.13f else 0.21f
            out += Strip(
                u = i * step,
                end = (i + 1) * step,
                topLeft = a.top,
                topRight = b.top,
                bottomRight = b.bottom,
                bottomLeft = a.bottom,
                front = front,
                shade = shade,
                depth = 0.5f * (a.depth + b.depth),
                angle = angles[i],
            )
        }
        // Painter's order: farthest to nearest
        out.sortBy { it.depth }
        return out
    }
}
