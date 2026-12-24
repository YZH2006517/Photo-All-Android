package studio.photoall.folio

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural tangent-space PBR surface maps (RG = tangent normal xy mapped 0..255, B = roughness, A = crevice AO).
 * Generated once on the background GL thread and uploaded as tileable RGBA8 textures, giving covers and pages
 * physical directional lighting (Charlie cloth sheen, GGX leather/gloss specular, Oren-Nayar matte paper)
 * without ever washing out cover blacks or laying milky overlays on top of cover photos.
 */
object BookPbrMaps {
    private fun hash2(ix: Int, iy: Int, seed: Int): Float {
        var h = (ix * 374761393) + (iy * 668265263) + (seed * 1442695041)
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0x7fffffff) / 2147483647f
    }

    private fun smoothNoiseTileable(x: Float, y: Float, period: Int, seed: Int): Float {
        val px = ((x % period) + period) % period
        val py = ((y % period) + period) % period
        val ix = floor(px).toInt()
        val iy = floor(py).toInt()
        val fx = px - ix
        val fy = py - iy
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)
        val ix1 = (ix + 1) % period
        val iy1 = (iy + 1) % period
        val a = hash2(ix, iy, seed)
        val b = hash2(ix1, iy, seed)
        val c = hash2(ix, iy1, seed)
        val d = hash2(ix1, iy1, seed)
        return (a + (b - a) * ux) + ((c + (d - c) * ux) - (a + (b - a) * ux)) * uy
    }

    private fun fbmTileable(u: Float, v: Float, baseFreq: Int, octaves: Int, seed: Int): Float {
        var sum = 0f
        var amp = 0.5f
        var norm = 0f
        var freq = baseFreq
        for (o in 0 until octaves) {
            sum += amp * smoothNoiseTileable(u * freq, v * freq, freq, seed + o * 97)
            norm += amp
            amp *= 0.5f
            freq *= 2
        }
        return sum / norm
    }

    /** Packs heightfield [h] + [rough] + [ao] into RGBA8 tangent-space normal/roughness/AO bitmap. */
    private fun packFromHeight(size: Int, h: FloatArray, rough: FloatArray, ao: FloatArray, strength: Float): Bitmap {
        val px = IntArray(size * size)
        val mask = size - 1
        for (y in 0 until size) {
            val ym = (y - 1) and mask
            val yp = (y + 1) and mask
            for (x in 0 until size) {
                val xm = (x - 1) and mask
                val xp = (x + 1) and mask
                val dx = (h[y * size + xp] - h[y * size + xm]) * strength
                val dy = (h[yp * size + x] - h[ym * size + x]) * strength
                val invLen = 1f / sqrt(dx * dx + dy * dy + 1f)
                val nx = (-dx * invLen * 0.5f + 0.5f).coerceIn(0f, 1f)
                val ny = (-dy * invLen * 0.5f + 0.5f).coerceIn(0f, 1f)
                val r = (nx * 255f + 0.5f).toInt().coerceIn(0, 255)
                val g = (ny * 255f + 0.5f).toInt().coerceIn(0, 255)
                val b = (rough[y * size + x].coerceIn(0.04f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
                val a = (ao[y * size + x].coerceIn(0.25f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
                px[y * size + x] = Color.argb(a, r, g, b)
            }
        }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    /**
     * Bookbinding linen cloth (256×256): realistic woven warp & weft threads with rounded cylindrical
     * cross-sections, organic thread thickness variation, and micro-slub fibers.
     */
    fun createClothMap(): Bitmap {
        val n = 256
        val h = FloatArray(n * n)
        val rough = FloatArray(n * n)
        val ao = FloatArray(n * n)
        val threads = 32 // 32 woven threads across the 256px tile (8px per thread)
        val cell = n.toFloat() / threads
        for (y in 0 until n) {
            val v = y.toFloat() / n
            for (x in 0 until n) {
                val u = x.toFloat() / n
                val tx = x / cell
                val ty = y / cell
                val ix = floor(tx).toInt()
                val iy = floor(ty).toInt()
                val fx = tx - ix // 0..1 across warp thread
                val fy = ty - iy // 0..1 across weft thread
                val warpOver = ((ix + iy) and 1) == 0

                // Cylindrical thread profile (smooth dome across thread width, gentle dip at crossings)
                val crossWarp = sin(fx * PI.toFloat()).coerceAtLeast(0f)
                val alongWarp = 0.62f + 0.38f * sin(fy * PI.toFloat())
                val crossWeft = sin(fy * PI.toFloat()).coerceAtLeast(0f)
                val alongWeft = 0.62f + 0.38f * sin(fx * PI.toFloat())

                // Subtle organic thread-thickness slub & fine cotton fiber noise
                val slubX = 0.88f + 0.24f * smoothNoiseTileable(u * threads, v * 4f, threads, 11)
                val slubY = 0.88f + 0.24f * smoothNoiseTileable(u * 4f, v * threads, threads, 29)
                val micro = fbmTileable(u, v, 16, 3, 73)

                val hWarp = crossWarp * alongWarp * slubX * (if (warpOver) 1.0f else 0.42f)
                val hWeft = crossWeft * alongWeft * slubY * (if (!warpOver) 1.0f else 0.42f)
                val height = maxOf(hWarp, hWeft) * 0.86f + micro * 0.14f

                val idx = y * n + x
                h[idx] = height
                // Thread tops slightly smoother than dark interstitial crevices
                rough[idx] = (0.76f - height * 0.18f + (micro - 0.5f) * 0.08f).coerceIn(0.45f, 0.94f)
                // Crevice AO gives crisp linen depth without lightening blacks
                ao[idx] = (0.64f + 0.36f * sqrt(height.coerceIn(0f, 1f))).coerceIn(0.58f, 1f)
            }
        }
        return packFromHeight(n, h, rough, ao, strength = 2.6f)
    }

    /**
     * Fine-grain Italian calfskin / Nappa leather (256×256): silky, finely textured micro-pebble hide
     * with soft shallow creases, consistent satin luster, and clean minimal crevice AO (zero spotty pitting).
     */
    fun createLeatherMap(): Bitmap {
        val n = 256
        val h = FloatArray(n * n)
        val rough = FloatArray(n * n)
        val ao = FloatArray(n * n)

        // Fine tileable 28x28 organic micro-grain cells
        val cells = 28
        val jx = FloatArray(cells * cells)
        val jy = FloatArray(cells * cells)
        for (cy in 0 until cells) {
            for (cx in 0 until cells) {
                val idx = cy * cells + cx
                jx[idx] = 0.22f + 0.56f * hash2(cx, cy, 401)
                jy[idx] = 0.22f + 0.56f * hash2(cx, cy, 809)
            }
        }

        for (y in 0 until n) {
            val v = y.toFloat() / n
            val gy = v * cells
            val iy = floor(gy).toInt()
            for (x in 0 until n) {
                val u = x.toFloat() / n
                val gx = u * cells
                val ix = floor(gx).toInt()

                var d1 = 99f
                var d2 = 99f
                for (oy in -1..1) {
                    val ny = (iy + oy + cells) % cells
                    for (ox in -1..1) {
                        val nx = (ix + ox + cells) % cells
                        val ci = ny * cells + nx
                        val px = ix + ox + jx[ci]
                        val py = iy + oy + jy[ci]
                        val dist = hypot(gx - px, gy - py)
                        if (dist < d1) {
                            d2 = d1; d1 = dist
                        } else if (dist < d2) {
                            d2 = dist
                        }
                    }
                }
                // Soft smoothstep dome profile — gentle supple calfskin pillowing without sharp dark cracks
                val t = ((d2 - d1) / 0.45f).coerceIn(0f, 1f)
                val dome = t * t * (3f - 2f * t)
                val supple = fbmTileable(u, v, 6, 3, 521)
                val micro = smoothNoiseTileable(u * 48f, v * 48f, 48, 919)

                val height = dome * 0.52f + supple * 0.36f + micro * 0.12f
                val idx = y * n + x
                h[idx] = height
                // Smooth satin calfskin luster (0.38..0.52) without harsh bright/dark speckles
                rough[idx] = (0.50f - dome * 0.11f + (supple - 0.5f) * 0.05f).coerceIn(0.36f, 0.56f)
                // Clean, restrained AO so solid leather covers stay pure and rich, never blotchy
                ao[idx] = (0.90f + 0.10f * dome).coerceIn(0.88f, 1f)
            }
        }
        return packFromHeight(n, h, rough, ao, strength = 0.95f)
    }

    /**
     * Fine art / cotton matte paper (256×256): soft multi-octave paper tooth + subtle organic fiber micro-relief.
     */
    fun createPaperMap(): Bitmap {
        val n = 256
        val h = FloatArray(n * n)
        val rough = FloatArray(n * n)
        val ao = FloatArray(n * n)
        for (y in 0 until n) {
            val v = y.toFloat() / n
            for (x in 0 until n) {
                val u = x.toFloat() / n
                val tooth = fbmTileable(u, v, 8, 4, 131)
                val fine = smoothNoiseTileable(u * 64f, v * 64f, 64, 277)
                // Anisotropic subtle cotton fiber direction
                val fiber = smoothNoiseTileable(u * 24f + v * 6f, v * 48f - u * 4f, 48, 353)
                val height = tooth * 0.55f + fine * 0.25f + fiber * 0.20f
                val idx = y * n + x
                h[idx] = height
                rough[idx] = (0.86f + (tooth - 0.5f) * 0.10f).coerceIn(0.75f, 0.96f)
                ao[idx] = (0.91f + 0.09f * height).coerceIn(0.88f, 1f)
            }
        }
        return packFromHeight(n, h, rough, ao, strength = 1.15f)
    }

    /**
     * Gloss laminate coat (64×64): subtle micro-undulation for organic specular roll-off (not mirror-plastic flat).
     */
    fun createGlossMap(): Bitmap {
        val n = 64
        val h = FloatArray(n * n)
        val rough = FloatArray(n * n)
        val ao = FloatArray(n * n)
        for (y in 0 until n) {
            val v = y.toFloat() / n
            for (x in 0 until n) {
                val u = x.toFloat() / n
                val wave = fbmTileable(u, v, 4, 3, 617)
                val idx = y * n + x
                h[idx] = wave
                rough[idx] = (0.16f + (wave - 0.5f) * 0.05f).coerceIn(0.10f, 0.26f)
                ao[idx] = 1f
            }
        }
        return packFromHeight(n, h, rough, ao, strength = 0.28f)
    }
}
