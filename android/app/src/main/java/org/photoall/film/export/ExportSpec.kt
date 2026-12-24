package org.photoall.film.export

import android.content.Context
import android.graphics.ColorSpace
import org.json.JSONObject

/** The file a develop leaves as: its format, the colour space it is written in, and (TIFF) a JPEG beside it. */
data class ExportSpec(
    val format: Format = Format.JPEG,
    val space: Space = Space.SRGB,
    /** TIFF only: the same picture as an sRGB JPEG too, for the phone's album (Android reads no TIFF). */
    val withJpeg: Boolean = true,
) {
    enum class Format(val label: String, val extension: String, val mime: String, val about: String) {
        JPEG("JPEG", "jpg", "image/jpeg", "体积小，哪里都能打开；支持 EDR 高光"),
        PNG("PNG", "png", "image/png", "8 位无损，画质不再压缩；不带 EDR"),
        TIFF("TIFF 16 位", "tif", "image/tiff", "16 位无压缩，留给电脑继续调色；手机相册大多打不开"),
    }

    enum class Space(val label: String, val named: ColorSpace.Named, val about: String) {
        SRGB("sRGB", ColorSpace.Named.SRGB, "最通用，发社交平台选它"),
        P3("Display P3", ColorSpace.Named.DISPLAY_P3, "色域更宽，手机和苹果屏幕上更鲜亮"),
        ADOBE("Adobe RGB", ColorSpace.Named.ADOBE_RGB, "给印刷和专业修图用；JPEG 不带 EDR"),
    }

    /** Needs the engine's own 16-bit output: a TIFF, or any space wider than sRGB. */
    val deep: Boolean get() = format == Format.TIFF || space != Space.SRGB

    /** The gain map only goes where a file can carry it. */
    val edr: Boolean get() = format == Format.JPEG && space != Space.ADOBE

    val summary: String get() = format.name + " · " + space.label + if (format == Format.TIFF && withJpeg) " + JPEG" else ""

    fun toJson(): JSONObject = JSONObject().put("format", format.name).put("space", space.name).put("jpeg", withJpeg)

    fun keep(context: Context) =
        context.getSharedPreferences("import_tune", Context.MODE_PRIVATE).edit().putString(KEY, toJson().toString()).apply()

    companion object {
        private const val KEY = "export"

        fun of(o: JSONObject) = ExportSpec(
            Format.entries.firstOrNull { it.name == o.optString("format") } ?: Format.JPEG,
            Space.entries.firstOrNull { it.name == o.optString("space") } ?: Space.SRGB,
            o.optBoolean("jpeg", true))

        /** The one last chosen. */
        fun last(context: Context): ExportSpec = runCatching {
            of(JSONObject(context.getSharedPreferences("import_tune", Context.MODE_PRIVATE).getString(KEY, null)!!))
        }.getOrDefault(ExportSpec())
    }
}
