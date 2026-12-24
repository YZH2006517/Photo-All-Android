package org.photoall.tether.ui

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.photoall.film.archive.ArchiveCatalog
import org.photoall.film.archive.ArchiveTools
import org.photoall.film.archive.FilmDossierActivity
import org.photoall.film.gallery.GalleryActivity
import org.photoall.film.ui.OneMoreGlass
import org.photoall.tether.develop.DevelopQueue
import org.photoall.tether.develop.Library
import org.photoall.tether.develop.Prefs
import org.photoall.tether.engine.Films
import org.photoall.tether.engine.Recipe
import studio.photoall.platform.Workspace

/**
 * Shared tethered workflow sheets & cross-module launch helpers:
 * - Section 4: Export format/size/auto-frame popover,
 *   long-press LUT -> LUT editor with sample, Blind Box roll draw.
 * - Section 7: Per-shot exposure fine-tune ("微调") redeveloping ONLY this shot,
 *   Retouch/Frame saving back to Tether album, 暗房志 dossier lookup.
 */
object TetherShotTools {
    const val REQ_STUDIO_EDIT = 9101
    const val REQ_STUDIO_FRAME = 9102
    const val REQ_DOSSIER = 9104

    /** Section 7: Single-shot EV fine-tune sheet — redevelops ONLY [entry] without mutating global Recipe. */
    fun showShotEvSheet(activity: AdaptiveActivity, entry: Library.Entry) {
        val dp = { v: Int -> activity.dp(v) }
        lateinit var scrim: FrameLayout
        var evDelta = 0f

        fun dismiss() {
            scrim.animate().alpha(0f).setDuration(180).withEndAction {
                activity.removeOverlay(scrim)
            }.start()
        }

        val valueText = activity.label("0.0 EV", Ui.TITLE2, Ui.ACCENT, bold = true).apply {
            typeface = Ui.mono
            gravity = Gravity.CENTER
        }
        val slider = IosSlider(activity, -2f, 2f, 0f, step = 0.1f, default = 0f).apply {
            onDrag = { v ->
                evDelta = v
                valueText.text = "%+.1f EV".format(v)
            }
            onRelease = { v ->
                evDelta = v
                valueText.text = "%+.1f EV".format(v)
            }
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(20))
            val head = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(activity.label("单张曝光微调", Ui.TITLE3, Ui.TEXT, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
                addView(activity.iconButton(Glyph.CLOSE, Ui.SUB, 34, description = "关闭") { dismiss() })
            }
            addView(head, LinearLayout.LayoutParams(-1, -2))
            addView(activity.label("仅调整当前这一张的曝光并重冲，不会改变后续拍摄配方。", Ui.CAPTION, Ui.SUB),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            addView(valueText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            addView(slider, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(6) })

            val presets = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                for (v in listOf(-1.0f, -0.5f, 0f, 0.5f, 1.0f)) {
                    val chip = activity.label(if (v == 0f) "0" else "%+.1f".format(v), Ui.CAPTION, Ui.TEXT, bold = true).apply {
                        typeface = Ui.mono
                        background = rounded(Ui.FILL, dp(999).toFloat())
                        setPadding(dp(11), dp(6), dp(11), dp(6))
                        setOnClickListener {
                            Haptic.tick(this)
                            evDelta = v
                            slider.setValue(v)
                            valueText.text = "%+.1f EV".format(v)
                        }
                    }
                    addView(chip, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(4), 0, dp(4), 0) })
                }
            }
            addView(presets, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

            val cta = activity.button("重冲这一张", primary = true, glyph = Glyph.REFRESH) {
                val baseRecipe = entry.recipe?.let { runCatching { Recipe.fromJson(it) }.getOrNull() } ?: Recipe.load(activity)
                DevelopQueue.redevelopPrint(activity, entry, recipeOverride = baseRecipe, evDelta = evDelta)
                Hud.show(activity, Glyph.REFRESH, "已加入重冲 · %+.1f EV".format(evDelta), Ui.ACCENT)
                dismiss()
            }
            addView(cta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        }

        val card = OneMoreGlass.card(activity, radiusDp = 26f, tintAlpha = 0.94f, interactive = false).apply {
            isClickable = true
            addView(body, FrameLayout.LayoutParams(-1, -2))
        }
        scrim = FrameLayout(activity).apply {
            setBackgroundColor(0x5A0B0B0C)
            alpha = 0f
            isClickable = true
            setOnClickListener { dismiss() }
            val maxW = minOf(dp(380), (activity.resources.displayMetrics.widthPixels * 0.90f).toInt())
            addView(card, FrameLayout.LayoutParams(maxW, -2, Gravity.CENTER))
        }
        activity.pushOverlay(scrim) { dismiss(); true }
        scrim.animate().alpha(1f).setDuration(180).start()
    }

    /** Section 4: Bottom-left Export Format & Size quick popover (+ Auto-Frame & Auto-Develop switches). */
    fun showExportFormatSheet(activity: AdaptiveActivity, onChanged: () -> Unit) {
        val dp = { v: Int -> activity.dp(v) }
        lateinit var scrim: FrameLayout

        fun dismiss() {
            scrim.animate().alpha(0f).setDuration(180).withEndAction {
                activity.removeOverlay(scrim)
                onChanged()
            }.start()
        }

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(18))

            val head = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(activity.label("导出与联机设置", Ui.TITLE3, Ui.TEXT, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
                addView(activity.iconButton(Glyph.CLOSE, Ui.SUB, 34, description = "关闭") { dismiss() })
            }
            addView(head, LinearLayout.LayoutParams(-1, -2))

            // Save format
            addView(activity.label("保存格式", Ui.CAPTION, Ui.SUB, bold = true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(Segmented(activity, listOf("只存 JPG", "JPG + 原片"), if (Prefs.keepOriginal(activity)) 1 else 0) {
                Prefs.setKeepOriginal(activity, it == 1); onChanged()
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

            // Long edge size
            addView(activity.label("成片尺寸", Ui.CAPTION, Ui.SUB, bold = true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(Segmented(activity, Prefs.longEdgeNames, Prefs.longEdgeIndex(activity)) {
                Prefs.setLongEdgeIndex(activity, it); onChanged()
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

            fun toggleRow(title: String, sub: String, checked: Boolean, onToggle: (Boolean) -> Unit): View =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(10), 0, dp(4))
                    val col = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(activity.label(title, Ui.BODY, Ui.TEXT, bold = true))
                        addView(activity.label(sub, Ui.CAPTION, Ui.SUB), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                    }
                    addView(col, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(IosSwitch(activity, checked).apply { onChange = { onToggle(it); onChanged() } })
                }

            addView(toggleRow("拍下就冲洗", "关闭后照片留在相机卡里，可在存储卡页挑着冲", Prefs.tether(activity)) { Prefs.setTether(activity, it) })
            addView(toggleRow("冲洗后自动加边框", "额外再存一张带边框成片到联机相册", Prefs.autoFrame(activity)) { Prefs.setAutoFrame(activity, it) })
            addView(toggleRow("同时存 16 位无损 TIFF", "与 JPEG 一并保存在联机目录", Prefs.lossless(activity)) { Prefs.setLossless(activity, it) })
            addView(toggleRow("Display P3 广色域", "关闭时输出标准 sRGB", Prefs.displayP3(activity)) { Prefs.setDisplayP3(activity, it) })
        }

        val card = OneMoreGlass.card(activity, radiusDp = 26f, tintAlpha = 0.94f, interactive = false).apply {
            isClickable = true
            addView(ScrollView(activity).apply {
                isVerticalScrollBarEnabled = false
                addView(body)
            }, FrameLayout.LayoutParams(-1, -2))
        }
        scrim = FrameLayout(activity).apply {
            setBackgroundColor(0x5A0B0B0C)
            alpha = 0f
            isClickable = true
            setOnClickListener { dismiss() }
            val maxW = minOf(dp(400), (activity.resources.displayMetrics.widthPixels * 0.92f).toInt())
            addView(card, FrameLayout.LayoutParams(maxW, -2, Gravity.CENTER))
        }
        activity.pushOverlay(scrim) { dismiss(); true }
        scrim.animate().alpha(1f).setDuration(180).start()
    }

    /** Compact label for bottom-left Export Format pill (§4). */
    fun formatPillSummary(activity: AdaptiveActivity): String {
        val fmt = if (Prefs.keepOriginal(activity)) "JPG+原" else "JPG"
        val edge = Prefs.longEdgeNames[Prefs.longEdgeIndex(activity)]
        val extra = buildList {
            if (Prefs.autoFrame(activity)) add("边框")
            if (Prefs.lossless(activity)) add("TIFF")
        }
        return if (extra.isEmpty()) "$fmt · $edge" else "$fmt · $edge · ${extra.joinToString("+")}"
    }

    /** Section 4: Long-press LUT -> open LUT Studio editor with [sampleEntry] as sample photo. */
    fun openLutEditorWithSample(activity: AdaptiveActivity, sampleEntry: Library.Entry?) {
        val uri = sampleEntry?.uri?.let { Uri.parse(it) }
        val i = Workspace.intent(activity, "lut", uri, sampleEntry?.name ?: "Tether LUT", false)
        activity.startActivity(i)
    }

    /** Section 4: Open Blind Box ("胶片盲盒") to draw a roll for tethered shooting. */
    fun openBlindBox(activity: AdaptiveActivity, onApplied: (Recipe) -> Unit) {
        ArchiveTools.showFilmRoulette(
            activity = activity,
            confirmLabel = "应用此配方",
            onAcceptAndShoot = { combo, _ ->
                val cur = Recipe.load(activity)
                val next = cur.copy(
                    film = combo.dossier.baseStockIndex.coerceAtLeast(0),
                    filmOn = true,
                    printOn = combo.printOn,
                    paper = combo.paperIndex.coerceAtLeast(0),
                    diffusion = combo.diffusion.coerceIn(0, Recipe.diffusionNames.lastIndex),
                )
                Recipe.save(activity, next)
                Hud.show(activity, Glyph.FILM, "已切换 · ${combo.dossier.displayName}", Ui.ACCENT)
                onApplied(next)
            },
            onOpenLightbox = { GalleryActivity.openTether(activity) },
        )
    }

    /** Section 7: Open 暗房志 dossier for [filmIndex] in pick-only mode (doesn't touch phone camera). */
    fun openDossierForFilm(activity: AdaptiveActivity, filmIndex: Int) {
        ArchiveCatalog.ensureLabelsRegistered()
        val dossier = ArchiveCatalog.builtInDossiers().getOrNull(filmIndex)
            ?: ArchiveCatalog.findBest(Films.short(filmIndex))
        if (dossier == null) {
            Toast.makeText(activity, "未找到该胶卷的暗房志档案", Toast.LENGTH_SHORT).show()
            return
        }
        val i = Intent(activity, FilmDossierActivity::class.java)
            .putExtra(FilmDossierActivity.EXTRA_DOSSIER_ID, dossier.id)
            .putExtra(FilmDossierActivity.EXTRA_PICK_ONLY, true)
        @Suppress("DEPRECATION")
        activity.startActivityForResult(i, REQ_DOSSIER)
    }

    /** Section 7: Open Retouch ("grain") or Frame ("frame") saving strictly back to Tether Album. */
    fun openStudioForTetherPrint(activity: AdaptiveActivity, entry: Library.Entry, mode: String) {
        val uri = Uri.parse(entry.uri)
        val i = Workspace.intent(activity, mode, uri, entry.name, false)
            .putExtra(Workspace.FOLDER, Library.FOLDER)
        val req = if (mode == "frame") REQ_STUDIO_FRAME else REQ_STUDIO_EDIT
        @Suppress("DEPRECATION")
        activity.startActivityForResult(i, req)
    }
}
