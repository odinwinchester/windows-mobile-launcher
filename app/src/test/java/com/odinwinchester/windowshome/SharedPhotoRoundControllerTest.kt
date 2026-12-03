package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedPhotoRoundControllerTest {
    @Test
    fun everyTileKeepsItsWindowOpenUntilTheLastTileEntersAndGlobalHoldEnds() {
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
        val controller = SharedPhotoRoundController(linkedMapOf("fast" to fast, "slow" to slow), 3, 0L)
        val fastDue = controller.dueAt("fast")!!
        val slowDue = controller.dueAt("slow")!!
        val lastEntrance = maxOf(fastDue + fast.durationMillis, slowDue + slow.durationMillis)
        val globalHoldEnd = lastEntrance + 1_200L

        val fastAfterEntering = controller.frame("fast", fastDue + fast.durationMillis + 10L)!!
        assertEquals(SharedPhotoPhase.HOLDING, fastAfterEntering.phase)
        assertEquals(0, fastAfterEntering.photoIndex)

        val fastDuringGlobalHold = controller.frame("fast", globalHoldEnd - 1L)!!
        assertEquals(SharedPhotoPhase.HOLDING, fastDuringGlobalHold.phase)

        val fastExit = controller.frame("fast", globalHoldEnd + 100L)!!
        val slowExit = controller.frame("slow", globalHoldEnd + 100L)!!
        assertEquals(SharedPhotoPhase.EXITING, fastExit.phase)
        assertEquals(SharedPhotoPhase.EXITING, slowExit.phase)

        val lastExit = globalHoldEnd + maxOf(fast.durationMillis, slow.durationMillis)
        assertEquals(1, controller.currentPhotoIndex(lastExit))
        assertEquals(1L, controller.currentRound(lastExit))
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

        val exitStart = dueAt + config.durationMillis + config.sharedPhotoHoldMillis
        val exiting = controller.frame("tile", exitStart + 150L)!!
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

    @Test
    fun pauseFreezesRoundAndShiftsSchedulesOnResume() {
        val config = TileMotionConfig(
            durationMillis = 200L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val controller = SharedPhotoRoundController(mapOf("tile" to config), 3, 0L)
        val dueAt = controller.dueAt("tile")!!
        val pauseAt = dueAt + 100L

        val beforePause = controller.frame("tile", pauseAt)!!
        assertEquals(SharedPhotoPhase.ENTERING, beforePause.phase)
        assertTrue(beforePause.progress in 0.49f..0.51f)

        controller.setPaused(true, pauseAt)
        val longAfterPause = pauseAt + 60_000L
        val stillPaused = controller.frame("tile", longAfterPause)!!
        assertEquals(SharedPhotoPhase.ENTERING, stillPaused.phase)
        assertTrue(stillPaused.progress in 0.49f..0.51f)
        assertEquals(0L, controller.currentRound(longAfterPause))

        controller.setPaused(false, longAfterPause)
        val resumed = controller.frame("tile", longAfterPause)!!
        assertEquals(SharedPhotoPhase.ENTERING, resumed.phase)
        assertTrue(resumed.progress in 0.49f..0.51f)

        val entranceEnd = controller.frame("tile", longAfterPause + 100L)!!
        assertEquals(SharedPhotoPhase.HOLDING, entranceEnd.phase)
    }

    @Test
    fun offscreenTileIsExcludedFromCurrentBarrierAndRejoinsNextRound() {
        val config = TileMotionConfig(
            durationMillis = 120L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val controller = SharedPhotoRoundController(
            linkedMapOf("visible" to config, "offscreen" to config), 2, 0L
        )
        val firstDue = controller.dueAt("visible")!!

        // Scrolling the second tile away removes it from this round's barrier,
        // without deleting its schedule or resetting the photo sequence.
        controller.updateParticipants(mapOf("visible" to config), firstDue)
        assertEquals(null, controller.frame("offscreen", firstDue))
        val firstRoundEnd = firstDue + config.durationMillis * 2 + config.sharedPhotoHoldMillis
        assertEquals(1L, controller.currentRound(firstRoundEnd))
        assertEquals(1, controller.currentPhotoIndex(firstRoundEnd))

        // Returning mid-round does not reopen the composition or extend it.
        controller.updateParticipants(
            linkedMapOf("visible" to config, "offscreen" to config),
            firstRoundEnd
        )
        assertEquals(null, controller.frame("offscreen", firstRoundEnd))

        // It becomes eligible at the next round boundary, with the sequence
        // continuing rather than restarting at photo zero.
        val secondDue = maxOf(
            controller.dueAt("visible")!!,
            controller.dueAt("offscreen")!!
        )
        val secondRoundEnd = secondDue + config.durationMillis * 2 + config.sharedPhotoHoldMillis
        assertEquals(2L, controller.currentRound(secondRoundEnd))
        assertNotNull(controller.frame("offscreen", secondRoundEnd))
        assertEquals(0, controller.currentPhotoIndex(secondRoundEnd))
    }
}
