package com.odinwinchester.windowshome

import kotlin.math.sqrt

/**
 * View-property representation of a tile face moving away from the shared-photo
 * aperture. This stays independent of Android Views so the transition math can
 * be validated before it is connected to the renderer.
 */
internal data class SharedPhotoRevealTransform(
    val translationX: Float = 0f,
    val translationY: Float = 0f,
    val alpha: Float = 1f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotationY: Float = 0f
)

internal object SharedPhotoReveal {
    /** A configured shared-photo round keeps its image visible beneath tile content, including WAITING and COMPLETE. */
    fun shouldDrawTileSurface(frame: SharedPhotoTileFrame?): Boolean = frame == null
    private val autoDirections = listOf(
        TileMotionDirection.LEFT, TileMotionDirection.RIGHT,
        TileMotionDirection.UP, TileMotionDirection.DOWN,
        TileMotionDirection.UP_LEFT, TileMotionDirection.UP_RIGHT,
        TileMotionDirection.DOWN_LEFT, TileMotionDirection.DOWN_RIGHT
    )

    /**
     * Returns the face transform for a round frame. WAITING/COMPLETE keep the
     * face closed; HOLDING leaves the photo fully exposed. Entry and exit may
     * use different effect combinations.
     */
    fun transform(
        frame: SharedPhotoTileFrame,
        tileId: String,
        width: Float,
        height: Float
    ): SharedPhotoRevealTransform {
        val openProgress = when (frame.phase) {
            SharedPhotoPhase.WAITING, SharedPhotoPhase.COMPLETE -> 0f
            SharedPhotoPhase.ENTERING -> frame.progress
            SharedPhotoPhase.HOLDING -> 1f
            SharedPhotoPhase.EXITING -> 1f - frame.progress
        }.coerceIn(0f, 1f)
        val eased = openProgress * openProgress * (3f - 2f * openProgress)
        // The configured list is a pool of alternatives, not a stack of
        // simultaneous transforms. Rotate one effect per tile and round so a
        // shared-photo reveal never compounds several full-tile translations.
        val effectPool = if (frame.phase == SharedPhotoPhase.EXITING) frame.exitEffects else frame.effects
        val effectIndex = Math.floorMod(tileId.hashCode().toLong() + frame.round, effectPool.size.toLong()).toInt()
        val effect = effectPool[effectIndex]
        val direction = resolveDirection(frame.direction, tileId)
        val vector = vector(direction, tileId)
        var x = 0f
        var y = 0f
        var alpha = 1f
        var scaleX = 1f
        var scaleY = 1f
        var rotationY = 0f

        when (effect) {
            TileMotionEffect.SLIDE -> {
                x = -vector.first * width.coerceAtLeast(1f) * eased
                y = -vector.second * height.coerceAtLeast(1f) * eased
            }
            TileMotionEffect.DIAGONAL -> {
                val diagonal = normalizedDiagonal(vector, tileId)
                x = -diagonal.first * width.coerceAtLeast(1f) * eased
                y = -diagonal.second * height.coerceAtLeast(1f) * eased
            }
            TileMotionEffect.FADE -> alpha = 1f - eased
            TileMotionEffect.ZOOM -> {
                val scale = 1f - .18f * eased
                scaleX = scale
                scaleY = scale
            }
            TileMotionEffect.FLIP -> rotationY = 90f * eased
            TileMotionEffect.PEEK, TileMotionEffect.CYCLE ->
                y = -height.coerceAtLeast(1f) * eased
        }
        return SharedPhotoRevealTransform(
            translationX = x,
            translationY = y,
            alpha = alpha.coerceIn(0f, 1f),
            scaleX = scaleX.coerceIn(.5f, 1f),
            scaleY = scaleY.coerceIn(.5f, 1f),
            rotationY = rotationY.coerceIn(0f, 90f)
        )
    }

    private fun resolveDirection(direction: TileMotionDirection, tileId: String) =
        if (direction == TileMotionDirection.AUTO) {
            autoDirections[Math.floorMod(tileId.hashCode(), autoDirections.size)]
        } else direction

    private fun vector(direction: TileMotionDirection, tileId: String): Pair<Float, Float> = when (direction) {
        TileMotionDirection.LEFT -> -1f to 0f
        TileMotionDirection.RIGHT -> 1f to 0f
        TileMotionDirection.UP -> 0f to -1f
        TileMotionDirection.DOWN -> 0f to 1f
        TileMotionDirection.UP_LEFT -> -1f to -1f
        TileMotionDirection.UP_RIGHT -> 1f to -1f
        TileMotionDirection.DOWN_LEFT -> -1f to 1f
        TileMotionDirection.DOWN_RIGHT -> 1f to 1f
        TileMotionDirection.AUTO -> autoDirections[Math.floorMod(tileId.hashCode(), autoDirections.size)]
            .let { vector(it, tileId) }
    }

    private fun normalizedDiagonal(vector: Pair<Float, Float>, tileId: String): Pair<Float, Float> {
        val x = if (vector.first == 0f) if ((tileId.hashCode() and 1) == 0) 1f else -1f else vector.first
        val y = if (vector.second == 0f) if ((tileId.hashCode() and 2) == 0) 1f else -1f else vector.second
        val length = sqrt(x * x + y * y)
        return x / length to y / length
    }
}
