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
    val waitMillis: Long,
    val isTransitioning: Boolean
)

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
            return TileMotionSample(effect, direction, step, 0f, config.intervalMillis - position, false)
        }

        val linear = ((position - config.intervalMillis).toFloat() / config.durationMillis)
            .coerceIn(0f, 1f)
        val eased = linear * linear * (3f - 2f * linear)
        return TileMotionSample(effect, direction, step, eased, 16L, true)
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


/** Canvas-space transform for a configured app-tile transition. */
internal data class TileMotionTransform(
    val translationX: Float = 0f,
    val translationY: Float = 0f,
    val alpha: Float = 1f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotationY: Float = 0f
) {
    companion object {
        fun calculate(sample: TileMotionSample, width: Float, height: Float): TileMotionTransform {
            val p = sample.progress.coerceIn(0f, 1f)
            val remaining = 1f - p
            val (dx, dy) = when (sample.direction) {
                TileMotionDirection.LEFT -> -width to 0f
                TileMotionDirection.RIGHT -> width to 0f
                TileMotionDirection.UP -> 0f to -height
                TileMotionDirection.DOWN -> 0f to height
                TileMotionDirection.UP_LEFT -> -width to -height
                TileMotionDirection.UP_RIGHT -> width to -height
                TileMotionDirection.DOWN_LEFT -> -width to height
                TileMotionDirection.DOWN_RIGHT -> width to height
                TileMotionDirection.AUTO -> 0f to height
            }
            return when (sample.effect) {
                TileMotionEffect.FLIP -> TileMotionTransform(rotationY = 180f * remaining)
                TileMotionEffect.PEEK -> TileMotionTransform(translationY = height * remaining)
                TileMotionEffect.CYCLE -> TileMotionTransform(translationY = -height * remaining)
                TileMotionEffect.SLIDE -> TileMotionTransform(dx * remaining, dy * remaining)
                TileMotionEffect.DIAGONAL -> TileMotionTransform(
                    (if (dx == 0f) width else dx) * remaining,
                    (if (dy == 0f) height else dy) * remaining
                )
                TileMotionEffect.FADE -> TileMotionTransform(alpha = p)
                TileMotionEffect.ZOOM -> TileMotionTransform(
                    scaleX = .72f + .28f * p,
                    scaleY = .72f + .28f * p
                )
            }
        }
    }
}


/** Stable solid reverse-face colors used by the optional Multicolor theme. */
internal fun multicolorEffectFaceColor(effect: TileMotionEffect): Int = when (effect) {
    TileMotionEffect.FLIP -> 0xff60a917.toInt()      // Lumia green
    TileMotionEffect.PEEK -> 0xffaa00ff.toInt()      // Lumia violet
    TileMotionEffect.CYCLE -> 0xff0050ef.toInt()     // Lumia cobalt
    TileMotionEffect.SLIDE -> 0xfffa6800.toInt()    // Lumia orange
    TileMotionEffect.DIAGONAL -> 0xff1ba1e2.toInt()  // Lumia cyan
    TileMotionEffect.FADE -> 0xfff472d0.toInt()     // Lumia pink
    TileMotionEffect.ZOOM -> 0xffe51400.toInt()     // Lumia red
}

internal fun HistoricalEffect.asTileMotionEffect(): TileMotionEffect = when (this) {
    HistoricalEffect.FLIP -> TileMotionEffect.FLIP
    HistoricalEffect.PEEK -> TileMotionEffect.PEEK
    HistoricalEffect.CYCLE -> TileMotionEffect.CYCLE
}
