package org.photoall.film.settings

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** Bridges LUTs authored in LUT Atelier directly into the camera shooting screen's 「我的」 LUT category. */
object StudioLuts {
    @JvmStatic @Synchronized fun enable(context: Context, uri: Uri): Boolean = runCatching {
        require(uri.scheme == "content")
        val length = context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1
        require(length in 1..16_777_216)
        val uriText = uri.toString()
        val seen = context.getSharedPreferences("studio_camera_luts", Context.MODE_PRIVATE)
        LutLibrary.load(context)
        val cachedId = seen.getString(uriText, null)
        val existing = if (cachedId != null) LutLibrary.indexOf(cachedId) else 0
        val index = if (existing > 0) existing else LutLibrary.importCube(context, uri, "我的 LUT", LutLibrary.Input.DISPLAY)
        val id = LutLibrary.id(index)
        require(index > 0 && id != null)
        seen.edit().putString(uriText, id).apply()
        activate(context, index)
        true
    }.getOrDefault(false)

    /**
     * Imports a baked 3D .cube string straight from LUT Atelier into 「我的」 LUTs
     * (updating in-place if the same title already exists) and activates it for shooting.
     * Returns the saved display label, or null on failure.
     */
    @JvmStatic @Synchronized fun importFromAtelier(context: Context, title: String, cubeText: String): String? = runCatching {
        require(cubeText.length in 64..16_777_216)
        val cleanName = title.trim().ifBlank { "我的 LUT" }
        val index = LutLibrary.importCubeText(
            context = context,
            cubeText = cubeText,
            fallbackName = cleanName,
            input = LutLibrary.Input.DISPLAY,
            replaceSameName = true,
        )
        require(index > 0)
        activate(context, index)
        LutLibrary.name(index)
    }.getOrNull()

    /** The LUTs the camera offers, in its order, for the photo editor: [{id, label, group, fav}]; null when unreadable. */
    @JvmStatic fun listJson(context: Context): ByteArray? = runCatching {
        LutLibrary.load(context)
        val out = JSONArray()
        for (i in LutLibrary.listed(context)) out.put(JSONObject()
            .put("id", LutLibrary.id(i)).put("label", LutLibrary.name(i)).put("group", LutLibrary.group(i))
            .put("fav", LutLibrary.isFavourite(context, i)))
        out.toString().toByteArray()
    }.getOrNull()

    /** The 33^3 RGB8 table of the LUT with this id, or null when there is none (any more). */
    @JvmStatic fun table(context: Context, id: String?): ByteArray? = runCatching {
        LutLibrary.load(context)
        LutLibrary.table(context, LutLibrary.indexOf(id!!))
    }.getOrNull()

    private fun activate(context: Context, index: Int) {
        val store = SettingsStore(context)
        store[Settings.LUT] = index.toFloat()
        store[Settings.LUT_ON] = 1f
        if (store[Settings.LUT_STRENGTH] <= 0.01f) {
            store[Settings.LUT_STRENGTH] = 1f
        }
    }
}
