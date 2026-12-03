package com.odinwinchester.windowshome

/**
 * Pure per-tile schedule for configured Live Tile movements.
 *
 * The interval is the settled time between transitions; duration is the
 * transition time itself. Keeping this separate from Android drawing lets the
 * sequence and timing be validated without a device.
 */
internal data class TileMotionSample(
    val effect: TileMotionEffect,
    val direction: TileMotionDirection,
    val step: Long,
    val progress: Float,
    val waitMillis: Long
) {
    val isTransitioning get() = progress in 0f..<1f
}

internal class TileMotionPlayback(
    private val tileId: String,
    private val config: TileMotionConfig
) {
    fun sample(elapsedMillis: Long): TileMotionSample {
        val elapsed = elapsedMillis.coerceAtLeast(0L)
        val cadence = config.intervalMillis + config.durationMillis
        val step = elapsed / cadence
        val position = elapsed % cadence
        val effect = config.effects[Math.floorMod(step, config.effects.size.toLong()).toInt()]
        val direction = if (config.direction == TileMotionDirection.AUTO) {
            AUTO_DIRECTIONS[Math.floorMod(tileId.hashCode(), AUTO_DIRECTIONS.size)]
        } else config.direction

        if (position < config.intervalMillis) {
            return TileMotionSample(effect, direction, step, 0f, config.intervalMillis - position)
        }

        val linear = ((position - config.intervalMillis).toFloat() / config.durationMillis)
            .coerceIn(0f, 1f)
        val eased = linear * linear * (3f - 2f * linear)
        return TileMotionSample(effect, direction, step, eased, 16L)
    }

    private companion object {
        val AUTO_DIRECTIONS = listOf(
            TileMotionDirection.LEFT, TileMotionDirection.RIGHT,
            TileMotionDirection.UP, TileMotionDirection.DOWN,
            TileMotionDirection.UP_LEFT, TileMotionDirection.UP_RIGHT,
            TileMotionDirection.DOWN_LEFT, TileMotionDirection.DOWN_RIGHT
        )
    }
}
