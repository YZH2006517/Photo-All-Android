package org.photoall.film.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * The app's line icons, drawn in a 24 x 24 box with a 1.6 stroke and round ends (the
 * design's icon set), in one colour. No icon font or vector resources: the same
 * strokes on every phone.
 */
class Icon(private val kind: Kind, color: Int, private val stroke: Float = 1.6f, private val filled: Boolean = false) : Drawable() {
    enum class Kind { FLASH, FLASH_OFF, HISTOGRAM, TUNE, GRID, CHEVRON, BACK, FLIP, HEART, SHARE, INFO, TRASH, OPEN, CHECK, FRAME, ROTATE,
        LOUPE, CROSS, PLAY, PAUSE, LAMP, LIGHTBOX, SPREAD, GATHER, EDIT, MIRROR, CAMERA, GEAR, IMPORT, SHELF, COLLAGE, BOOK,
        QR, PRESET, APERTURE, BOOKS, ROTATE3D, WAVEFORM, MOON, PENCIL }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }
    private val path = Path()
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = minOf(b.width(), b.height()).toFloat()
        val s = size / 24f
        canvas.save()
        canvas.translate(b.exactCenterX() - size / 2, b.exactCenterY() - size / 2)
        canvas.scale(s, s)
        paint.strokeWidth = stroke
        // 经典: on the liquid glass the strokes a little fuller, lifted by a soft shadow (they read
        // on any photo the glass bends)
        if (Style.glass && android.graphics.Color.luminance(paint.color) > 0.5f) {
            paint.strokeWidth = stroke * 1.15f
            paint.setShadowLayer(1.1f, 0f, 0.35f, 0x66000000)
        } else paint.clearShadowLayer()
        path.reset()
        when (kind) {
            Kind.FLASH, Kind.FLASH_OFF -> {
                path.moveTo(13f, 2f); path.lineTo(4f, 14f); path.lineTo(11f, 14f); path.lineTo(10f, 22f)
                path.lineTo(19f, 10f); path.lineTo(12f, 10f); path.close()
                canvas.drawPath(path, paint)
                if (kind == Kind.FLASH_OFF) canvas.drawLine(3f, 3f, 21f, 21f, paint)
            }
            Kind.HISTOGRAM -> {
                canvas.drawLine(3f, 20f, 21f, 20f, paint)
                canvas.drawLine(6f, 20f, 6f, 15f, paint)
                canvas.drawLine(10f, 20f, 10f, 9f, paint)
                canvas.drawLine(14f, 20f, 14f, 13f, paint)
                canvas.drawLine(18f, 20f, 18f, 6f, paint)
            }
            Kind.TUNE -> {
                canvas.drawLine(4f, 7f, 14f, 7f, paint); canvas.drawLine(18f, 7f, 20f, 7f, paint)
                canvas.drawCircle(16f, 7f, 2f, paint)
                canvas.drawLine(4f, 17f, 8f, 17f, paint); canvas.drawLine(12f, 17f, 20f, 17f, paint)
                canvas.drawCircle(10f, 17f, 2f, paint)
            }
            Kind.GRID -> for ((x, y) in listOf(4f to 4f, 13.5f to 4f, 4f to 13.5f, 13.5f to 13.5f)) {
                rect.set(x, y, x + 6.5f, y + 6.5f)
                canvas.drawRoundRect(rect, 1.5f, 1.5f, paint)
            }
            Kind.COLLAGE -> { // 拼贴: two prints laid over each other, each a little turned
                canvas.save(); canvas.rotate(-9f, 9f, 11f)
                rect.set(3.5f, 5f, 14.5f, 17f); canvas.drawRoundRect(rect, 1.5f, 1.5f, paint)
                canvas.restore()
                canvas.save(); canvas.rotate(7f, 15f, 13f)
                rect.set(9.5f, 7f, 20.5f, 19f); canvas.drawRoundRect(rect, 1.5f, 1.5f, paint)
                canvas.drawLine(11.5f, 15.5f, 18.5f, 15.5f, paint)
                canvas.restore()
            }
            Kind.BOOK -> { // 照片书: a book lying open, its two leaves rising from the spine
                path.moveTo(12f, 7f); path.cubicTo(9.5f, 5.2f, 6f, 5f, 3.5f, 5.8f); path.lineTo(3.5f, 18f); path.cubicTo(6f, 17.2f, 9.5f, 17.4f, 12f, 19f)
                path.cubicTo(14.5f, 17.4f, 18f, 17.2f, 20.5f, 18f); path.lineTo(20.5f, 5.8f); path.cubicTo(18f, 5f, 14.5f, 5.2f, 12f, 7f)
                canvas.drawPath(path, paint); canvas.drawLine(12f, 7f, 12f, 19f, paint)
            }
            Kind.CHEVRON -> { path.moveTo(9f, 6f); path.lineTo(15f, 12f); path.lineTo(9f, 18f); canvas.drawPath(path, paint) }
            Kind.BACK -> { path.moveTo(15f, 6f); path.lineTo(9f, 12f); path.lineTo(15f, 18f); canvas.drawPath(path, paint) }
            Kind.FLIP -> { // front / back camera: two arcs with arrow heads
                rect.set(5f, 5f, 19f, 19f)
                canvas.drawArc(rect, 200f, 140f, false, paint)
                canvas.drawArc(rect, 20f, 140f, false, paint)
                path.moveTo(16.5f, 4.5f); path.lineTo(18.6f, 8.4f); path.lineTo(14.4f, 8.6f)
                path.moveTo(7.5f, 19.5f); path.lineTo(5.4f, 15.6f); path.lineTo(9.6f, 15.4f)
                canvas.drawPath(path, paint)
            }
            Kind.ROTATE -> { // a quarter turn clockwise: an open arc, its arrow at the top, and a frame turning
                rect.set(4.5f, 6f, 17.5f, 19f)
                canvas.drawArc(rect, 160f, 250f, false, paint)
                path.moveTo(14.2f, 3.6f); path.lineTo(17.4f, 6.4f); path.lineTo(13.6f, 8.4f)
                canvas.drawPath(path, paint)
                rect.set(9f, 10.5f, 13f, 14.5f)
                canvas.drawRoundRect(rect, 0.8f, 0.8f, paint)
            }
            Kind.HEART -> {
                path.moveTo(12f, 20f)
                path.cubicTo(8f, 17.5f, 5f, 14.5f, 5f, 10f)
                path.cubicTo(5f, 6.5f, 9.5f, 5.2f, 12f, 7.6f)
                path.cubicTo(14.5f, 5.2f, 19f, 6.5f, 19f, 10f)
                path.cubicTo(19f, 14.5f, 16f, 17.5f, 12f, 20f)
                path.close()
                if (filled) {
                    paint.style = Paint.Style.FILL_AND_STROKE
                    canvas.drawPath(path, paint)
                    paint.style = Paint.Style.STROKE
                } else canvas.drawPath(path, paint)
            }
            Kind.SHARE -> {
                canvas.drawLine(12f, 3f, 12f, 15f, paint)
                path.moveTo(7f, 8f); path.lineTo(12f, 3f); path.lineTo(17f, 8f)
                path.moveTo(5f, 14f); path.lineTo(5f, 20f); path.lineTo(19f, 20f); path.lineTo(19f, 14f)
                canvas.drawPath(path, paint)
            }
            Kind.INFO -> {
                canvas.drawCircle(12f, 12f, 9f, paint)
                canvas.drawLine(12f, 11f, 12f, 17f, paint)
                canvas.drawLine(12f, 7.5f, 12f, 8f, paint)
            }
            Kind.TRASH -> {
                canvas.drawLine(4f, 7f, 20f, 7f, paint)
                path.moveTo(9f, 7f); path.lineTo(9f, 4f); path.lineTo(15f, 4f); path.lineTo(15f, 7f)
                path.moveTo(6f, 7f); path.lineTo(7f, 20f); path.lineTo(17f, 20f); path.lineTo(18f, 7f)
                canvas.drawPath(path, paint)
            }
            Kind.PENCIL -> { // 改名: a pencil lying from the lower left, its tip on the line
                path.moveTo(5f, 19f); path.lineTo(6f, 15f); path.lineTo(16f, 5f); path.lineTo(19f, 8f); path.lineTo(9f, 18f); path.close()
                path.moveTo(14f, 7f); path.lineTo(17f, 10f)
                canvas.drawPath(path, paint)
            }
            Kind.OPEN -> {
                path.moveTo(11f, 5f); path.lineTo(5f, 5f); path.lineTo(5f, 19f); path.lineTo(19f, 19f); path.lineTo(19f, 13f)
                path.moveTo(14f, 4f); path.lineTo(20f, 4f); path.lineTo(20f, 10f)
                canvas.drawPath(path, paint)
                canvas.drawLine(20f, 4f, 11f, 13f, paint)
            }
            Kind.EDIT -> { // three upright sliders, their knobs at different heights
                for ((x, k) in listOf(6f to 9f, 12f to 15.5f, 18f to 7.5f)) {
                    canvas.drawLine(x, 3.5f, x, k - 2.4f, paint)
                    canvas.drawCircle(x, k, 2.4f, paint)
                    canvas.drawLine(x, k + 2.4f, x, 20.5f, paint)
                }
            }
            Kind.CAMERA -> { // a camera body, its hump and lens
                path.moveTo(3f, 8.5f); path.lineTo(3f, 19f); path.lineTo(21f, 19f); path.lineTo(21f, 8.5f)
                path.lineTo(16.5f, 8.5f); path.lineTo(15f, 6f); path.lineTo(9f, 6f); path.lineTo(7.5f, 8.5f); path.close()
                canvas.drawPath(path, paint)
                canvas.drawCircle(12f, 13.5f, 3.4f, paint)
            }
            Kind.GEAR -> { // eight teeth round a ring, a hole in the middle
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val cx = 12f + 7.2f * Math.cos(a).toFloat(); val cy = 12f + 7.2f * Math.sin(a).toFloat()
                    val ex = 12f + 9.4f * Math.cos(a).toFloat(); val ey = 12f + 9.4f * Math.sin(a).toFloat()
                    canvas.drawLine(cx, cy, ex, ey, paint)
                }
                canvas.drawCircle(12f, 12f, 6.4f, paint)
                canvas.drawCircle(12f, 12f, 2.6f, paint)
            }
            Kind.IMPORT -> { // a picture with an arrow coming down into it
                rect.set(3f, 9f, 21f, 21f); canvas.drawRoundRect(rect, 2f, 2f, paint)
                canvas.drawLine(12f, 2.5f, 12f, 13.5f, paint)
                path.moveTo(8.5f, 10f); path.lineTo(12f, 13.5f); path.lineTo(15.5f, 10f)
                canvas.drawPath(path, paint)
            }
            Kind.SHELF -> { // a shelf with three canisters on it
                canvas.drawLine(2.5f, 20f, 21.5f, 20f, paint)
                for (x in listOf(4f, 10f, 16f)) { rect.set(x, 9f, x + 4.5f, 20f); canvas.drawRoundRect(rect, 1.2f, 1.2f, paint); canvas.drawLine(x + 1.5f, 9f, x + 1.5f, 7f, paint) }
            }
            Kind.MIRROR -> { // a dashed axis and a triangle either side of it, one of them solid
                for (y in listOf(3f, 7f, 11f, 15f, 19f)) canvas.drawLine(12f, y, 12f, y + 2f, paint)
                path.moveTo(9.5f, 6f); path.lineTo(9.5f, 18f); path.lineTo(3f, 18f); path.close()
                canvas.drawPath(path, paint)
                path.reset()
                path.moveTo(14.5f, 6f); path.lineTo(14.5f, 18f); path.lineTo(21f, 18f); path.close()
                paint.style = Paint.Style.FILL_AND_STROKE
                canvas.drawPath(path, paint)
                paint.style = Paint.Style.STROKE
            }
            Kind.FRAME -> { // a film frame: border, picture, perforations either side
                rect.set(3f, 3f, 21f, 21f); canvas.drawRoundRect(rect, 1.5f, 1.5f, paint)
                rect.set(7f, 6f, 17f, 18f); canvas.drawRect(rect, paint)
                for (y in listOf(6f, 10f, 14f, 18f)) {
                    canvas.drawLine(4.6f, y, 5.4f, y, paint)
                    canvas.drawLine(18.6f, y, 19.4f, y, paint)
                }
            }
            Kind.LOUPE -> { // a hand lens: the glass, a highlight, the handle
                canvas.drawCircle(10.5f, 10.5f, 6.5f, paint)
                rect.set(6.6f, 6.6f, 14.4f, 14.4f); canvas.drawArc(rect, 200f, 60f, false, paint)
                canvas.drawLine(15.3f, 15.3f, 20f, 20f, paint)
            }
            Kind.CROSS -> { canvas.drawLine(6f, 6f, 18f, 18f, paint); canvas.drawLine(18f, 6f, 6f, 18f, paint) }
            Kind.PLAY -> {
                path.moveTo(8f, 5f); path.lineTo(19f, 12f); path.lineTo(8f, 19f); path.close()
                canvas.drawPath(path, paint)
            }
            Kind.PAUSE -> { canvas.drawLine(9f, 6f, 9f, 18f, paint); canvas.drawLine(15f, 6f, 15f, 18f, paint) }
            Kind.LAMP -> { // a tube light: the tube, its glow, the switch below
                rect.set(4f, 5f, 20f, 9f); canvas.drawRoundRect(rect, 2f, 2f, paint)
                if (filled) for (x in listOf(7f, 12f, 17f)) canvas.drawLine(x, 12f, x, 14f, paint)
                rect.set(9f, 16f, 15f, 20f); canvas.drawRoundRect(rect, 1.5f, 1.5f, paint)
            }
            Kind.LIGHTBOX -> { // a light table with two cut frames on it
                rect.set(3f, 4f, 21f, 17f); canvas.drawRoundRect(rect, 1.5f, 1.5f, paint)
                rect.set(6f, 7f, 11f, 13.5f); canvas.drawRect(rect, paint)
                rect.set(13f, 7.5f, 18f, 14f); canvas.drawRect(rect, paint)
                canvas.drawLine(8f, 20f, 16f, 20f, paint)
            }
            Kind.SPREAD -> for ((x, y) in listOf(4f to 5f, 10.5f to 5f, 17f to 5f, 4f to 13.5f, 10.5f to 13.5f, 17f to 13.5f)) {
                rect.set(x, y, x + 3.5f, y + 5.5f)
                canvas.drawRect(rect, paint)
            }
            Kind.GATHER -> {
                // a little stack in the middle, four arrows coming in to it
                rect.set(9f, 9.5f, 15f, 14.5f); canvas.drawRect(rect, paint)
                for ((sx, sy) in listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)) {
                    val tx = 12f + sx * 4.6f; val ty = 12f + sy * 4.4f   // the tip, near the stack
                    val ox = 12f + sx * 9.5f; val oy = 12f + sy * 9f     // the tail, out at the corner
                    canvas.drawLine(ox, oy, tx, ty, paint)
                    canvas.drawLine(tx, ty, tx + sx * 3f, ty, paint)
                    canvas.drawLine(tx, ty, tx, ty + sy * 3f, paint)
                }
            }
            Kind.CHECK -> {
                if (filled) {
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(12f, 12f, 10f, paint)
                    paint.style = Paint.Style.STROKE
                    val fill = paint.color
                    paint.color = Style.ON_ACCENT // the mark in the text colour for an accent fill
                    path.moveTo(7.5f, 12.5f); path.lineTo(10.5f, 15.5f); path.lineTo(16.5f, 9f)
                    canvas.drawPath(path, paint)
                    paint.color = fill
                } else canvas.drawCircle(12f, 12f, 10f, paint)
            }
            Kind.QR -> {
                // four corner viewfinder brackets + 2x2 QR cells
                path.moveTo(4f, 8f); path.lineTo(4f, 4f); path.lineTo(8f, 4f)
                path.moveTo(16f, 4f); path.lineTo(20f, 4f); path.lineTo(20f, 8f)
                path.moveTo(4f, 16f); path.lineTo(4f, 20f); path.lineTo(8f, 20f)
                path.moveTo(16f, 20f); path.lineTo(20f, 20f); path.lineTo(20f, 16f)
                canvas.drawPath(path, paint)
                rect.set(8f, 8f, 11f, 11f); canvas.drawRect(rect, paint)
                rect.set(13f, 8f, 16f, 11f); canvas.drawRect(rect, paint)
                rect.set(8f, 13f, 11f, 16f); canvas.drawRect(rect, paint)
                canvas.drawLine(14f, 14f, 16f, 14f, paint); canvas.drawLine(16f, 14f, 16f, 16f, paint)
            }
            Kind.PRESET -> {
                rect.set(4f, 8f, 16f, 19f); canvas.drawRoundRect(rect, 2f, 2f, paint)
                path.moveTo(8f, 8f); path.lineTo(8f, 5.5f); path.quadTo(8f, 4.5f, 9.5f, 4.5f)
                path.lineTo(19f, 4.5f); path.quadTo(20f, 4.5f, 20f, 6f); path.lineTo(20f, 15f)
                path.quadTo(20f, 16f, 18.5f, 16f); path.lineTo(16f, 16f)
                canvas.drawPath(path, paint)
                canvas.drawLine(10f, 11.5f, 10f, 15.5f, paint); canvas.drawLine(8f, 13.5f, 12f, 13.5f, paint)
            }
            Kind.APERTURE -> {
                canvas.drawCircle(12f, 12f, 9f, paint)
                for (i in 0 until 6) {
                    val a = Math.toRadians(i * 60.0)
                    val b = Math.toRadians(i * 60.0 + 72.0)
                    canvas.drawLine(12f + 3.2f * Math.cos(a).toFloat(), 12f + 3.2f * Math.sin(a).toFloat(),
                        12f + 8.6f * Math.cos(b).toFloat(), 12f + 8.6f * Math.sin(b).toFloat(), paint)
                }
            }
            Kind.BOOKS -> {
                rect.set(4f, 6f, 8f, 19f); canvas.drawRoundRect(rect, 0.8f, 0.8f, paint)
                rect.set(9.5f, 4.5f, 13.5f, 19f); canvas.drawRoundRect(rect, 0.8f, 0.8f, paint)
                canvas.save(); canvas.rotate(-12f, 17f, 12f)
                rect.set(15.2f, 6.5f, 19.2f, 19f); canvas.drawRoundRect(rect, 0.8f, 0.8f, paint)
                canvas.restore()
            }
            Kind.ROTATE3D -> {
                rect.set(3.5f, 8f, 20.5f, 16f); canvas.drawArc(rect, -25f, 230f, false, paint)
                path.moveTo(15f, 16.5f); path.lineTo(18.5f, 15.2f); path.lineTo(16.8f, 12.2f)
                canvas.drawPath(path, paint)
                rect.set(9f, 5f, 15f, 12.5f); canvas.drawRoundRect(rect, 1.2f, 1.2f, paint)
            }
            Kind.WAVEFORM -> {
                path.moveTo(3f, 13f); path.lineTo(6.5f, 13f); path.lineTo(9f, 6.5f)
                path.lineTo(12.5f, 17.5f); path.lineTo(15.5f, 10f); path.lineTo(17.5f, 13f); path.lineTo(21f, 13f)
                canvas.drawPath(path, paint)
            }
            Kind.MOON -> {
                path.moveTo(16.5f, 14.5f)
                path.cubicTo(12f, 15.5f, 8.5f, 12f, 9.5f, 7.5f)
                path.cubicTo(10f, 5.5f, 11.2f, 4.3f, 12.4f, 3.8f)
                path.cubicTo(7.4f, 4.2f, 4f, 8.2f, 4.4f, 13.2f)
                path.cubicTo(4.8f, 17.8f, 8.8f, 20.8f, 13.8f, 20.2f)
                path.cubicTo(16.5f, 19.8f, 18.6f, 18.2f, 19.8f, 16f)
                path.cubicTo(18.7f, 15.2f, 17.7f, 14.2f, 16.5f, 14.5f)
                path.close()
                canvas.drawPath(path, paint)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
