package org.photoall.film.archive

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import org.photoall.film.settings.FilmLab
import org.photoall.film.settings.Recipe
import org.photoall.film.settings.Settings
import org.photoall.film.settings.SettingsStore
import org.photoall.film.ui.Cartridge3DActivity
import org.photoall.film.ui.CartridgeSprites
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.Style
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 暗房志独立详情页 (Film Dossier Detail) — aligned with iOS `PAFilmDossierDetailView`:
 *   1. Hero 3D Canister Stage + Display Name + Tagline
 *   2. 3 key official datasheet figures
 *   3. Single unified chart card (`曲线` / `感光` / `染料`, B&W omits `染料`) using real `filmsim.lut`
 *   4. Official datasheet table + tappable PDF source link
 *   5. Archive history & shooting guide
 */
class FilmDossierActivity : ComponentActivity() {
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Float) = (v * d).roundToInt()
    private fun dp(v: Int) = (v * d).roundToInt()

    private lateinit var dossier: FilmDossier
    private lateinit var store: SettingsStore
    private var sheet: DatasheetSheet? = null
    private var heroCanister: ArchiveCanisterView? = null
    private var lineChart: DossierLineChartView? = null
    private var breathAnim: ValueAnimator? = null
    private var introAnim: ValueAnimator? = null

    private val isMono: Boolean get() = dossier.family == "黑白"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION") run {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }
        store = SettingsStore(this)
        FilmLab.init(this)
        ArchiveCatalog.ensureLabelsRegistered()
        val id = intent.getStringExtra(EXTRA_DOSSIER_ID)
        val found = id?.let { ArchiveCatalog.findById(it) }
        if (found == null) { finish(); return }
        dossier = found
        sheet = ArchiveDatasheets.sheetFor(dossier)
        setContentView(buildRoot())
        startAnimations()
    }

    override fun onResume() {
        super.onResume()
        CartridgeSprites.attach(this)
        breathAnim?.resume()
    }

    override fun onPause() {
        breathAnim?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        breathAnim?.cancel()
        introAnim?.cancel()
        CartridgeSprites.detach(this)
        super.onDestroy()
    }

    private fun startAnimations() {
        breathAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2800L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { a ->
                val p = a.animatedValue as Float
                heroCanister?.let { v ->
                    v.breathPhase = p
                    v.translationY = (-5f + 9f * p) * d
                }
            }
            start()
        }
        introAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 120L
            duration = 720L
            interpolator = DecelerateInterpolator(2.2f)
            addUpdateListener { a ->
                lineChart?.progress = a.animatedValue as Float
            }
            start()
        }
    }

    private fun buildRoot(): View {
        val root = FrameLayout(this).apply {
            background = DarkroomGridDrawable(d)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(74), dp(18), dp(112))
        }
        body.addView(buildHeroStage(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(22) })
        buildKeyFiguresRow()?.let {
            body.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(22) })
        }
        body.addView(buildChartsCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(22) })
        body.addView(buildDatasheetTableCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(22) })
        body.addView(buildNotesCard(), LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(body, FrameLayout.LayoutParams(-1, -2))
        }
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        val topBar = buildFloatingTopBar()
        val bottomBar = buildStickyActionBar()
        root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        root.addView(bottomBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            topBar.setPadding(dp(18) + bars.left, bars.top + dp(10), dp(18) + bars.right, dp(8))
            bottomBar.setPadding(dp(18) + bars.left, dp(14), dp(18) + bars.right, bars.bottom + dp(18))
            body.setPadding(dp(18) + bars.left, bars.top + dp(58), dp(18) + bars.right, bars.bottom + dp(112))
            insets
        }
        return root
    }

    private fun buildFloatingTopBar(): View = FrameLayout(this).apply {
        val backPill = LinearLayout(this@FilmDossierActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(14), 0)
            background = GradientDrawable().apply {
                setColor(0xeb181513.toInt()); cornerRadius = 999f * d
                setStroke(dp(0.8f), ArchiveTheme.HAIRLINE)
            }
            isClickable = true; Style.pressable(this)
            addView(ImageView(this@FilmDossierActivity).apply {
                setImageDrawable(Icon(Icon.Kind.BACK, ArchiveTheme.INK_IVORY, 2.0f))
            }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) })
            addView(TextView(this@FilmDossierActivity).apply {
                text = "暗房志"; textSize = 12.5f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(ArchiveTheme.INK_IVORY)
            })
            setOnClickListener { Haptics.tick(this); finish() }
        }
        addView(backPill, FrameLayout.LayoutParams(-2, dp(36), Gravity.START or Gravity.CENTER_VERTICAL))

        val view3dPill = LinearLayout(this@FilmDossierActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            background = GradientDrawable().apply {
                setColor(0xeb181513.toInt()); cornerRadius = 999f * d
                setStroke(dp(0.9f), ArchiveTheme.withAlpha(dossier.accentColor, 0.45f))
            }
            isClickable = true; Style.pressable(this)
            addView(ImageView(this@FilmDossierActivity).apply {
                setImageDrawable(Icon(Icon.Kind.ROTATE3D, dossier.accentColor, 1.8f))
            }, LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) })
            addView(TextView(this@FilmDossierActivity).apply {
                text = "360° 3D 暗盒"; textSize = 12f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setTextColor(dossier.accentColor)
            })
            setOnClickListener { open3DInspector() }
        }
        addView(view3dPill, FrameLayout.LayoutParams(-2, dp(36), Gravity.END or Gravity.CENTER_VERTICAL))
    }

    private fun buildHeroStage(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL

        val stage = FrameLayout(this@FilmDossierActivity).apply {
            isClickable = true; Style.pressable(this)
            setOnClickListener { open3DInspector() }
            addView(View(this@FilmDossierActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(0.8f), ArchiveTheme.withAlpha(dossier.accentColor, 0.22f), dp(3).toFloat(), dp(5).toFloat())
                }
            }, FrameLayout.LayoutParams(dp(174), dp(174), Gravity.CENTER))
            val canister = ArchiveCanisterView(
                this@FilmDossierActivity, dossier.spriteKey,
                yaw = if (dossier.isLegendary) 0.32f else 0.22f,
                leaderRatio = if (dossier.isLegendary) 0.80f else 0.64f,
                glowColor = dossier.accentColor, glowAlpha = 0.24f, castShadow = 0.65f,
            )
            heroCanister = canister
            addView(canister, FrameLayout.LayoutParams(dp(190), dp(204), Gravity.CENTER))
        }
        addView(stage, LinearLayout.LayoutParams(dp(220), dp(204)))

        addView(TextView(this@FilmDossierActivity).apply {
            text = dossier.displayName; textSize = 26f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(ArchiveTheme.INK_IVORY)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        addView(TextView(this@FilmDossierActivity).apply {
            text = dossier.tagline; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(ArchiveTheme.INK_MUTED)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun cardShell(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = GradientDrawable().apply {
            setColor(ArchiveTheme.SURFACE); cornerRadius = 20f * d
            setStroke(dp(0.8f), ArchiveTheme.HAIRLINE)
        }
    }

    private fun buildKeyFiguresRow(): View? {
        val figs = sheet?.figures ?: return null
        if (figs.isEmpty()) return null
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(14), dp(4), dp(14))
            background = GradientDrawable().apply {
                setColor(ArchiveTheme.SURFACE); cornerRadius = 20f * d
                setStroke(dp(0.8f), ArchiveTheme.HAIRLINE)
            }
            for ((i, fig) in figs.withIndex()) {
                if (i > 0) {
                    addView(View(this@FilmDossierActivity).apply { setBackgroundColor(ArchiveTheme.HAIRLINE) },
                        LinearLayout.LayoutParams(dp(0.8f).coerceAtLeast(1), dp(34)))
                }
                addView(LinearLayout(this@FilmDossierActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(6), 0, dp(6), 0)
                    addView(TextView(this@FilmDossierActivity).apply {
                        text = fig.first; textSize = 22f; gravity = Gravity.CENTER; maxLines = 1
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setTextColor(ArchiveTheme.INK_IVORY)
                    })
                    addView(TextView(this@FilmDossierActivity).apply {
                        text = fig.second; textSize = 13f; gravity = Gravity.CENTER; maxLines = 1
                        setTextColor(ArchiveTheme.INK_MUTED)
                    }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
    }

    private fun buildChartsCard(): View = cardShell().apply {
        val rgbColors = intArrayOf(0xffff453a.toInt(), 0xff38e565.toInt(), 0xff4c82ff.toInt())
        val dyeColors = intArrayOf(0xff00b8e6.toInt(), 0xffeb2a92.toInt(), 0xfffad200.toInt(), 0xfff28c28.toInt())
        val modes = if (isMono) listOf("曲线", "感光") else listOf("曲线", "感光", "染料")
        val modeTitles = arrayOf("特性曲线", "感光光谱", "染料密度")

        val stops = FloatArray(65) { i -> -8f + i * 0.25f }
        val roots = dossier.legendary?.roots ?: emptyMap()
        val densityData = LabSpectra.densityCurves(assets, dossier.baseStockIndex, roots, stops)
        val sensData = LabSpectra.sensitivity(assets, dossier.baseStockIndex, dossier.spectralShift, dossier.spectralWidth)
        val dyeData = LabSpectra.dyes(assets, dossier.baseStockIndex, dossier.dyeShift, dossier.dyeWidth, dossier.dyeMask)

        val titleTv = TextView(this@FilmDossierActivity).apply {
            text = modeTitles[0]; textSize = 17f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(ArchiveTheme.INK_IVORY)
        }
        val legendRow = LinearLayout(this@FilmDossierActivity).apply { gravity = Gravity.CENTER_VERTICAL }
        val chart = DossierLineChartView(this@FilmDossierActivity).apply {
            background = GradientDrawable().apply { setColor(0x5c000000); cornerRadius = 12f * d }
            progress = 0f
        }
        lineChart = chart

        val tickBar = FrameLayout(this@FilmDossierActivity)
        var currentSeries: List<DossierChartSeries> = emptyList()
        var currentNormalize = false
        var currentReadoutX: (Int) -> String = { "" }

        fun renderLegend(scrub: Int?) {
            legendRow.removeAllViews()
            if (scrub != null && scrub < chart.sampleCount) {
                legendRow.addView(TextView(this@FilmDossierActivity).apply {
                    text = currentReadoutX(scrub); textSize = 13f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    setTextColor(ArchiveTheme.INK_IVORY)
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })
                val div = if (currentNormalize) chart.peakValue else 1f
                for ((i, s) in currentSeries.withIndex()) {
                    val v = if (scrub < s.values.size) s.values[scrub] / div else 0f
                    legendRow.addView(TextView(this@FilmDossierActivity).apply {
                        text = String.format(Locale.US, "%.2f", v); textSize = 13f
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                        setTextColor(s.color)
                    }, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = dp(10) })
                }
            } else {
                for ((i, s) in currentSeries.withIndex()) {
                    legendRow.addView(View(this@FilmDossierActivity).apply {
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(s.color) }
                    }, LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                        if (i > 0) marginStart = dp(12); marginEnd = dp(5)
                    })
                    legendRow.addView(TextView(this@FilmDossierActivity).apply {
                        text = s.name; textSize = 13f; setTextColor(ArchiveTheme.INK_MUTED)
                    })
                }
                legendRow.addView(View(this@FilmDossierActivity), LinearLayout.LayoutParams(0, 1, 1f))
                if (!currentNormalize && currentSeries.isNotEmpty()) {
                    legendRow.addView(TextView(this@FilmDossierActivity).apply {
                        text = String.format(Locale.US, "密度 0–%.1f", chart.yTopValue)
                        textSize = 12.5f; typeface = Typeface.MONOSPACE; setTextColor(ArchiveTheme.INK_FAINT)
                    })
                }
            }
        }

        fun renderTicks(ticks: List<Pair<Float, String>>) {
            tickBar.removeAllViews()
            tickBar.post {
                tickBar.removeAllViews()
                val w = tickBar.width.toFloat().coerceAtLeast(1f)
                val pad = 6f * d
                for ((frac, label) in ticks) {
                    val tv = TextView(this@FilmDossierActivity).apply {
                        text = label; textSize = 12f; typeface = Typeface.MONOSPACE; setTextColor(ArchiveTheme.INK_FAINT)
                    }
                    tv.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                    val tw = tv.measuredWidth
                    val cx = (pad + frac * (w - pad * 2f)).coerceIn(tw * 0.5f, maxOf(tw * 0.5f, w - tw * 0.5f))
                    tickBar.addView(tv, FrameLayout.LayoutParams(-2, -2).apply {
                        leftMargin = (cx - tw * 0.5f).roundToInt().coerceAtLeast(0)
                    })
                }
            }
        }

        val segBtns = mutableListOf<TextView>()
        fun selectMode(m: Int) {
            titleTv.text = modeTitles[m]
            for ((idx, b) in segBtns.withIndex()) {
                val on = idx == m
                b.setTextColor(if (on) ArchiveTheme.BG_OBSIDIAN else ArchiveTheme.INK_MUTED)
                b.background = GradientDrawable().apply {
                    setColor(if (on) ArchiveTheme.INK_IVORY else Color.TRANSPARENT); cornerRadius = 999f * d
                }
            }
            when (m) {
                0 -> {
                    currentNormalize = false
                    currentReadoutX = { i -> String.format(Locale.US, "%+.1f 档", stops.getOrElse(i) { 0f }) }
                    currentSeries = if (densityData != null) {
                        if (isMono) listOf(DossierChartSeries("密度", ArchiveTheme.INK_IVORY, densityData[1]))
                        else listOf(
                            DossierChartSeries("红", rgbColors[0], densityData[0]),
                            DossierChartSeries("绿", rgbColors[1], densityData[1]),
                            DossierChartSeries("蓝", rgbColors[2], densityData[2]),
                        )
                    } else emptyList()
                    chart.setChartData(currentSeries, rainbow = false, normalize = false, readoutX = currentReadoutX)
                    renderTicks(listOf(0f to "−8", 0.25f to "−4", 0.5f to "0", 0.75f to "+4", 1f to "+8 档"))
                }
                1 -> {
                    currentNormalize = true
                    currentReadoutX = { i -> "${380 + i * 10} nm" }
                    currentSeries = if (isMono) {
                        val mono = FloatArray(36) { i -> sensData[0][i] + sensData[1][i] + sensData[2][i] }
                        listOf(DossierChartSeries("全色", ArchiveTheme.INK_IVORY, mono))
                    } else {
                        listOf(
                            DossierChartSeries("红敏", rgbColors[0], sensData[0]),
                            DossierChartSeries("绿敏", rgbColors[1], sensData[1]),
                            DossierChartSeries("蓝敏", rgbColors[2], sensData[2]),
                        )
                    }
                    chart.setChartData(currentSeries, rainbow = true, normalize = true, readoutX = currentReadoutX)
                    renderTicks(listOf(2f / 35f to "400", 12f / 35f to "500", 22f / 35f to "600", 32f / 35f to "700 nm"))
                }
                else -> {
                    currentNormalize = true
                    currentReadoutX = { i -> "${380 + i * 10} nm" }
                    val names = arrayOf("青", "品", "黄", "橙色遮罩")
                    val n = if (dossier.dyeMask > 0.05f) 4 else 3
                    currentSeries = (0 until n).map { ch ->
                        DossierChartSeries(names[ch], dyeColors[ch], dyeData[ch], dashed = ch == 3)
                    }
                    chart.setChartData(currentSeries, rainbow = true, normalize = true, readoutX = currentReadoutX)
                    renderTicks(listOf(2f / 35f to "400", 12f / 35f to "500", 22f / 35f to "600", 32f / 35f to "700 nm"))
                }
            }
            renderLegend(null)
        }

        chart.onScrubChange = { scrub -> renderLegend(scrub) }

        val switcher = LinearLayout(this@FilmDossierActivity).apply {
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply { setColor(0x66000000); cornerRadius = 999f * d }
            for ((idx, label) in modes.withIndex()) {
                val tv = TextView(this@FilmDossierActivity).apply {
                    text = label; textSize = 13f; gravity = Gravity.CENTER
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setPadding(dp(10), 0, dp(10), 0)
                    setOnClickListener { Haptics.tick(this); selectMode(idx) }
                }
                segBtns += tv
                addView(tv, LinearLayout.LayoutParams(-2, dp(28)).apply { if (idx > 0) marginStart = dp(2) })
            }
        }

        addView(LinearLayout(this@FilmDossierActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(titleTv, LinearLayout.LayoutParams(0, -2, 1f))
            addView(switcher)
        })
        addView(legendRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(10) })
        addView(chart, LinearLayout.LayoutParams(-1, dp(150)))
        addView(tickBar, LinearLayout.LayoutParams(-1, dp(18)).apply { topMargin = dp(6) })

        selectMode(0)
    }

    private fun buildDatasheetTableCard(): View = cardShell().apply {
        val rows = sheet?.rows ?: dossier.specs
        addView(TextView(this@FilmDossierActivity).apply {
            text = "官方手册"; textSize = 17f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(ArchiveTheme.INK_IVORY)
        })
        for ((idx, row) in rows.withIndex()) {
            if (idx > 0) {
                addView(View(this@FilmDossierActivity).apply { setBackgroundColor(ArchiveTheme.HAIRLINE) },
                    LinearLayout.LayoutParams(-1, dp(0.7f).coerceAtLeast(1)))
            }
            addView(LinearLayout(this@FilmDossierActivity).apply {
                setPadding(0, dp(10), 0, dp(10))
                addView(TextView(this@FilmDossierActivity).apply {
                    text = row.first; textSize = 13f; setTextColor(ArchiveTheme.INK_MUTED)
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })
                addView(TextView(this@FilmDossierActivity).apply {
                    text = row.second; textSize = 13f; gravity = Gravity.END
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(ArchiveTheme.INK_IVORY)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2).apply { if (idx == 0) topMargin = dp(6) })
        }

        val sh = sheet
        if (sh != null && sh.url.isNotBlank()) {
            val linkRow = LinearLayout(this@FilmDossierActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(0, dp(8), 0, dp(2))
                isClickable = true; Style.pressable(this)
                addView(LinearLayout(this@FilmDossierActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(this@FilmDossierActivity).apply {
                        text = sh.source; textSize = 13f
                        typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        setTextColor(dossier.accentColor)
                    })
                    addView(TextView(this@FilmDossierActivity).apply {
                        text = sh.url; textSize = 12.5f; maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE
                        setTextColor(ArchiveTheme.INK_FAINT)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                addView(TextView(this@FilmDossierActivity).apply {
                    text = "↗"; textSize = 14f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
                    setTextColor(dossier.accentColor)
                })
                setOnClickListener {
                    Haptics.tick(this)
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sh.url))) }
                }
            }
            addView(linkRow, LinearLayout.LayoutParams(-1, -2))
        } else {
            addView(TextView(this@FilmDossierActivity).apply {
                text = "来源：${dossier.datasheetSource}"; textSize = 13f; setTextColor(ArchiveTheme.INK_FAINT)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
    }

    private fun buildNotesCard(): View = cardShell().apply {
        addView(TextView(this@FilmDossierActivity).apply {
            text = "档案"; textSize = 17f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(ArchiveTheme.INK_IVORY)
        })
        addView(TextView(this@FilmDossierActivity).apply {
            text = dossier.history; textSize = 14f
            setTextColor(ArchiveTheme.withAlpha(ArchiveTheme.INK_IVORY, 0.86f))
            setLineSpacing(5f * d, 1.04f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        addView(TextView(this@FilmDossierActivity).apply {
            text = "实拍建议"; textSize = 17f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(ArchiveTheme.INK_IVORY)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        addView(TextView(this@FilmDossierActivity).apply {
            text = dossier.shootingGuide; textSize = 14f; setTextColor(ArchiveTheme.INK_MUTED)
            setLineSpacing(5f * d, 1.04f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun buildStickyActionBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00090807, 0xeb090807.toInt(), ArchiveTheme.BG_OBSIDIAN))
        if (dossier.isLegendary) {
            addView(ctaButton(Icon.Kind.ROTATE3D, "3D 暗盒", ArchiveTheme.INK_IVORY, ArchiveTheme.SURFACE, ArchiveTheme.HAIRLINE) {
                open3DInspector()
            }, LinearLayout.LayoutParams(dp(118), dp(48)))
            addView(ctaButton(Icon.Kind.APERTURE, ctaShootLabel(), ArchiveTheme.INK_IVORY, ArchiveTheme.withAlpha(dossier.accentColor, 0.28f), dossier.accentColor) {
                loadLegendaryDirect()
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(10) })
        } else {
            addView(ctaButton(Icon.Kind.ROTATE3D, "3D 暗盒", ArchiveTheme.INK_IVORY, ArchiveTheme.SURFACE, ArchiveTheme.HAIRLINE) {
                open3DInspector()
            }, LinearLayout.LayoutParams(dp(118), dp(48)))
            addView(ctaButton(Icon.Kind.APERTURE, ctaShootLabel(), ArchiveTheme.BG_OBSIDIAN, ArchiveTheme.INK_IVORY, 0) {
                loadBuiltInStock()
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(10) })
        }
    }

    private fun ctaButton(icon: Icon.Kind, label: String, ink: Int, fill: Int, stroke: Int, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(fill); cornerRadius = 999f * d
                if (stroke != 0) setStroke(dp(1.1f), stroke)
            }
            isClickable = true; Style.pressable(this)
            addView(ImageView(this@FilmDossierActivity).apply { setImageDrawable(Icon(icon, ink, 1.9f)) },
                LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) })
            addView(TextView(this@FilmDossierActivity).apply {
                text = label; textSize = 14f; typeface = Typeface.create("sans-serif", Typeface.BOLD); setTextColor(ink)
            })
            setOnClickListener { onClick() }
        }

    private fun open3DInspector() {
        Haptics.tick(window.decorView)
        org.photoall.film.ui.PageMotion.start(this, Intent(this, Cartridge3DActivity::class.java).putExtra(Cartridge3DActivity.EXTRA_FILM, dossier.spriteKey))
    }

    private fun ctaShootLabel(): String =
        if (intent.getBooleanExtra(EXTRA_PICK_ONLY, false)) "应用到联机" else "装进相机拍摄"

    private fun loadLegendaryDirect() {
        val legFilm = ArchiveCatalog.legendaryFilmFor(dossier) ?: return
        if (intent.getBooleanExtra(EXTRA_PICK_ONLY, false)) {
            Haptics.confirm(window.decorView)
            setResult(RESULT_LOADED, Intent().putExtra(EXTRA_DOSSIER_ID, dossier.id).putExtra(EXTRA_TOAST, "已切换：${legFilm.name}"))
            finish()
            return
        }
        Recipe.clearFrom(this)
        Recipe.clearBlindBox(this)
        val kept = Recipe.loadFilm(store, legFilm)
        val msg = "已装入相机：${legFilm.name} ${legFilm.iso}" + (if (kept > 0) "（保留调参台 $kept 项）" else "")
        Haptics.confirm(window.decorView)
        setResult(RESULT_LOADED, Intent().putExtra(EXTRA_TOAST, msg).putExtra(EXTRA_OPEN_CAMERA, true))
        finish()
    }

    private fun loadBuiltInStock() {
        val idx = dossier.builtInIndex
        if (idx < 0) return
        if (intent.getBooleanExtra(EXTRA_PICK_ONLY, false)) {
            Haptics.confirm(window.decorView)
            setResult(RESULT_LOADED, Intent().putExtra(EXTRA_DOSSIER_ID, dossier.id).putExtra(EXTRA_TOAST, "已切换：${dossier.displayName}"))
            finish()
            return
        }
        Recipe.clearFrom(this)
        Recipe.clearBlindBox(this)
        val kept = Recipe.switchFilm(store) {
            store[Settings.FILM_ON] = 1f
            store["film"] = idx.toFloat()
            store[Settings.LAB] = 0f
            store[Settings.PRINT_ON] = if (dossier.isSlide || FilmLab.isPositive(idx)) 0f else 1f
        }
        val msg = "已装入相机：${dossier.displayName}" + (if (kept > 0) "（保留调参台 $kept 项）" else "")
        Haptics.confirm(window.decorView)
        setResult(RESULT_LOADED, Intent().putExtra(EXTRA_TOAST, msg).putExtra(EXTRA_OPEN_CAMERA, true))
        finish()
    }

    companion object {
        const val EXTRA_DOSSIER_ID = "dossier_id"
        const val EXTRA_PICK_ONLY = "pick_only"
        const val EXTRA_TOAST = "toast"
        const val EXTRA_OPEN_CAMERA = "open_camera"
        const val RESULT_LOADED = 101
    }
}
