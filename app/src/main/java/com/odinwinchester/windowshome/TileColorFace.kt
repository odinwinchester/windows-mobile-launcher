package com.odinwinchester.windowshome

import org.json.JSONArray
import org.json.JSONObject

enum class TileColorLayout {
    GEOMETRIC
}

/** The colored reverse face of a Live Tile. Colors are distributed geometrically. */
data class TileColorFace(
    val colors: List<Int>,
    val layout: TileColorLayout = TileColorLayout.GEOMETRIC
) {
    init {
        require(colors.size >= 2)
        require(colors.distinct().size == colors.size)
    }

    internal fun toJson(): JSONObject = JSONObject()
        .put("layout", layout.name)
        .put("colors", JSONArray().apply { colors.forEach { color -> put(color) } })

    companion object {
        internal fun fromJson(json: JSONObject): TileColorFace {
            val colors = json.getJSONArray("colors")
            return TileColorFace(
                colors = (0 until colors.length()).map { index -> colors.getInt(index) },
                layout = TileColorLayout.valueOf(
                    json.optString("layout", TileColorLayout.GEOMETRIC.name)
                )
            )
        }
    }
}
