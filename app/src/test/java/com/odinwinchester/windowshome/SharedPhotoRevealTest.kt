package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedPhotoRevealTest {
    @Test
    fun waitingAndCompleteKeepTheTileFaceClosed() {
        val waiting = frame(SharedPhotoPhase.WAITING, 0f)
        val complete = frame(SharedPhotoPhase.COMPLETE, 1f)

        assertEquals(SharedPhotoRevealTransform(), SharedPhotoReveal.transform(waiting, "tile", 120f, 80f))
        assertEquals(SharedPhotoRevealTransform(), SharedPhotoReveal.transform(complete, "tile", 120f, 80f))
    }

    @Test
    fun holdingFullyRevealsTheSharedPhoto() {
        val transform = SharedPhotoReveal.transform(
            frame(SharedPhotoPhase.HOLDING, 1f, effects = listOf(TileMotionEffect.FADE)),
            "tile", 120f, 80f
        )

        assertEquals(0f, transform.alpha, .0001f)
    }

    @Test
    fun zoomShrinksTheTileFaceEnoughToExposeTheSharedPhoto() {
        val transform = SharedPhotoReveal.transform(
            frame(SharedPhotoPhase.HOLDING, 1f, effects = listOf(TileMotionEffect.ZOOM)),
            "tile", 120f, 80f
        )

        assertEquals(.05f, transform.scaleX, .0001f)
        assertEquals(.05f, transform.scaleY, .0001f)
    }

    @Test
    fun slideUsesTheConfiguredDirectionAndTileDimensions() {
        val transform = SharedPhotoReveal.transform(
            frame(SharedPhotoPhase.ENTERING, 1f, effects = listOf(TileMotionEffect.SLIDE),
                direction = TileMotionDirection.RIGHT),
            "tile", 120f, 80f
        )

        assertEquals(-120f, transform.translationX, .0001f)
        assertEquals(0f, transform.translationY, .0001f)
    }

    @Test
    fun diagonalSlideClearsTheFullApertureOnBothAxes() {
        val transform = SharedPhotoReveal.transform(
            frame(SharedPhotoPhase.ENTERING, 1f, effects = listOf(TileMotionEffect.DIAGONAL),
                direction = TileMotionDirection.DOWN_LEFT),
            "tile", 120f, 80f
        )

        assertTrue(transform.translationX > 0f)
        assertTrue(transform.translationY < 0f)
        assertEquals(120f, transform.translationX, .001f)
        assertEquals(-80f, transform.translationY, .001f)
    }

    @Test
    fun exitUsesItsOwnEffectPoolAndReversesTheRevealAcrossRounds() {
        fun exiting(round: Long) = SharedPhotoReveal.transform(
            frame(SharedPhotoPhase.EXITING, .5f,
                effects = listOf(TileMotionEffect.FADE),
                exitEffects = listOf(TileMotionEffect.ZOOM, TileMotionEffect.SLIDE),
                direction = TileMotionDirection.LEFT).copy(round = round),
            "tile", 100f, 100f
        )

        val zoom = exiting(0L)
        assertEquals(1f, zoom.alpha, .0001f)
        assertEquals(.525f, zoom.scaleX, .0001f)
        assertEquals(0f, zoom.translationX, .0001f)

        val slide = exiting(1L)
        assertEquals(1f, slide.alpha, .0001f)
        assertEquals(1f, slide.scaleX, .0001f)
        assertTrue(slide.translationX > 0f)
    }

    @Test
    fun configuredEffectPoolSelectsOneEffectPerTileAndRotatesAcrossRounds() {
        val effects = listOf(TileMotionEffect.FADE, TileMotionEffect.ZOOM, TileMotionEffect.FLIP)
        val transforms = (0L..2L).map { round ->
            SharedPhotoReveal.transform(
                frame(SharedPhotoPhase.ENTERING, 1f, effects = effects).copy(round = round),
                "tile", 100f, 100f
            )
        }

        transforms.forEach { transform ->
            assertTrue(transform.alpha in 0f..1f)
            assertTrue(transform.scaleX in .05f..1f)
            assertTrue(transform.rotationY in 0f..90f)
            val activeEffects = listOf(
                transform.alpha < 1f,
                transform.scaleX < 1f,
                transform.rotationY > 0f
            ).count { it }
            assertEquals(1, activeEffects)
        }
        assertEquals(3, transforms.distinct().size)
    }


    @Test
    fun peekAndCycleMoveTheSharedPhotoFaceInOppositeDirections() {
        val peek = SharedPhotoReveal.transform(
            frame(SharedPhotoPhase.ENTERING, 1f, effects = listOf(TileMotionEffect.PEEK)),
            "tile", 120f, 80f
        )
        val cycle = SharedPhotoReveal.transform(
            frame(SharedPhotoPhase.ENTERING, 1f, effects = listOf(TileMotionEffect.CYCLE)),
            "tile", 120f, 80f
        )

        assertEquals(80f, peek.translationY, .0001f)
        assertEquals(-80f, cycle.translationY, .0001f)
        assertTrue(peek.translationY * cycle.translationY < 0f)
    }

    private fun frame(
        phase: SharedPhotoPhase,
        progress: Float,
        effects: List<TileMotionEffect> = listOf(TileMotionEffect.FLIP),
        exitEffects: List<TileMotionEffect> = listOf(TileMotionEffect.FLIP),
        direction: TileMotionDirection = TileMotionDirection.AUTO
    ) = SharedPhotoTileFrame(0, 0L, phase, progress, effects, exitEffects, direction)
}
