package org.photoall.film.home

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import org.photoall.film.archive.ArchiveGlass
import org.photoall.film.archive.ArchiveTools
import org.photoall.film.camera.CameraActivity
import org.photoall.film.gallery.GalleryActivity
import org.photoall.film.gallery.LightboxActivity
import org.photoall.film.settings.Recipe
import org.photoall.film.settings.Settings
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import kotlin.math.roundToInt

/** Tool launchers, connected liquid-pill camera morph transition, and system shortcuts. */
internal fun HomeActivity.openDualCompare() {
    ArchiveTools.showDualCompare(this, ::pickAlbumPhoto) { dossier, paper ->
        Recipe.clearFrom(this)
        Recipe.clearBlindBox(this)
        val msg = ArchiveGlass.loadDossierIntoCamera(store, dossier)
        ArchiveTools.applyComparePaper(store, paper)
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        refreshState()
        main.postDelayed({
            if (!isDestroyed) open(CameraActivity::class.java)
        }, 260L)
    }
}

internal fun HomeActivity.openFilmRoulette() {
    ArchiveTools.showFilmRoulette(
        this,
        onAcceptAndShoot = { combo, _ ->
            Recipe.saveBlindBoxSnapshot(this, store)
            ArchiveGlass.loadDossierIntoCamera(store, combo.dossier)
            store[Settings.PRINT_ON] = if (combo.printOn) 1f else 0f
            if (combo.printOn) store["paper"] = combo.paperIndex.toFloat()
            store[Settings.FORMAT] = combo.formatIndex.toFloat()
            store[Settings.PUSH] = combo.push
            store["stage diffusion"] = combo.diffusion.toFloat()
            Recipe.setBlindBox(this, "${combo.dossier.displayName} · ${combo.paperName} · ${combo.formatName}", 4)
            Toast.makeText(this, "已装入盲盒（临时生效，可在取景框左下角保存预设）", Toast.LENGTH_SHORT).show()
            refreshState()
            main.postDelayed({
                if (!isDestroyed) {
                    org.photoall.film.ui.PageMotion.startCamera(this, Intent(this, CameraActivity::class.java).apply {
                        putExtra(CameraActivity.EXTRA_FROM_BLIND_BOX, true)
                        putExtra(CameraActivity.EXTRA_BLIND_BOX_TITLE, "盲盒 · ${combo.dossier.displayName}")
                    })
                }
            }, 260L)
        },
        onOpenLightbox = { open(LightboxActivity::class.java) },
    )
}

internal fun HomeActivity.openFrameStudio() {
    val latest = latestPhotoUri
    if (latest != null) {
        org.photoall.film.ui.PageMotion.start(this, studio.photoall.platform.Workspace.intent(this, "frame", latest, null, false))
    } else {
        pickForFrame.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
}

internal fun HomeActivity.openStudioTool(mode: String) {
    org.photoall.film.ui.PageMotion.startStudio(
        this,
        studio.photoall.platform.Workspace.intent(this, mode, null, null, false)
            .putExtra(studio.photoall.platform.Workspace.TOOL_ENTRY, true),
    )
}

internal fun HomeActivity.launchCameraFromCta() {
    if (launchingCamera) return
    launchingCamera = true
    val cta = heroCtaGlass
    val veil = cameraMorphVeil
    if (cta == null || veil == null || pagerHost.width <= 0 || pagerHost.height <= 0) {
        launchingCamera = false
        openCameraSmooth()
        return
    }
    Haptics.confirm(cta)
    val alreadyMerged = cta.isDropletMerged
    cta.mergeDroplet()
    cta.pulse()
    val mergeWaitMs = if (alreadyMerged) 110L else 245L
    main.postDelayed({
        if (isDestroyed || !launchingCamera) return@postDelayed
        cta.stopAnimation()
        techTitle?.onHostPause()

        val hostLoc = IntArray(2)
        val ctaLoc = IntArray(2)
        pagerHost.getLocationInWindow(hostLoc)
        cta.getLocationInWindow(ctaLoc)
        val l = (ctaLoc[0] - hostLoc[0]).toFloat()
        val t = (ctaLoc[1] - hostLoc[1]).toFloat()
        val r = l + cta.width.toFloat()
        val b = t + cta.height.toFloat()
        val startRad = cta.height * 0.5f

        veil.configure(l, t, r, b, startRad)
        veil.progress = 0f
        veil.alpha = 1f
        veil.visibility = View.VISIBLE

        cameraMorphAnim?.cancel()
        cameraMorphAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            interpolator = android.view.animation.PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)
            addUpdateListener { a ->
                val p = a.animatedValue as Float
                veil.progress = p
                val sc = 1f - 0.05f * p
                pageHome.scaleX = sc
                pageHome.scaleY = sc
                pageHome.alpha = 1f - 0.32f * p
                studioSheet.alpha = 1f - p
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!isDestroyed && launchingCamera) openCameraSmooth()
                }
            })
            start()
        }
    }, mergeWaitMs)
}

internal fun HomeActivity.openCameraSmooth() {
    org.photoall.film.ui.PageMotion.startCamera(this, Intent(this, CameraActivity::class.java))
}

internal fun HomeActivity.restoreFromCameraTransition() {
    cameraMorphAnim?.cancel()
    val veil = cameraMorphVeil
    if (veil != null && veil.visibility == View.VISIBLE) {
        veil.animate().cancel()
        veil.animate().alpha(0f).setDuration(200L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
            .withEndAction {
                veil.visibility = View.GONE
                veil.alpha = 1f
            }.start()
        pageHome.animate().cancel()
        pageHome.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        studioSheet.animate().cancel()
        studioSheet.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
    } else {
        pageHome.scaleX = 1f
        pageHome.scaleY = 1f
        pageHome.alpha = 1f
        studioSheet.scaleX = 1f
        studioSheet.scaleY = 1f
        studioSheet.alpha = 1f
    }
}

/** Connected card/pill-to-fullscreen Liquid Morph veil expanding out of the tapped entry. */
internal class CameraMorphVeil(private val host: HomeActivity) : View(host) {
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xff101012.toInt()
    }
    private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * host.d
        color = 0x38ffffff
    }
    private var emblemIcon = Icon(Icon.Kind.APERTURE, 0xfff4f2ec.toInt(), 1.9f)
    private var rimBaseAlpha = 64
    private val rect = android.graphics.RectF()
    private var sL = 0f; private var sT = 0f; private var sR = 0f; private var sB = 0f; private var sRad = 0f

    var progress: Float = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }

    fun configure(
        l: Float,
        t: Float,
        r: Float,
        b: Float,
        rad: Float,
        fillColor: Int = 0xff101012.toInt(),
        rimColor: Int = 0x38ffffff,
        iconKind: Icon.Kind = Icon.Kind.APERTURE,
        iconColor: Int = 0xfff4f2ec.toInt(),
    ) {
        sL = l; sT = t; sR = r; sB = b; sRad = rad
        fillP.color = fillColor
        rimP.color = rimColor
        rimBaseAlpha = android.graphics.Color.alpha(rimColor).coerceAtLeast(36)
        emblemIcon = Icon(iconKind, iconColor, 1.9f)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val p = progress
        val l = sL * (1f - p)
        val t = sT * (1f - p)
        val r = sR + (w - sR) * p
        val b = sB + (h - sB) * p
        val rad = sRad * (1f - p)
        rect.set(l, t, r, b)
        canvas.drawRoundRect(rect, rad, rad, fillP)

        if (p < 0.85f) {
            rimP.alpha = ((1f - p / 0.85f) * rimBaseAlpha).roundToInt().coerceIn(0, rimBaseAlpha)
            canvas.drawRoundRect(rect, rad, rad, rimP)
        }

        val iconAlpha = (kotlin.math.sin(p * kotlin.math.PI).toFloat() * 145f).roundToInt().coerceIn(0, 145)
        if (iconAlpha > 4) {
            val sz = (host.dp(24) + host.dp(18) * p).roundToInt()
            val cx = rect.centerX().roundToInt()
            val cy = rect.centerY().roundToInt()
            emblemIcon.alpha = iconAlpha
            emblemIcon.setBounds(cx - sz / 2, cy - sz / 2, cx + sz / 2, cy + sz / 2)
            emblemIcon.draw(canvas)
        }
    }
}

internal fun HomeActivity.open(cls: Class<*>) {
    org.photoall.film.ui.PageMotion.start(this, Intent(this, cls))
}

internal fun HomeActivity.openRise(cls: Class<*>) {
    org.photoall.film.ui.PageMotion.startRise(this, Intent(this, cls))
}

internal fun HomeActivity.shootFor(who: String) =
    org.photoall.film.ui.PageMotion.startCamera(this, Intent(this, CameraActivity::class.java).putExtra(CameraActivity.EXTRA_RAW_FOR, who))

internal fun HomeActivity.shortcuts() {
    runCatching {
        val sm = getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
        fun sc(id: String, label: String, cls: Class<*>) = android.content.pm.ShortcutInfo.Builder(this, id)
            .setShortLabel(label)
            .setIcon(android.graphics.drawable.Icon.createWithResource(this, org.photoall.film.R.mipmap.ic_launcher))
            .setIntent(Intent(this, cls).setAction(Intent.ACTION_VIEW))
            .build()
        sm.dynamicShortcuts = listOf(sc("camera", "拍摄", CameraActivity::class.java), sc("album", "相册", GalleryActivity::class.java))
    }
}
