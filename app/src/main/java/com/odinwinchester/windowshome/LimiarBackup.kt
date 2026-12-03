package com.odinwinchester.windowshome

import android.content.SharedPreferences
import org.json.JSONObject

internal const val BACKUP_LIMIT = 512 * 1024
internal const val PENDING_APPEARANCE_RESTORE = "pending_appearance_restore"

/** Portable settings. External URI grants and AppWidgetHost bindings cannot survive uninstall. */
internal object LimiarBackup {
    fun encode(tiles: List<Tile>, appearance: Map<String, *>): String = JSONObject()
        .put("format", 1)
        .put("layout", TileCodec.encode(tiles.filterNot { widgetId(it.app) != null }.map { it.copy(image = null) }))
        .put("appearance", JSONObject(appearance.filter { (key, value) -> validAppearance(key, value) }))
        .toString()

    fun validate(content: String): Pair<String, JSONObject> {
        val json = JSONObject(content)
        require(json.getInt("format") == 1)
        val tiles = TileCodec.decode(json.getString("layout"))
        require(tiles.all { widgetId(it.app) == null && it.image == null })
        val appearance = json.getJSONObject("appearance")
        require(appearance.keys().asSequence().all { validAppearance(it, appearance.get(it)) })
        return TileCodec.encode(tiles) to appearance
    }

    fun applyPending(prefs: SharedPreferences, appearance: SharedPreferences) {
        val pending = prefs.getString(PENDING_APPEARANCE_RESTORE, null) ?: return
        val json = JSONObject(pending)
        val editor = appearance.edit()
        appearance.all.filter { (key, value) -> validAppearance(key, value) }.keys.forEach { editor.remove(it) }
        editor.remove("board_photo")
        for (key in json.keys()) {
            val value = json.get(key)
            if (!validAppearance(key, value)) continue
            when (value) {
                is Int -> editor.putInt(key, value)
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
            }
        }
        if (editor.commit()) prefs.edit().remove(PENDING_APPEARANCE_RESTORE).apply()
    }

    private fun validAppearance(key: String, value: Any?): Boolean = when {
        key == "tile_color" || key == "home_background_color" -> value is Int
        key == "show_system_wallpaper" -> value is Boolean
        key == "shared_photo_sequence" -> value is String && SharedPhotoSequenceCodec.isValid(value)
        key == "home_opacity" || key.startsWith("opacity:") -> value is Int && value in 0..100
        key == "home_backdrop" || key.startsWith("backdrop:") -> value is String && BackdropMode.entries.any { it.name == value }
        key == "icon_style" -> value is String && AppIconStyle.entries.any { it.name == value }
        key.startsWith("icon_for:") -> value is String &&
            (value == AppIconStyle.ANDROID.name || MetroSymbol.entries.any { it.name == value })
        else -> false
    }
}
