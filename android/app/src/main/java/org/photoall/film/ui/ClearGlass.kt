package org.photoall.film.ui

import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * Clear liquid glass of our own, over what a view draws (its content passing under a pane):
 * nothing frosts it or tints it, it is only bent at the rim. A point a share x of the bevel in
 * from the rim shows what lies bend * (1 - sqrt((2 - x) * x)) further in (a round bevel, the way
 * Glisse's optics read it, see [Style.Lens]), the colours a little apart there.
 *
 * The view records what it draws once ([record]), draws it outside the pane, then the pane
 * ([pane]) with that drawing bent inside it. Android 13+ on a hardware canvas ([able]).
 */
@RequiresApi(33)
class ClearGlass {
    private var under = RenderNode("under the glass")
    private val glass = RenderNode("the glass")
    private val shader = RuntimeShader(SKSL)
    private val path = android.graphics.Path()
    private val fadePaint = android.graphics.Paint().apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
    }

    /** The canvas [c] can hold it. */
    fun able(c: Canvas) = c.isHardwareAccelerated

    /** Starts recording what is under the glass, [w] by [h]: draw it on the canvas given, then [end]. */
    fun record(w: Int, h: Int): Canvas {
        // a new node each time: the overscroll's stretch is set on the node it is drawn into, and
        // only a view's own is cleared before each drawing (clearing it is hidden API); kept, the
        // page stayed stretched once pulled past its end
        under = RenderNode("under the glass")
        under.setPosition(0, 0, w, h)
        return under.beginRecording(w, h)
    }

    fun end() = under.endRecording()

    /**
     * Draws the recording on [c]: as it is outside [pane] (rounded [radius]), bent inside it.
     * [bevel]: how far in from the rim it bends; [bend]: how far the rim reads in; [split]: the
     * colours apart at the rim (a share of the bend); [dim]: what shows through, darkened to
     * this (1: as it is). Beside the pane what goes up fades out, from [fade] under the pane to
     * nothing at its middle: it passes only through the glass, never round its ends, and with no
     * line cut across it (a card's round corners met a straight cut there).
     */
    fun draw(c: Canvas, pane: RectF, radius: Float, bevel: Float, bend: Float, split: Float = 0.06f,
             dim: Float = 1f, fade: Float = 0f) {
        val r = minOf(radius, pane.height() / 2f, pane.width() / 2f)
        path.rewind()
        path.addRoundRect(pane, r, r, android.graphics.Path.Direction.CW)
        val w = under.width.toFloat(); val h = under.height.toFloat()
        val clear = pane.bottom + fade
        // below the fade: as it is
        var save = c.save()
        c.clipRect(0f, clear, w, h)
        c.drawRenderNode(under)
        c.restoreToCount(save)
        // the pane's row and the fade under it: beside the glass, fading out going up
        save = c.saveLayer(0f, 0f, w, clear, null)
        c.clipOutPath(path)
        c.drawRenderNode(under)
        fadePaint.shader = android.graphics.LinearGradient(0f, pane.centerY(), 0f, clear,
            0x00000000, 0xff000000.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, clear, fadePaint)
        c.restoreToCount(save)

        // the glass holds what it bends from (a margin past the pane: the rim reads inward only,
        // but the colours' split reaches a little further)
        val m = (bend * (1f + split)).toInt() + 2
        val l = pane.left.toInt() - m; val t = pane.top.toInt() - m
        glass.setPosition(l, t, pane.right.toInt() + m, pane.bottom.toInt() + m)
        shader.setFloatUniform("box", pane.left - l, pane.top - t, pane.right - l, pane.bottom - t)
        shader.setFloatUniform("radius", r)
        shader.setFloatUniform("bevel", bevel)
        shader.setFloatUniform("bend", bend)
        shader.setFloatUniform("split", split)
        shader.setFloatUniform("dim", dim)
        glass.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
        val rc = glass.beginRecording()
        rc.translate(-l.toFloat(), -t.toFloat())
        rc.drawRenderNode(under)
        glass.endRecording()
        c.drawRenderNode(glass)
    }

    /** The recording as it is (the panes then go over it, [pane]). */
    fun plain(c: Canvas) = c.drawRenderNode(under)

    /** One pane over the recording drawn by [plain]: the recording bent inside it, nothing outside. */
    fun pane(c: Canvas, pane: RectF, radius: Float, bevel: Float, bend: Float, split: Float = 0.06f, alpha: Float = 1f) {
        val r = minOf(radius, pane.height() / 2f, pane.width() / 2f)
        val m = (bend * (1f + split)).toInt() + 2
        val l = pane.left.toInt() - m; val t = pane.top.toInt() - m
        val node = RenderNode("a pane")
        node.setPosition(l, t, pane.right.toInt() + m, pane.bottom.toInt() + m)
        val sh = RuntimeShader(SKSL)
        sh.setFloatUniform("box", pane.left - l, pane.top - t, pane.right - l, pane.bottom - t)
        sh.setFloatUniform("radius", r)
        sh.setFloatUniform("bevel", bevel)
        sh.setFloatUniform("bend", bend)
        sh.setFloatUniform("split", split)
        sh.setFloatUniform("dim", 1f)
        node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(sh, "content"))
        node.setAlpha(alpha) // a pane fading out takes its glass with it
        val rc = node.beginRecording()
        rc.translate(-l.toFloat(), -t.toFloat())
        rc.drawRenderNode(under)
        node.endRecording()
        val save = c.save()
        path.rewind()
        path.addRoundRect(pane, r, r, android.graphics.Path.Direction.CW)
        c.clipPath(path)
        c.drawRenderNode(node)
        c.restoreToCount(save)
    }

    companion object {
        val able get() = Build.VERSION.SDK_INT >= 33

        private const val SKSL = """
uniform shader content;
uniform float4 box;
uniform float radius;
uniform float bevel;
uniform float bend;
uniform float split;
uniform float dim;

float edge(float2 p, float2 c, float2 hs, float r) {
    float2 q = abs(p - c) - hs + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 p) {
    float2 c = (box.xy + box.zw) * 0.5;
    float2 hs = (box.zw - box.xy) * 0.5;
    float d = edge(p, c, hs, radius);
    if (d > 0.0) return half4(0.0);
    // outward, across the rim
    float2 g = float2(edge(p + float2(1.0, 0.0), c, hs, radius) - edge(p - float2(1.0, 0.0), c, hs, radius),
                      edge(p + float2(0.0, 1.0), c, hs, radius) - edge(p - float2(0.0, 1.0), c, hs, radius));
    float gl = length(g);
    g = gl > 0.0001 ? g / gl : float2(0.0);
    float x = clamp(-d / bevel, 0.0, 1.0);
    float k = 1.0 - sqrt(max(0.0, (2.0 - x) * x));
    float2 off = -g * bend * k;
    half4 mid = content.eval(p + off);
    half r = content.eval(p + off * (1.0 + split)).r;
    half b = content.eval(p + off * (1.0 - split)).b;
    // the rim's own light: a faint lift where it bends most
    half lift = half(0.06 * k);
    half3 col = half3(r, mid.g, b) * half(dim) + lift * mid.a;
    return half4(min(col, half3(mid.a)), mid.a);
}
"""
    }
}
