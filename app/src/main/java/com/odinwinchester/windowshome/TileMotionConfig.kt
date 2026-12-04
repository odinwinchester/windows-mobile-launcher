package com.odinwinchester.windowshome

import org.json.JSONArray
import org.json.JSONObject

/**
 * Explicit per-tile animation preferences. When no value is stored, the renderer
 * supplies a stable automatic profile for ordinary app tiles.
 */
enum class TileMotionEffect {
    FLIP, PEEK, CYCLE, SLIDE, DIAGONAL, FADE, ZOOM
}

enum class TileMotionDirection {
    AUTO, LEFT, RIGHT, UP, DOWN, UP_LEFT, UP_RIGHT, DOWN_LEFT, DOWN_RIGHT
}

data class TileMotionConfig(
    val effects: List<TileMotionEffect> = listOf(TileMotionEffect.FLIP),
    val direction: TileMotionDirection = TileMotionDirection.AUTO,
    val durationMillis: Long = 560L,
    val intervalMillis: Long = 6_500L,
    val sharedPhotoHoldMillis: Long = 3_000L,
    val photoExitEffects: List<TileMotionEffect> = listOf(TileMotionEffect.FLIP)
) {
    init {
        require(effects.isNotEmpty() && effects.distinct().size == effects.size)
        require(photoExitEffects.isNotEmpty() && photoExitEffects.distinct().size == photoExitEffects.size)
        require(durationMillis in MIN_DURATION..MAX_DURATION)
        require(intervalMillis in MIN_INTERVAL..MAX_INTERVAL)
        require(sharedPhotoHoldMillis in MIN_PHOTO_HOLD..MAX_PHOTO_HOLD)
    }

    internal fun toJson(): JSONObject = JSONObject()
        .put("effects", JSONArray().apply { effects.forEach { put(it.name) } })
        .put("direction", direction.name)
        .put("duration_ms", durationMillis)
        .put("interval_ms", intervalMillis)
        .put("shared_photo_hold_ms", sharedPhotoHoldMillis)
        .put("photo_exit_effects", JSONArray().apply { photoExitEffects.forEach { put(it.name) } })

    companion object {
        /** Stable, size-aware automatic motion profile; no user configuration is required. */
        fun automaticFor(tile: Tile): TileMotionConfig {
            val sizeEffects = when (tile.size) {
                Size.SMALL -> listOf(
                    TileMotionEffect.SLIDE, TileMotionEffect.FADE, TileMotionEffect.ZOOM
                )
                Size.MEDIUM -> listOf(
                    TileMotionEffect.FLIP, TileMotionEffect.PEEK, TileMotionEffect.CYCLE
                )
                Size.MEDIUM_WIDE -> listOf(
                    TileMotionEffect.DIAGONAL, TileMotionEffect.SLIDE, TileMotionEffect.FADE
                )
                Size.MEDIUM_LARGE -> listOf(
                    TileMotionEffect.FLIP, TileMotionEffect.DIAGONAL, TileMotionEffect.ZOOM
                )
                Size.WIDE -> listOf(
                    TileMotionEffect.SLIDE, TileMotionEffect.DIAGONAL, TileMotionEffect.CYCLE
                )
                Size.LARGE -> listOf(
                    TileMotionEffect.FLIP, TileMotionEffect.CYCLE, TileMotionEffect.ZOOM
                )
                Size.FULL_WIDE -> listOf(
                    TileMotionEffect.PEEK, TileMotionEffect.SLIDE, TileMotionEffect.FADE
                )
                Size.FULL_LARGE -> listOf(
                    TileMotionEffect.FLIP, TileMotionEffect.DIAGONAL,
                    TileMotionEffect.CYCLE, TileMotionEffect.ZOOM
                )
            }
            val offset = Math.floorMod(tile.id.hashCode(), sizeEffects.size)
            val order = sizeEffects.drop(offset) + sizeEffects.take(offset)
            val duration = when (tile.size) {
                Size.SMALL -> 420L
                Size.MEDIUM -> 520L
                Size.MEDIUM_WIDE -> 580L
                Size.MEDIUM_LARGE -> 620L
                Size.WIDE -> 660L
                Size.LARGE -> 720L
                Size.FULL_WIDE -> 760L
                Size.FULL_LARGE -> 820L
            }
            val interval = 6_500L + Math.floorMod(tile.id.hashCode(), 1_501).toLong()
            return TileMotionConfig(
                effects = order,
                direction = TileMotionDirection.AUTO,
                durationMillis = duration,
                intervalMillis = interval
            )
        }

        const val MIN_DURATION = 120L
        const val MAX_DURATION = 6_000L
        const val MIN_INTERVAL = 1_000L
        const val MAX_INTERVAL = 120_000L
        const val MIN_PHOTO_HOLD = 500L
        const val MAX_PHOTO_HOLD = 15_000L

        internal fun fromJson(json: JSONObject): TileMotionConfig {
            fun effects(key: String, fallback: List<TileMotionEffect>): List<TileMotionEffect> {
                val array = json.optJSONArray(key) ?: return fallback
                return (0 until array.length()).map { TileMotionEffect.valueOf(array.getString(it)) }
            }

            return TileMotionConfig(
                effects = effects("effects", listOf(TileMotionEffect.FLIP)),
                direction = TileMotionDirection.valueOf(
                    json.optString("direction", TileMotionDirection.AUTO.name)
                ),
                durationMillis = json.optLong("duration_ms", 560L),
                intervalMillis = json.optLong("interval_ms", 6_500L),
                sharedPhotoHoldMillis = json.optLong("shared_photo_hold_ms", 3_000L),
                photoExitEffects = effects("photo_exit_effects", listOf(TileMotionEffect.FLIP))
            )
        }
    }

}

/**
 * Resolves the automatic fallback without changing persisted legacy layouts.
 * Explicit motion always wins; ordinary app tiles animate only when they have
 * no live notification content to show.
 */
internal object TileMotionPolicy {
    fun resolve(tile: Tile, canDecorate: Boolean, hasLiveContent: Boolean): TileMotionConfig? {
        if (tile.kind != Kind.APP || !canDecorate || hasLiveContent) return null
        return tile.motion ?: TileMotionConfig.automaticFor(tile)
    }
}

