package org.photoall.film.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Outline
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.LruCache
import android.util.Size
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.photoall.film.ui.Haptics
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Mobile-first borderless swipeable natural-aspect Accordion Gallery with real-time lazy loading
 * and bounded LRU bitmap cache for the entire developed photo library:
 * - Zero outer box/border; each photo renders at its true EXIF-oriented aspect ratio (no forced 3:4).
 * - Loads ALL developed photos as lightweight metadata; decodes visible + nearby sliding-window
 *   thumbnails asynchronously on a 2-thread pool, skipping stale queued items during fast flings.
 * - Strict bounded [LruCache] (8–20 MB cap based on heap) prevents OOM even with thousands of photos;
 *   automatically evicts distant thumbnails and supports [trimCache] / [release].
 * - Smooth 1:1 horizontal thumb drag, inertia fling, critically damped spring snap, infinite loop
 *   when 3+ photos exist, ±8° 3D tilt, grayscale/dim off-center transition, and film name only below.
 */
class AccordionGalleryView(context: Context) : LinearLayout(context) {

    data class Item(
        val id: String,
        val uri: Uri,
        val filmName: String,
        val initialAspect: Float,
        val photoIndex: Int,
    )

    var galleryHeightDp: Float = 224f
    var gapDp: Float = 10f
    var radiusDp: Float = 16f
    var parallax: Float = 0.5f
    var tiltDeg: Float = 8f
    var grayscale: Boolean = true
    var overlayColor: Int = 0xff060010.toInt()

    var onOpenItem: ((Int, Item) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).roundToInt()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val decodePool = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "home-gallery-decode").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private val cacheKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 10L).toInt().coerceIn(8 * 1024, 20 * 1024)
    private val bitmapCache = object : LruCache<String, Bitmap>(cacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.allocationByteCount / 1024).coerceAtLeast(1)
    }
    private val aspectCache = ConcurrentHashMap<String, Float>()
    private val inFlight = Collections.synchronizedSet(HashSet<String>())
    private val generation = AtomicInteger(0)
    @Volatile private var released = false

    private val track: TrackView
    private val filmLabelTv: TextView
    private var currentFilmText: String = ""

    private data class HitBox(val vIdx: Int, val itemIdx: Int, val left: Int, val right: Int)

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(Color.TRANSPARENT)

        track = TrackView(context)
        filmLabelTv = TextView(context).apply {
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(0xfff4f2ec.toInt())
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(4f * d, 0f, 1f * d, 0x66000000)
        }

        addView(track, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(filmLabelTv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
        })
    }

    fun setLabelStyle(textColor: Int, shadowColor: Int = 0) {
        filmLabelTv.setTextColor(textColor)
        if (shadowColor == 0) filmLabelTv.setShadowLayer(0f, 0f, 0f, 0)
        else filmLabelTv.setShadowLayer(4f * d, 0f, 1f * d, shadowColor)
    }

    internal fun labelReservePx() = maxOf(dp(28f), filmLabelTv.measuredHeight + dp(8f))

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // A ScrollView first measures its content unbounded. Honour the same cap both
        // there and on the bounded pass: a fixed 128dp minimum cropped short strips.
        val requested = dp(galleryHeightDp)
        val bounded = MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED
        val available = if (bounded) MeasureSpec.getSize(heightMeasureSpec) - labelReservePx() else requested
        (track.layoutParams as LayoutParams).apply {
            height = available.coerceIn(1, requested)
            weight = 0f
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun setItems(next: List<Item>) {
        generation.incrementAndGet()
        inFlight.clear()
        track.setItems(next)
        val first = next.firstOrNull()?.filmName.orEmpty()
        updateFilmLabel(first, animate = false)
    }

    fun trimCache() {
        bitmapCache.evictAll()
    }

    fun release() {
        if (released) return
        released = true
        generation.incrementAndGet()
        inFlight.clear()
        track.stopLoop()
        track.clearSlots()
        bitmapCache.evictAll()
        decodePool.shutdownNow()
    }

    private fun updateFilmLabel(name: String, animate: Boolean) {
        if (name == currentFilmText) return
        currentFilmText = name
        filmLabelTv.animate().cancel()
        if (!animate) {
            filmLabelTv.text = name
            filmLabelTv.alpha = 1f
            filmLabelTv.translationY = 0f
            return
        }
        filmLabelTv.alpha = 0f
        filmLabelTv.translationY = dp(4f).toFloat()
        filmLabelTv.text = name
        filmLabelTv.animate().alpha(1f).translationY(0f).setDuration(190L).start()
    }

    private fun decodeThumb(uri: Uri): Bitmap? = runCatching {
        val src = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            val longEdge = max(info.size.width, info.size.height).coerceAtLeast(1)
            val s = min(1f, 640f / longEdge)
            decoder.setTargetSize(
                max(1, (info.size.width * s).roundToInt()),
                max(1, (info.size.height * s).roundToInt()),
            )
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }.getOrNull() ?: runCatching {
        context.contentResolver.loadThumbnail(uri, Size(640, 640), null)
    }.getOrNull()

    // ---- Borderless Infinite Swipeable Natural-Aspect Accordion Track ------------------------

    private inner class TrackView(context: Context) : ViewGroup(context) {
        private val poolSize = 7 // covers visible offsets around centered card
        private val slots = ArrayList<CardSlot>(poolSize)

        private var items: List<Item> = emptyList()
        private var naturalWidths: FloatArray = FloatArray(0)
        private var aspects: FloatArray = FloatArray(0)

        // Continuous index-space physics (`0f` = photo 0 centered, unrestricted when N >= 3)
        @Volatile private var pos = 0f
        private var vel = 0f
        private var goal = 0f
        private var lastActiveItemIdx = -1
        private var lastPrefetchCenter = Int.MIN_VALUE

        // Touch tracking
        private var pointerDown = false
        private var pointerId = -1
        private var dragging = false
        private var startX = 0f
        private var startY = 0f
        private var lastX = 0f
        private var startPos = 0f
        private val samples = ArrayDeque<Pair<Float, Long>>() // (pos, timeMs)

        private val hitBoxes = ArrayList<HitBox>(poolSize)

        // Vsync animation loop (sleeps at 0% CPU when resting)
        private var animating = false
        private var lastFrameMs = 0L
        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                animating = false
                stepPhysics()
            }
        }

        private inner class CardSlot(context: Context) {
            val media = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val dimView = View(context).apply {
                setBackgroundColor(overlayColor)
                alpha = 0f
            }
            val root = FrameLayout(context).apply {
                setBackgroundColor(0x26ffffff)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, radiusDp * d)
                    }
                }
                cameraDistance = 1200f * d
                addView(media, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
                addView(dimView, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            val cm = ColorMatrix()
            var boundItemIdx = -1
            var boundItemId: String? = null
            var hasBitmap = false
        }

        init {
            clipChildren = false
            clipToPadding = false
            repeat(poolSize) {
                val s = CardSlot(context)
                s.root.visibility = View.GONE
                addView(s.root)
                slots += s
            }
        }

        fun clearSlots() {
            for (s in slots) {
                s.boundItemIdx = -1
                s.boundItemId = null
                s.hasBitmap = false
                s.media.animate().cancel()
                s.media.setImageDrawable(null)
                s.root.visibility = View.GONE
            }
        }

        fun setItems(next: List<Item>) {
            stopLoop()
            items = next
            pos = 0f
            vel = 0f
            goal = 0f
            lastActiveItemIdx = if (next.isNotEmpty()) 0 else -1
            lastPrefetchCenter = Int.MIN_VALUE
            aspects = FloatArray(next.size) { i ->
                val it = next[i]
                (aspectCache[it.id] ?: it.initialAspect).coerceIn(0.58f, 1.82f)
            }
            clearSlots()
            recomputeNaturalWidths(width, height)
            if (width > 0 && height > 0) {
                layoutCards(width, height)
            } else {
                requestLayout()
            }
        }

        fun stopLoop() {
            if (animating) {
                Choreographer.getInstance().removeFrameCallback(frameCallback)
                animating = false
            }
        }

        private fun wake() {
            if (animating || !isAttachedToWindow) return
            animating = true
            lastFrameMs = SystemClock.uptimeMillis()
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }

        private fun canLoop() = items.size >= 3

        private fun wrapIndex(vIdx: Int): Int {
            val n = items.size
            if (n <= 0) return 0
            return ((vIdx % n) + n) % n
        }

        private fun recomputeNaturalWidths(w: Int, h: Int) {
            if (items.isEmpty() || w <= 0 || h <= 0) {
                naturalWidths = FloatArray(0)
                return
            }
            val minW = h * 0.60f
            val maxW = w * 0.86f
            naturalWidths = FloatArray(items.size) { i ->
                (h * aspects[i]).coerceIn(minW, maxW)
            }
        }

        private fun isItemNearWindow(itemIdx: Int): Boolean {
            val n = items.size
            if (n == 0) return false
            if (n <= 10) return true
            val center = round(pos).toInt()
            val cur = wrapIndex(center)
            var diff = abs(itemIdx - cur)
            if (canLoop()) diff = min(diff, n - diff)
            return diff <= 6
        }

        private fun requestDecode(item: Item, itemIdx: Int) {
            if (released) return
            if (bitmapCache.get(item.id) != null) return
            if (!inFlight.add(item.id)) return
            val gen = generation.get()
            runCatching {
                decodePool.execute {
                    try {
                        if (released || gen != generation.get() || !isItemNearWindow(itemIdx)) return@execute
                        val bmp = decodeThumb(item.uri) ?: return@execute
                        if (released || gen != generation.get()) return@execute
                        bitmapCache.put(item.id, bmp)
                        val trueAspect = (bmp.width.toFloat() / max(1, bmp.height)).coerceIn(0.58f, 1.82f)
                        aspectCache[item.id] = trueAspect
                        mainHandler.post {
                            if (released || gen != generation.get()) return@post
                            onDecodedOnMain(item.id, itemIdx, bmp, trueAspect)
                        }
                    } finally {
                        inFlight.remove(item.id)
                    }
                }
            }.onFailure {
                inFlight.remove(item.id)
            }
        }

        private fun onDecodedOnMain(id: String, itemIdx: Int, bmp: Bitmap, trueAspect: Float) {
            var aspectChanged = false
            if (itemIdx in aspects.indices && abs(aspects[itemIdx] - trueAspect) > 0.02f) {
                aspects[itemIdx] = trueAspect
                if (width > 0 && height > 0 && itemIdx in naturalWidths.indices) {
                    naturalWidths[itemIdx] = (height * trueAspect).coerceIn(height * 0.60f, width * 0.86f)
                    aspectChanged = true
                }
            }
            for (s in slots) {
                if (s.boundItemId == id && s.root.visibility == View.VISIBLE) {
                    s.media.animate().cancel()
                    s.media.setImageBitmap(bmp)
                    if (!s.hasBitmap) {
                        s.hasBitmap = true
                        s.media.alpha = 0f
                        s.media.animate().alpha(1f).setDuration(150L).start()
                    } else {
                        s.media.alpha = 1f
                    }
                }
            }
            if (aspectChanged && width > 0 && height > 0) {
                layoutCards(width, height)
            }
        }

        private fun prefetchWindow(centerV: Int) {
            val n = items.size
            if (n == 0 || centerV == lastPrefetchCenter) return
            lastPrefetchCenter = centerV
            val loop = canLoop()
            val offsets = intArrayOf(0, 1, -1, 2, -2, 3, -3, 4, -4)
            for (off in offsets) {
                val v = centerV + off
                if (!loop && (v < 0 || v >= n)) continue
                val idx = wrapIndex(v)
                val it = items[idx]
                if (bitmapCache.get(it.id) == null) {
                    requestDecode(it, idx)
                }
            }
        }

        private fun cardWidthFor(vIdx: Int): Float {
            val idx = wrapIndex(vIdx)
            val fullW = naturalWidths.getOrElse(idx) { height * 0.75f }
            if (items.size <= 1) return fullW
            val dist = abs(vIdx - pos)
            val focus = (1f - dist).coerceIn(0f, 1f)
            val eased = 1f - (1f - focus).pow(3)
            return fullW * (0.70f + 0.30f * eased)
        }

        private fun localStepPx(): Float {
            if (naturalWidths.isEmpty()) return max(120f * d, width * 0.5f)
            val i0 = floor(pos).toInt()
            val w0 = cardWidthFor(i0)
            val w1 = cardWidthFor(i0 + 1)
            return max(60f * d, (w0 + w1) * 0.5f + gapDp * d)
        }

        private fun stepPhysics() {
            if (items.isEmpty() || width <= 0 || height <= 0) return
            val now = SystemClock.uptimeMillis()
            val dt = min(0.05f, max(0.001f, (now - lastFrameMs) / 1000f))
            lastFrameMs = now

            var keepGoing = false
            if (!dragging) {
                val stiffness = 74f
                val damping = 2f * sqrt(stiffness)
                val subSteps = max(1, kotlin.math.ceil((dt / (1f / 240f)).toDouble()).toInt())
                val h = dt / subSteps
                for (s in 0 until subSteps) {
                    val acc = stiffness * (goal - pos) - damping * vel
                    vel += acc * h
                    pos += vel * h
                }
                if (abs(goal - pos) < 0.0015f && abs(vel) < 0.008f) {
                    pos = goal
                    vel = 0f
                } else {
                    keepGoing = true
                }
            } else {
                keepGoing = true
            }

            if (canLoop() && abs(pos) > items.size * 100f) {
                val shift = round(pos / items.size) * items.size
                pos -= shift
                goal -= shift
                startPos -= shift
                lastPrefetchCenter = Int.MIN_VALUE
            }

            layoutCards(width, height)

            val nearestV = round(pos).toInt()
            val activeIdx = if (canLoop()) wrapIndex(nearestV) else nearestV.coerceIn(0, items.lastIndex)
            if (activeIdx != lastActiveItemIdx) {
                lastActiveItemIdx = activeIdx
                items.getOrNull(activeIdx)?.let { updateFilmLabel(it.filmName, animate = true) }
            }

            if (keepGoing) wake()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(w, h)
            if (w > 0 && h > 0) recomputeNaturalWidths(w, h)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) {
                recomputeNaturalWidths(w, h)
                layoutCards(w, h)
            }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l
            val h = b - t
            if (w > 0 && h > 0) {
                if (naturalWidths.size != items.size) recomputeNaturalWidths(w, h)
                layoutCards(w, h)
            }
        }

        private fun layoutCards(totalW: Int, totalH: Int) {
            hitBoxes.clear()
            if (items.isEmpty() || naturalWidths.size != items.size || totalW <= 0 || totalH <= 0) {
                for (s in slots) s.root.visibility = View.GONE
                return
            }

            val n = items.size
            val gapPx = gapDp * d
            val loop = canLoop()

            prefetchWindow(round(pos).toInt())

            if (n == 1) {
                val slot = slots[0]
                val item = items[0]
                val cw = naturalWidths[0].roundToInt().coerceAtLeast(1)
                val left = (totalW - cw) / 2
                bindAndPlaceSlot(slot, 0, item, cw, naturalWidths[0].roundToInt(), left, totalH, 0f)
                hitBoxes += HitBox(0, 0, left, left + cw)
                for (k in 1 until poolSize) slots[k].root.visibility = View.GONE
                return
            }

            val i0 = floor(pos).toInt()
            val frac = pos - i0
            val minV = i0 - 2
            val maxV = i0 + 3
            val countV = maxV - minV + 1
            val widths = FloatArray(countV) { k -> cardWidthFor(minV + k) }
            val centers = FloatArray(countV)

            val idx0 = i0 - minV
            val idx1 = idx0 + 1
            val span01 = (widths[idx0] + widths[idx1]) * 0.5f + gapPx
            centers[idx0] = totalW * 0.5f - frac * span01
            centers[idx1] = centers[idx0] + span01
            for (k in idx0 - 1 downTo 0) {
                centers[k] = centers[k + 1] - (widths[k] + widths[k + 1]) * 0.5f - gapPx
            }
            for (k in idx1 + 1 until countV) {
                centers[k] = centers[k - 1] + (widths[k - 1] + widths[k]) * 0.5f + gapPx
            }

            var used = 0
            for (k in 0 until countV) {
                val vIdx = minV + k
                if (!loop && (vIdx < 0 || vIdx >= n)) continue
                val cw = widths[k].roundToInt().coerceAtLeast(1)
                val cx = centers[k]
                val left = (cx - cw * 0.5f).roundToInt()
                val right = left + cw
                if (right < -dp(24f) || left > totalW + dp(24f)) continue
                if (used >= poolSize) break

                val itemIdx = wrapIndex(vIdx)
                val item = items[itemIdx]
                val fullW = naturalWidths[itemIdx].roundToInt().coerceAtLeast(1)
                val delta = vIdx - pos

                bindAndPlaceSlot(slots[used], itemIdx, item, cw, fullW, left, totalH, delta)
                hitBoxes += HitBox(vIdx, itemIdx, left, right)
                used++
            }
            for (k in used until poolSize) {
                slots[k].root.visibility = View.GONE
            }
        }

        private fun bindAndPlaceSlot(
            slot: CardSlot,
            itemIdx: Int,
            item: Item,
            cw: Int,
            fullW: Int,
            left: Int,
            totalH: Int,
            delta: Float,
        ) {
            val cached = bitmapCache.get(item.id)
            if (slot.boundItemId != item.id) {
                slot.boundItemIdx = itemIdx
                slot.boundItemId = item.id
                slot.root.contentDescription = item.filmName
                slot.media.animate().cancel()
                if (cached != null) {
                    slot.media.setImageBitmap(cached)
                    slot.media.alpha = 1f
                    slot.hasBitmap = true
                } else {
                    slot.media.setImageDrawable(null)
                    slot.media.alpha = 0f
                    slot.hasBitmap = false
                    requestDecode(item, itemIdx)
                }
            } else if (!slot.hasBitmap && cached != null) {
                slot.media.animate().cancel()
                slot.media.setImageBitmap(cached)
                slot.media.alpha = 1f
                slot.hasBitmap = true
            } else if (!slot.hasBitmap) {
                requestDecode(item, itemIdx)
            }

            if (slot.root.visibility != View.VISIBLE) slot.root.visibility = View.VISIBLE

            val dist = abs(delta).coerceIn(0f, 1.5f)
            val focus = (1f - dist).coerceIn(0f, 1f)
            val eased = 1f - (1f - focus).pow(3)

            slot.root.rotationY = if (dist < 0.002f) 0f else -sign(delta) * (1f - eased) * tiltDeg

            val drift = (-delta).coerceIn(-1.5f, 1.5f)
            slot.media.translationX = drift * parallax * fullW * 0.06f

            val gray = if (grayscale) (1f - eased) else 0f
            val sat = (1f - gray).coerceIn(0f, 1f)
            if (sat >= 0.995f) {
                if (slot.media.colorFilter != null) slot.media.colorFilter = null
            } else {
                slot.cm.setSaturation(sat)
                slot.media.colorFilter = ColorMatrixColorFilter(slot.cm)
            }
            slot.dimView.alpha = (1f - eased) * 0.34f

            slot.root.measure(
                MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(totalH, MeasureSpec.EXACTLY),
            )
            slot.root.layout(left, 0, left + cw, totalH)

            val mLeft = (cw - fullW) / 2
            slot.media.measure(
                MeasureSpec.makeMeasureSpec(fullW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(totalH, MeasureSpec.EXACTLY),
            )
            slot.media.layout(mLeft, 0, mLeft + fullW, totalH)
        }

        // ---- Mobile Touch Gestures (ScrollView-safe horizontal swipe + fling + tap) ----------

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (items.isEmpty()) return super.onTouchEvent(ev)
            val now = SystemClock.uptimeMillis()

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pointerDown = true
                    pointerId = ev.getPointerId(0)
                    dragging = false
                    startX = ev.x
                    startY = ev.y
                    lastX = ev.x
                    startPos = pos
                    vel = 0f
                    goal = pos
                    samples.clear()
                    samples.addLast(pos to now)
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!pointerDown) return false
                    val pIdx = ev.findPointerIndex(pointerId)
                    if (pIdx < 0) return false
                    val mx = ev.getX(pIdx)
                    val my = ev.getY(pIdx)
                    val dx = mx - startX
                    val dy = my - startY
                    val slop = 8f * d

                    if (!dragging) {
                        if (abs(dy) > slop && abs(dy) > abs(dx)) {
                            pointerDown = false
                            parent?.requestDisallowInterceptTouchEvent(false)
                            goal = snapGoal(pos)
                            wake()
                            return false
                        }
                        if (abs(dx) > slop && items.size > 1) {
                            dragging = true
                            lastX = mx
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }

                    if (dragging) {
                        val stepDx = mx - lastX
                        lastX = mx
                        val dPos = -stepDx / localStepPx()
                        var nextPos = pos + dPos
                        if (!canLoop()) {
                            val maxIdx = (items.size - 1).toFloat()
                            if (nextPos < 0f) nextPos *= 0.35f
                            else if (nextPos > maxIdx) nextPos = maxIdx + (nextPos - maxIdx) * 0.35f
                        }
                        pos = nextPos
                        goal = nextPos
                        samples.addLast(pos to now)
                        while (samples.size > 2 && now - samples.first().second > 110L) {
                            samples.removeFirst()
                        }
                        layoutCards(width, height)
                        val activeIdx = if (canLoop()) wrapIndex(round(pos).toInt())
                        else round(pos).toInt().coerceIn(0, items.lastIndex)
                        if (activeIdx != lastActiveItemIdx) {
                            lastActiveItemIdx = activeIdx
                            items.getOrNull(activeIdx)?.let { updateFilmLabel(it.filmName, animate = true) }
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (!pointerDown) return false
                    pointerDown = false
                    if (dragging) {
                        dragging = false
                        val first = samples.firstOrNull()
                        val last = samples.lastOrNull()
                        var velIdx = 0f
                        if (first != null && last != null && last.second > first.second && now - last.second < 80L) {
                            velIdx = (last.first - first.first) / ((last.second - first.second) / 1000f)
                        }
                        vel = velIdx.coerceIn(-16f, 16f)
                        var landing = round(pos + vel * 0.24f)
                        if (abs(vel) > 1.4f && landing == round(pos)) {
                            landing += if (vel > 0f) 1f else -1f
                        }
                        goal = snapGoal(landing)
                        wake()
                        return true
                    }

                    val tapX = ev.x.roundToInt()
                    val hit = hitBoxes.firstOrNull { tapX in it.left..it.right }
                    if (hit != null) {
                        val currentCenter = round(pos).toInt()
                        if (hit.vIdx == currentCenter && abs(pos - currentCenter) < 0.22f) {
                            Haptics.confirm(this)
                            items.getOrNull(hit.itemIdx)?.let { onOpenItem?.invoke(hit.itemIdx, it) }
                        } else {
                            Haptics.tick(this)
                            goal = snapGoal(hit.vIdx.toFloat())
                            wake()
                        }
                    } else {
                        goal = snapGoal(pos)
                        wake()
                    }
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    pointerDown = false
                    dragging = false
                    goal = snapGoal(pos)
                    wake()
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        private fun snapGoal(raw: Float): Float {
            val snapped = round(raw)
            return if (canLoop()) snapped else snapped.coerceIn(0f, (items.size - 1).coerceAtLeast(0).toFloat())
        }

        override fun onDetachedFromWindow() {
            stopLoop()
            super.onDetachedFromWindow()
        }
    }
}
