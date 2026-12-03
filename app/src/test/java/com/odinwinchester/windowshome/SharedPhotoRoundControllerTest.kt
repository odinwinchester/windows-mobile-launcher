package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedPhotoRoundControllerTest {
    @Test
    fun tilesKeepIndependentTimingButShareOnePhotoIndexUntilAllFinish() {
        val fast = TileMotionConfig(
            effects = listOf(TileMotionEffect.FADE, TileMotionEffect.SLIDE),
            direction = TileMotionDirection.RIGHT,
            durationMillis = 200L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val slow = TileMotionConfig(
            effects = listOf(TileMotionEffect.ZOOM),
            direction = TileMotionDirection.DOWN_LEFT,
            durationMillis = 400L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 1_200L
        )
        val configs = linkedMapOf("fast" to fast, "slow" to slow)
        val controller = SharedPhotoRoundController(configs, photoCount = 3, startAt = 0L)
        val fastComplete = controller.dueAt("fast")!! + fast.durationMillis * 2 + fast.sharedPhotoHoldMillis
        val slowComplete = controller.dueAt("slow")!! + slow.durationMillis * 2 + slow.sharedPhotoHoldMillis
        val firstComplete = minOf(fastComplete, slowComplete)
        val lastComplete = maxOf(fastComplete, slowComplete)

        val early = controller.frame(if (fastComplete < slowComplete) "fast" else "slow", firstComplete)
        assertNotNull(early)
        assertEquals(SharedPhotoPhase.COMPLETE, early!!.phase)
        assertEquals(0, controller.currentPhotoIndex(firstComplete))

        assertEquals(1, controller.currentPhotoIndex(lastComplete))
        assertEquals(1L, controller.currentRound(lastComplete))
    }

    @Test
    fun enteringAndExitEffectsRemainSpecificToEachTile() {
        val config = TileMotionConfig(
            effects = listOf(TileMotionEffect.FADE, TileMotionEffect.DIAGONAL),
            direction = TileMotionDirection.UP_RIGHT,
            durationMillis = 300L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 800L,
            photoExitEffects = listOf(TileMotionEffect.ZOOM, TileMotionEffect.SLIDE)
        )
        val controller = SharedPhotoRoundController(mapOf("tile" to config), 2, 0L)
        val dueAt = controller.dueAt("tile")!!

        val entering = controller.frame("tile", dueAt + 150L)!!
        assertEquals(SharedPhotoPhase.ENTERING, entering.phase)
        assertTrue(entering.progress in 0.49f..0.51f)
        assertEquals(config.effects, entering.effects)
        assertEquals(config.photoExitEffects, entering.exitEffects)
        assertEquals(config.direction, entering.direction)

        val exiting = controller.frame("tile", dueAt + config.durationMillis + config.sharedPhotoHoldMillis + 150L)!!
        assertEquals(SharedPhotoPhase.EXITING, exiting.phase)
        assertTrue(exiting.progress in 0.49f..0.51f)
    }

    @Test
    fun changingFromNoPhotosToAvailablePhotosStartsFreshSchedule() {
        val config = TileMotionConfig(intervalMillis = 1_000L)
        val controller = SharedPhotoRoundController(mapOf("tile" to config), 0, 0L)

        assertEquals(null, controller.frame("tile", 50_000L))
        controller.setPhotoCount(2, 50_000L)

        val dueAt = controller.dueAt("tile")!!
        assertTrue(dueAt >= 51_000L)
        assertEquals(SharedPhotoPhase.WAITING, controller.frame("tile", 50_000L)!!.phase)
    }
}
