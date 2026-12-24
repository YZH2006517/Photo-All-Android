package org.photoall.film.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.photoall.film.R
import org.photoall.film.settings.PresetScanActivity
import org.photoall.film.settings.Presets
import org.photoall.film.settings.Recipe
import org.photoall.film.settings.SettingsActivity
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.OneMoreGlass
import kotlin.math.max
import kotlin.math.roundToInt

/** Liquid Glass modal sheets for HomeActivity (Presets & Cold-start Home Settings). */
internal fun HomeActivity.showLiquidSheet(
    title: String,
    subtitle: String? = null,
    buildBody: (container: LinearLayout, dismiss: () -> Unit) -> Unit,
) {
    val dialog = android.app.Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
    dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)

    val panelBg = object : android.graphics.drawable.Drawable() {
        private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * d
            color = 0x180a1428
        }
        private val bmpP = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dst = android.graphics.Rect()
        private val path = android.graphics.Path()
        private val rimPath = android.graphics.Path()
        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val r = minOf(28f * d, w * 0.12f, h)
            path.reset()
            path.moveTo(0f, h)
            path.lineTo(0f, r)
            path.quadTo(0f, 0f, r, 0f)
            path.lineTo(w - r, 0f)
            path.quadTo(w, 0f, w, r)
            path.lineTo(w, h)
            path.close()

            val save = canvas.save()
            canvas.clipPath(path)
            val bmp = sheetBackdropBmp
            if (bmp != null && !bmp.isRecycled) {
                val fullH = max(bounds.height(), viewportH)
                dst.set(0, bounds.height() - fullH, bounds.width(), bounds.height())
                canvas.drawBitmap(bmp, null, dst, bmpP)
            } else {
                canvas.drawColor(cBg)
            }
            canvas.restoreToCount(save)

            val inset = 0.5f * d
            rimPath.reset()
            rimPath.moveTo(inset, h)
            rimPath.lineTo(inset, r)
            rimPath.quadTo(inset, inset, r, inset)
            rimPath.lineTo(w - r, inset)
            rimPath.quadTo(w - inset, inset, w - inset, r)
            rimPath.lineTo(w - inset, h)
            canvas.drawPath(rimPath, rimP)
        }
        override fun setAlpha(alpha: Int) { bmpP.alpha = alpha; rimP.alpha = alpha }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { bmpP.colorFilter = cf; rimP.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    val body = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = true; clipToPadding = true
        setPadding(dp(18), dp(10), dp(18), dp(24))
    }
    val scroll = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipChildren = true; clipToPadding = true
        setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassChildren(this) }
        addView(body, FrameLayout.LayoutParams(-1, -2))
    }

    var closing = false
    lateinit var panel: LinearLayout
    fun dismissSmooth() {
        if (closing) return
        closing = true
        panel.animate().translationY(dp(420).toFloat()).alpha(0f).setDuration(200L)
            .setInterpolator(android.view.animation.AccelerateInterpolator(1.6f))
            .withEndAction { if (dialog.isShowing) dialog.dismiss() }.start()
    }

    panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = true; clipToPadding = true
        background = panelBg
        elevation = 20f * d
        isClickable = true
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                val r = minOf(28f * d, v.width * 0.12f, v.height.toFloat())
                o.setRoundRect(0, 0, v.width, v.height + r.roundToInt(), r)
            }
        }

        addView(FrameLayout(this@showLiquidSheet).apply {
            setPadding(0, dp(12), 0, dp(8))
            addView(View(this@showLiquidSheet).apply {
                background = GradientDrawable().apply { setColor(0xffb4b4be.toInt()); cornerRadius = 99f * d }
            }, FrameLayout.LayoutParams(dp(38), dp(4.5f), Gravity.CENTER))
        }, LinearLayout.LayoutParams(-1, -2))

        addView(LinearLayout(this@showLiquidSheet).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(dp(20), dp(4), dp(18), dp(12))
            addView(LinearLayout(this@showLiquidSheet).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@showLiquidSheet).apply {
                    text = title; textSize = 18.5f; typeface = boldFace; setTextColor(cTextPrimary)
                })
                if (!subtitle.isNullOrBlank()) {
                    addView(TextView(this@showLiquidSheet).apply {
                        text = subtitle; textSize = 12f; setTextColor(cTextTertiary)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))

            val closeBtn = OneMoreGlass.clearPill(this@showLiquidSheet, pill = true, tintAlpha = 0.08f, pullable = true).apply {
                isClickable = true
                contentDescription = "关闭"
                addView(ImageView(this@showLiquidSheet).apply {
                    setImageDrawable(Icon(Icon.Kind.CROSS, cTextPrimary, 1.9f))
                }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
                setOnClickListener { Haptics.tick(this); dismissSmooth() }
            }
            addView(closeBtn, LinearLayout.LayoutParams(dp(36), dp(36)))
        }, LinearLayout.LayoutParams(-1, -2))

        addView(View(this@showLiquidSheet).apply {
            setBackgroundColor(0x120a1428)
        }, LinearLayout.LayoutParams(-1, max(1, dp(0.75f))))

        val maxBodyH = (resources.displayMetrics.heightPixels * 0.64f).roundToInt()
        addView(scroll, LinearLayout.LayoutParams(-1, -2).apply {
            body.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                val targetH = minOf(body.height, maxBodyH)
                if (scroll.layoutParams.height != targetH && targetH > 0) {
                    scroll.layoutParams = (scroll.layoutParams as LinearLayout.LayoutParams).apply { height = targetH }
                }
            }
        })
    }

    val root = FrameLayout(this).apply {
        clipChildren = true; clipToPadding = true
        setBackgroundColor(0x520b0b0c)
        isClickable = true
        setOnClickListener { dismissSmooth() }
        addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            topMargin = statusBarTopPx + dp(56)
        })
        setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            (panel.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                val wantTop = bars.top + dp(56)
                if (lp.topMargin != wantTop) {
                    lp.topMargin = wantTop
                    panel.layoutParams = lp
                }
            }
            panel.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }
    }

    var startY = 0f
    var dragging = false
    val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop.toFloat()
    panel.setOnTouchListener { _, ev ->
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { startY = ev.rawY; dragging = false; false }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dy = ev.rawY - startY
                if (!dragging && dy > slop && scroll.scrollY <= 0) dragging = true
                if (dragging) {
                    panel.translationY = max(0f, dy)
                    true
                } else false
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    if (panel.translationY > dp(90)) dismissSmooth()
                    else panel.animate().translationY(0f).setDuration(220L)
                        .setInterpolator(android.view.animation.DecelerateInterpolator(2.2f)).start()
                    dragging = false
                    true
                } else false
            }
            else -> false
        }
    }

    buildBody(body) { dismissSmooth() }

    dialog.setContentView(root)
    dialog.window?.apply {
        setDecorFitsSystemWindows(false)
        attributes = attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        statusBarColor = Color.TRANSPARENT
        navigationBarColor = Color.TRANSPARENT
        setDimAmount(0f)
        decorView.post {
            insetsController?.apply {
                hide(WindowInsets.Type.statusBars())
                systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                val lightBars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                setSystemBarsAppearance(lightBars, lightBars)
            }
        }
    }

    panel.translationY = dp(260).toFloat()
    panel.alpha = 0f
    dialog.show()
    panel.animate().translationY(0f).alpha(1f).setDuration(280L)
        .setInterpolator(android.view.animation.PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f))
        .withEndAction { invalidateGlassChildren(panel) }
        .start()
}

internal fun HomeActivity.showPresetsSheet() {
    showLiquidSheet("配方与预设") { list, dismiss ->
        fun fill() {
            list.removeAllViews()
            val changesCount = Recipe.changes(store).size
            val statusPill = OneMoreGlass.clearPill(this@showPresetsSheet, pill = true, tintAlpha = 0.08f, pullable = false).apply {
                addView(LinearLayout(this@showPresetsSheet).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    addView(View(this@showPresetsSheet).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(if (changesCount > 0) cAccent else cGreenDot)
                        }
                    }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
                    addView(TextView(this@showPresetsSheet).apply {
                        text = Recipe.status(this@showPresetsSheet, store)
                        textSize = 12.5f; typeface = mediumFace; setTextColor(cTextPrimary)
                        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }, FrameLayout.LayoutParams(-1, -2))
            }
            list.addView(statusPill, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

            val items = Presets.list(this)
            if (items.isEmpty()) {
                val empty = OneMoreGlass.card(this@showPresetsSheet, radiusDp = 20f, tintAlpha = 0.72f, interactive = false).apply {
                    addView(TextView(this@showPresetsSheet).apply {
                        text = "暂无预设"
                        textSize = 13.5f; gravity = Gravity.CENTER; setTextColor(cTextTertiary)
                        setPadding(dp(16), dp(20), dp(16), dp(20))
                    }, FrameLayout.LayoutParams(-1, -2))
                }
                list.addView(empty, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
            } else {
                for (p in items) {
                    val active = Presets.matches(p, store)
                    list.addView(settingRow(Icon.Kind.PRESET, p.name, p.parts.joinToString(" · ") { it.label }, active, false) {
                        Presets.apply(p, store)
                        Recipe.setFrom(this, p.created)
                        Haptics.confirm(window.decorView)
                        Toast.makeText(this, "已套用配方「${p.name}」", Toast.LENGTH_SHORT).show()
                        refreshState()
                        dismiss()
                    }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                }
            }

            val qrBtn = OneMoreGlass.GlassView(
                this@showPresetsSheet,
                OneMoreGlass.Spec(
                    material = OneMoreGlass.Material.TINTED,
                    pill = true,
                    surfaceColor = 0xfff3f3f6.toInt(),
                    tintColor = cObsidian,
                    edgeClear = 0.20f,
                    interactive = true,
                    pullable = false,
                    shadowScale = 1.15f,
                ),
            ).apply {
                isClickable = true
                setOnClickListener {
                    Haptics.tick(this)
                    dismiss()
                    open(PresetScanActivity::class.java)
                }
                addView(LinearLayout(this@showPresetsSheet).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(18), 0, dp(18), 0)
                    addView(ImageView(this@showPresetsSheet).apply {
                        setImageDrawable(Icon(Icon.Kind.QR, cOnAccent, 1.9f))
                    }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
                    addView(TextView(this@showPresetsSheet).apply {
                        text = getString(R.string.home_scan_qr_preset)
                        textSize = 14.5f; typeface = boldFace; setTextColor(cOnAccent)
                    })
                }, FrameLayout.LayoutParams(-1, -1))
            }
            list.addView(qrBtn, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        }
        fill()
    }
}

internal fun HomeActivity.showHomeSettings() {
    showLiquidSheet(getString(R.string.home_settings_title)) { list, dismiss ->
        fun fill() {
            list.removeAllViews()
            list.addView(TextView(this).apply {
                text = getString(R.string.home_default_start_header); textSize = 12.5f; typeface = mediumFace; setTextColor(cTextTertiary)
                letterSpacing = 0.04f
                setPadding(dp(4), 0, 0, dp(10))
            })
            val now = HomeActivity.openChoice(this)
            for (page in HomeActivity.START_PAGES) {
                list.addView(settingRow(page.icon, getString(page.labelRes), "", chosen = page.code == now, chevron = false) {
                    getSharedPreferences(HomeActivity.PREFS, Context.MODE_PRIVATE).edit().putInt(HomeActivity.KEY_OPEN, page.code).apply()
                    Haptics.confirm(window.decorView)
                    refreshState()
                    fill()
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }

            list.addView(settingRow(Icon.Kind.GEAR, "全部设置", "", chosen = false, chevron = true) {
                dismiss()
                open(SettingsActivity::class.java)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(8) })

            list.addView(settingRow(Icon.Kind.BOOK, "重看引导", "", chosen = false, chevron = true) {
                dismiss()
                replayIntroAndCoach()
            }, LinearLayout.LayoutParams(-1, -2))
        }
        fill()
    }
}

internal fun HomeActivity.settingRow(
    icon: Icon.Kind,
    title: String,
    subtitle: String,
    chosen: Boolean,
    chevron: Boolean,
    onClick: () -> Unit,
): View = OneMoreGlass.card(
    this,
    radiusDp = 20f,
    tintAlpha = if (chosen) 0.88f else 0.72f,
    interactive = true,
    pullable = false,
).apply {
    isClickable = true
    setOnClickListener { Haptics.tick(this); onClick() }
    addView(LinearLayout(this@settingRow).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(FrameLayout(this@settingRow).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (chosen) cObsidian else 0x0e0a1428)
            }
            addView(ImageView(this@settingRow).apply {
                setImageDrawable(Icon(icon, if (chosen) cOnAccent else cTextPrimary, 1.8f))
            }, FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(12) })
        addView(LinearLayout(this@settingRow).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@settingRow).apply {
                text = title; textSize = 15f; typeface = if (chosen) boldFace else mediumFace
                setTextColor(cTextPrimary)
            })
            if (subtitle.isNotBlank()) {
                addView(TextView(this@settingRow).apply {
                    text = subtitle; textSize = 11.5f; setTextColor(cTextTertiary)
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (chosen) {
            addView(FrameLayout(this@settingRow).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor((cAccent and 0xffffff) or 0x1a000000) }
                addView(ImageView(this@settingRow).apply {
                    setImageDrawable(Icon(Icon.Kind.CHECK, cAccent, 2.2f))
                }, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(8) })
        } else if (chevron) {
            addView(ImageView(this@settingRow).apply {
                setImageDrawable(Icon(Icon.Kind.CHEVRON, cTextTertiary, 2f))
            }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(8) })
        }
    }, FrameLayout.LayoutParams(-1, -2))
}
