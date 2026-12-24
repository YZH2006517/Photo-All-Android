package org.photoall.film.archive

/**
 * Official manufacturer datasheet figures, tables, publication names, and PDF links
 * for all 31 films (11 legendary recipes + 20 distinct built-in film stocks; Portra 800
 * push variants share Kodak E-4040). Mirrors iOS `PADatasheets` verbatim.
 */
data class DatasheetSheet(
    val figures: List<Pair<String, String>>,
    val rows: List<Pair<String, String>>,
    val source: String,
    val url: String,
)

object ArchiveDatasheets {
    fun sheetFor(d: FilmDossier): DatasheetSheet? {
        val raw = d.builtInRaw
        if (raw != null) return byStock[raw.lowercase()]
        return byDossier[d.id]
    }

    private val byDossier: Map<String, DatasheetSheet> = mapOf(
        "kodak-portra-400nc" to DatasheetSheet(
            figures = listOf("400" to "ISO", "100" to "钨丝灯 EI", "10 s" to "内无需补偿"),
            rows = listOf(
                "感光度" to "ISO 400（日光）",
                "钨丝灯 3200K" to "80A 滤镜，EI 100",
                "长曝光" to "1/10000–10 秒无需补偿",
                "冲洗" to "C-41",
                "手册反差" to "绿层约 0.55",
            ),
            source = "Kodak E-190（第三方存档）",
            url = "https://125px.com/docs/unsorted/kodak/e190.pdf",
        ),
        "fuji-natura-1600" to DatasheetSheet(
            figures = listOf("1600" to "ISO", "7" to "rms 颗粒度", "400" to "钨丝灯 ISO"),
            rows = listOf(
                "感光度" to "ISO 1600（日光）",
                "钨丝灯 3200K" to "LBB-12（80A），ISO 400",
                "颗粒度" to "rms 7",
                "长曝光" to "1/4000–2 秒无需补偿；4 秒 +2/3 档",
                "冲洗" to "C-41（CN-16）",
            ),
            source = "富士 NATURA 1600 製品情報（日文）",
            url = "https://asset.fujifilm.com/www/jp/files/2024-04/96b634a89ec6a5abda6b70437f4d75a4/datasheet_natura1600_01.pdf",
        ),
        "fuji-velvia-50" to DatasheetSheet(
            figures = listOf("50" to "ISO", "9" to "rms 颗粒度", "2.2" to "手册反差"),
            rows = listOf(
                "感光度" to "ISO 50（日光）",
                "钨丝灯 3200K" to "LBB-12（80A），ISO 16",
                "颗粒度" to "rms 9",
                "长曝光" to "1/4000–1 秒无需补偿；4 秒起需补偿",
                "冲洗" to "E-6（CR-56）",
            ),
            source = "富士 Velvia 50 製品情報（日文）",
            url = "https://asset.fujifilm.com/www/jp/files/2024-04/7d7888aab11c548b2acd50f0fee9e504/datasheet_velvia50_01.pdf",
        ),
        "cinestill-800t" to DatasheetSheet(
            figures = listOf("800" to "推荐 EI", "500" to "500T 手册 EI", "3200K" to "色温"),
            rows = listOf(
                "底片" to "Kodak Vision3 500T 去 Remjet",
                "500T 钨丝灯" to "EI 500",
                "500T 日光" to "85 滤镜，EI 320",
                "长曝光" to "1/1000–1 秒无需补偿",
                "冲洗" to "C-41（原片 ECN-2）",
            ),
            source = "Kodak H-1-5219（Vision3 500T）",
            url = "https://www.kodak.com/content/products-brochures/Film/VISION3-500T-Color-Negative-Film-7219-TECHNICAL-DATA.pdf",
        ),
        "cinestill-400d" to DatasheetSheet(
            figures = listOf("400" to "推荐 EI", "250" to "250D 手册 EI", "5500K" to "色温"),
            rows = listOf(
                "底片模拟依据" to "Kodak Vision3 250D",
                "250D 日光" to "EI 250",
                "250D 钨丝灯" to "80A 滤镜，EI 64",
                "长曝光" to "1/1000–1 秒无需补偿",
                "冲洗" to "C-41",
            ),
            source = "Kodak H-1-5207（Vision3 250D，2022.03）",
            url = "https://www.kodak.com/content/products-brochures/Film/VISION3-250D-Technical-Data-EN.pdf",
        ),
        "ilford-hp5-plus" to DatasheetSheet(
            figures = listOf("400" to "ISO", "3200" to "最高 EI", "½ s" to "内无需补偿"),
            rows = listOf(
                "感光度" to "ISO 400/27°",
                "可用 EI" to "400–3200",
                "长曝光" to "超过 ½ 秒按 Ta = Tm^1.31",
                "片基" to "135：0.125 mm 醋酸",
                "冲洗" to "黑白负片（ID-11、DD-X 等）",
            ),
            source = "Ilford HP5 Plus（2018.11）",
            url = "https://www.ilfordphoto.com/amfile/file/download/file/1903/product/691",
        ),
        "ilford-delta-3200" to DatasheetSheet(
            figures = listOf("1000" to "ISO", "3200" to "推荐 EI", "0.6" to "手册反差"),
            rows = listOf(
                "ISO 感光度" to "1000/31°（ID-11）",
                "推荐 EI" to "3200（1600–6400）",
                "长曝光" to "超过 ½ 秒按 Ta = Tm^1.33",
                "片基" to "135：0.125 mm 醋酸",
                "冲洗" to "DD-X、Microphen、ID-11",
            ),
            source = "Ilford Delta 3200（2025.06）",
            url = "https://www.ilfordphoto.com/amfile/file/download/file/1913/product/682",
        ),
        "fuji-acros-100-ii" to DatasheetSheet(
            figures = listOf("100" to "ISO", "7" to "rms 颗粒度", "200" to "线/mm"),
            rows = listOf(
                "感光度" to "ISO 100/21°",
                "颗粒度" to "rms 7",
                "分辨率" to "60 线/mm（1.6:1）· 200 线/mm（1000:1）",
                "长曝光" to "120 秒内无需补偿",
                "光谱" to "450–640 nm 持平，650 nm 后截止",
                "冲洗" to "D-76 20°C 7¼ 分钟（Ḡ 约 0.58）",
            ),
            source = "Fujifilm AF3-0258E（Acros II 135）",
            url = "https://asset.fujifilm.com/www/us/files/2020-08/73080443d0289b1a7b116add14a9bdfc/films_neopan100acros2_135_01_0.pdf",
        ),
        "kodak-trix-400tx" to DatasheetSheet(
            figures = listOf("400" to "ISO", "17" to "rms 颗粒度", "0.56" to "CI"),
            rows = listOf(
                "感光度" to "ISO 400",
                "颗粒度" to "rms 17",
                "手册反差" to "CI 0.56",
                "迫冲" to "EI 1600 / 3200",
                "冲洗" to "D-76、XTOL、HC-110",
            ),
            source = "Kodak F-4017",
            url = "https://kodakprofessional.com/sites/default/files/wysiwyg/film/f4017_trix_320400.pdf",
        ),
        "agfa-vista-200" to DatasheetSheet(
            figures = listOf("200" to "ISO", "50" to "钨丝灯 ISO", "2 s" to "内无需补偿"),
            rows = listOf(
                "感光度" to "ISO 200（日光）",
                "钨丝灯 3200K" to "80A 滤镜，ISO 50",
                "长曝光" to "1/4000–2 秒无需补偿",
                "片基" to "TAC 122 μm",
                "冲洗" to "C-41（AP70 / CN-16）",
            ),
            source = "AgfaPhoto Vista plus 200（经销商存档）",
            url = "https://www.macodirect.de/media/pdf/3f/dc/5e/APV2011_Datenblatt_e.pdf",
        ),
        "harman-phoenix-200" to DatasheetSheet(
            figures = listOf("200" to "ISO", "160" to "常用 EI", "1 s" to "内无需补偿"),
            rows = listOf(
                "感光度" to "ISO 200/24°（EI 100–200）",
                "长曝光" to "超过 1 秒按 Ta = Tm^1.31",
                "片基" to "0.125 mm 醋酸",
                "橙色遮罩" to "无",
                "迫冲" to "不建议",
            ),
            source = "HARMAN Phoenix 200（2024.09）",
            url = "https://www.harmanphoto.co.uk/amfile/file/download/file/1963/product/2143/",
        ),
    )

    private val byStock: Map<String, DatasheetSheet> = run {
        val p800 = DatasheetSheet(
            figures = listOf("800" to "ISO", "48" to "PGI 颗粒度", "3200" to "迫冲 EI"),
            rows = listOf(
                "感光度" to "ISO 800（日光）",
                "钨丝灯 3200K" to "80A 滤镜，EI 200",
                "颗粒度" to "PGI 48（135 印 4×6）",
                "迫冲" to "EI 1600 / 3200",
                "长曝光" to "1/10000–1 秒无需补偿",
                "片基" to "ESTAR 0.10 mm",
            ),
            source = "Kodak E-4040（2025.01）",
            url = "https://www.kodakprofessional.com/sites/default/files/2025-07/e4040.pdf",
        )
        fun kodakNeg(iso: String, tung: String, pgi: String, src: String, url: String) = DatasheetSheet(
            figures = listOf(iso to "ISO", pgi to "PGI 颗粒度", tung to "钨丝灯 EI"),
            rows = listOf(
                "感光度" to "ISO $iso（日光）",
                "钨丝灯 3200K" to "80A 滤镜，EI $tung",
                "颗粒度" to "PGI $pgi（135 印 4×6）",
                "长曝光" to "1/10000–1 秒无需补偿",
                "冲洗" to "C-41",
                "片基" to "ESTAR 0.10 mm",
            ),
            source = src,
            url = url,
        )
        fun fujiNeg(iso: String, tung: String, src: String, url: String) = DatasheetSheet(
            figures = listOf(iso to "ISO", "4" to "rms 颗粒度", "125" to "线/mm"),
            rows = listOf(
                "感光度" to "ISO $iso（日光）",
                "钨丝灯 3200K" to tung,
                "颗粒度" to "rms 4",
                "分辨率" to "50 线/mm（1.6:1）· 125 线/mm（1000:1）",
                "长曝光" to "1/4000–2 秒无需补偿；4 秒起需补偿",
                "片基" to "TAC 122 μm",
            ),
            source = src,
            url = url,
        )
        fun vision(
            main: Pair<String, String>,
            other: Pair<String, String>,
            fig: List<Pair<String, String>>,
            base: String,
            src: String,
            url: String,
        ) = DatasheetSheet(
            figures = fig,
            rows = listOf(main, other, "长曝光" to "1/1000–1 秒无需补偿", "冲洗" to "ECN-2", "片基" to base),
            source = src,
            url = url,
        )

        mapOf(
            "kodak gold 200" to kodakNeg(
                "200", "50", "44", "Kodak E-7022（2023.06）",
                "https://www.kodakprofessional.com/sites/default/files/wysiwyg/pro/resources/E7022%20Gold%20tech%20sheet.pdf",
            ),
            "kodak ultramax 400" to DatasheetSheet(
                figures = listOf("400" to "ISO", "46" to "PGI 颗粒度", "C-41" to "冲洗"),
                rows = listOf(
                    "感光度" to "ISO 400/27°",
                    "颗粒度" to "PGI 46（135 印 4×6）",
                    "长曝光" to "1/10000–1 秒无需补偿",
                    "冲洗" to "C-41",
                ),
                source = "Kodak E-7023（2016.02）",
                url = "https://www.kodakprofessional.com/sites/default/files/wysiwyg/pro/resources/E7023_max_400.pdf",
            ),
            "kodak ektar 100" to DatasheetSheet(
                figures = listOf("100" to "ISO", "<25" to "PGI 颗粒度", "25" to "钨丝灯 EI"),
                rows = listOf(
                    "感光度" to "ISO 100（日光）",
                    "钨丝灯 3200K" to "80A 滤镜，EI 25",
                    "颗粒度" to "PGI 低于 25（135 印 4×6）",
                    "长曝光" to "1/10000–1 秒无需补偿",
                    "冲洗" to "C-41",
                    "片基" to "ESTAR 0.10 mm",
                ),
                source = "Kodak E-4046（2025.01）",
                url = "https://www.kodakprofessional.com/sites/default/files/2025-07/e4046.pdf",
            ),
            "kodak portra 160" to kodakNeg(
                "160", "40", "28", "Kodak E-4051（2025.01）",
                "https://www.kodakprofessional.com/sites/default/files/2025-07/e4051.pdf",
            ),
            "kodak portra 400" to kodakNeg(
                "400", "100", "37", "Kodak E-4050（2025.01）",
                "https://www.kodakprofessional.com/sites/default/files/2025-07/e4050.pdf",
            ),
            "kodak portra 800" to p800,
            "kodak portra 800 push 1" to p800,
            "kodak portra 800 push 2" to p800,
            "fujifilm c200" to fujiNeg(
                "200", "80A 滤镜，ISO 50", "Fujifilm AF3-0249E",
                "https://asset.fujifilm.com/www/uk/files/2019-09/cce1e1943550fc3e76c22411066f0100/films_c200_datasheet_01.pdf",
            ),
            "fujifilm xtra 400" to fujiNeg(
                "400", "80A 滤镜，ISO 100", "Fujifilm AF3-0217E",
                "https://asset.fujifilm.com/www/uk/files/2019-09/af234c58ab3d3b67b41cde22b1155309/films_superia-xtra400_datasheet_01.pdf",
            ),
            "fujifilm pro 400h" to DatasheetSheet(
                figures = listOf("400" to "ISO", "4" to "rms 颗粒度", "125" to "线/mm"),
                rows = listOf(
                    "感光度" to "ISO 400（日光）",
                    "感色层" to "含第 4 感色层",
                    "颗粒度" to "rms 4",
                    "分辨率" to "50 线/mm（1.6:1）· 125 线/mm（1000:1）",
                    "长曝光" to "4 秒起需补偿；超过 16 秒不建议",
                    "片基" to "TAC 122 μm（135）",
                ),
                source = "Fujifilm AF3-176E",
                url = "https://asset.fujifilm.com/www/uk/files/2019-09/d68b00b13f1b6234629342317be9cf2b/films_pro-400h_datasheet_01.pdf",
            ),
            "kodak vision3 50d" to vision(
                "日光 5500K" to "EI 50",
                "钨丝灯 3200K" to "80A 滤镜，EI 12",
                listOf("50" to "日光 EI", "12" to "钨丝灯 EI", "ECN-2" to "冲洗"),
                "醋酸片基 + Remjet",
                "Kodak H-1-5203（2022.03）",
                "https://www.kodak.com/content/products-brochures/Film/VISION3_50D_5203_TI-2657_Technical-Data_EN.pdf",
            ),
            "kodak vision3 250d" to vision(
                "日光 5500K" to "EI 250",
                "钨丝灯 3200K" to "80A 滤镜，EI 64",
                listOf("250" to "日光 EI", "64" to "钨丝灯 EI", "ECN-2" to "冲洗"),
                "醋酸片基 + Remjet",
                "Kodak H-1-5207（2022.03）",
                "https://www.kodak.com/content/products-brochures/Film/VISION3-250D-Technical-Data-EN.pdf",
            ),
            "kodak vision3 200t" to vision(
                "钨丝灯 3200K" to "EI 200",
                "日光" to "85 滤镜，EI 125",
                listOf("200" to "钨丝灯 EI", "125" to "日光 EI", "ECN-2" to "冲洗"),
                "醋酸片基 + 防光晕底层",
                "Kodak H-1-5213（2026.03）",
                "https://www.kodak.com/content/products-brochures/motion-picture/KODAK-VISION3-200T-5213-7213-technical-information.pdf",
            ),
            "kodak vision3 500t" to vision(
                "钨丝灯 3200K" to "EI 500",
                "日光" to "85 滤镜，EI 320",
                listOf("500" to "钨丝灯 EI", "320" to "日光 EI", "ECN-2" to "冲洗"),
                "醋酸片基 + Remjet",
                "Kodak H-1-5219",
                "https://www.kodak.com/content/products-brochures/Film/VISION3-500T-Color-Negative-Film-7219-TECHNICAL-DATA.pdf",
            ),
            "kodak verita 200d" to DatasheetSheet(
                figures = listOf("200" to "日光 EI", "1 s" to "内无需补偿", "ECN-2" to "冲洗"),
                rows = listOf(
                    "日光 5500K" to "EI 200",
                    "长曝光" to "1/1000–1 秒无需补偿",
                    "冲洗" to "ECN-2",
                    "片基" to "醋酸片基 + 防光晕底层",
                ),
                source = "Kodak H-1-5206（2026.04）",
                url = "https://www.kodak.com/content/pdfs/motion/KODAK-VERITA-200D-5206-7206-technical-information.pdf",
            ),
            "kodak kodachrome 64 (positive)" to DatasheetSheet(
                figures = listOf("64" to "ISO", "10" to "rms 颗粒度", "2.0" to "手册反差"),
                rows = listOf(
                    "感光度" to "ISO 64（日光）",
                    "钨丝灯 3200K" to "80A 滤镜，EI 16",
                    "颗粒度" to "rms 10",
                    "长曝光" to "1/10 秒 +1/3 档并加 CC05R；1 秒起不建议",
                    "冲洗" to "K-14（不建议迫冲）",
                ),
                source = "Kodak E-55（2009.06，第三方存档）",
                url = "https://125px.com/docs/film/kodak/e55-2009_06.pdf",
            ),
            "kodak ektachrome 100 (positive)" to DatasheetSheet(
                figures = listOf("100" to "ISO", "8" to "rms 颗粒度", "10 s" to "内无需补偿"),
                rows = listOf(
                    "感光度" to "ISO 100（日光）",
                    "钨丝灯 3200K" to "80A 滤镜，EI 25",
                    "颗粒度" to "rms 8",
                    "长曝光" to "1/10000–10 秒无需补偿；120 秒加 CC10R",
                    "冲洗" to "E-6（可迫冲 1 档至 EI 200）",
                ),
                source = "Kodak E-4000（2018.08）",
                url = "https://www.kodakprofessional.com/sites/default/files/wysiwyg/pro/resources/e4000_ektachrome_100.pdf",
            ),
            "fujifilm provia 100f (positive)" to DatasheetSheet(
                figures = listOf("100" to "ISO", "8" to "rms 颗粒度", "140" to "线/mm"),
                rows = listOf(
                    "感光度" to "ISO 100/21°",
                    "钨丝灯 3200K" to "80A 滤镜，ISO 32",
                    "颗粒度" to "rms 8",
                    "分辨率" to "60 线/mm（1.6:1）· 140 线/mm（1000:1）",
                    "长曝光" to "1/4000–128 秒无需补偿",
                    "片基" to "TAC 127 μm（135）",
                ),
                source = "Fujifilm AF3-036E",
                url = "https://asset.fujifilm.com/www/uk/files/2019-09/4ca5dfc19ecbea6b26c635b5079d6ff3/films_provia-100f_datasheet_01.pdf",
            ),
            "fujifilm velvia 100 (positive)" to DatasheetSheet(
                figures = listOf("100" to "ISO", "8" to "rms 颗粒度", "160" to "线/mm"),
                rows = listOf(
                    "感光度" to "ISO 100/21°",
                    "钨丝灯 3200K" to "80A 滤镜，ISO 32",
                    "颗粒度" to "rms 8",
                    "分辨率" to "80 线/mm（1.6:1）· 160 线/mm（1000:1）",
                    "冲洗" to "E-6（CR-56）",
                    "片基" to "TAC 127 μm（135）",
                ),
                source = "Fujifilm AF3-202E",
                url = "https://asset.fujifilm.com/www/uk/files/2019-09/0eb6f2c8057e9e186e6975edf8d493ae/films_velvia-100_datasheet_01.pdf",
            ),
            "kodak double-x (b/w)" to DatasheetSheet(
                figures = listOf("250" to "日光 EI", "14" to "rms 颗粒度", "100" to "线/mm"),
                rows = listOf(
                    "日光" to "EI 250",
                    "钨丝灯 3200K" to "EI 200",
                    "颗粒度" to "rms 14",
                    "分辨率" to "32 线/mm（1.6:1）· 100 线/mm（1000:1）",
                    "长曝光" to "1/10000–1 秒无需补偿",
                    "冲洗" to "D-96，控制 γ 0.65–0.70",
                ),
                source = "Kodak H-1-5222（2022.03）",
                url = "https://www.kodak.com/content/products-brochures/Film/DOUBLEX-Technical-Data-EN.pdf",
            ),
            "kodak tri-x (b/w, positive)" to DatasheetSheet(
                figures = listOf("200" to "日光 EI", "160" to "钨丝灯 EI", "1 s" to "内无需补偿"),
                rows = listOf(
                    "日光" to "EI 200",
                    "钨丝灯 3200K" to "EI 160",
                    "长曝光" to "1/1000–1 秒无需补偿",
                    "冲洗" to "黑白反转（二次曝光 800 fc·s）",
                    "片基" to "灰色醋酸片基 + 防光晕底层",
                ),
                source = "Kodak H-1-7266（2022.03）",
                url = "https://www.kodak.com/content/products-brochures/Film/TRI-X-7266-Technical-Data-EN.pdf",
            ),
        )
    }
}
