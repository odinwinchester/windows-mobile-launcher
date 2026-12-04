package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedPhotoRoundControllerTest {
    @Test
    fun everyTileKeepsItsWindowOpenAfterRevealUntilTheNextRound() {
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

        val fastAtEndOfHold = controller.frame("fast", globalHoldEnd - 1L)!!
        val slowAtEndOfHold = controller.frame("slow", globalHoldEnd - 1L)!!
        assertEquals(SharedPhotoPhase.HOLDING, fastAtEndOfHold.phase)
        assertEquals(SharedPhotoPhase.HOLDING, slowAtEndOfHold.phase)
        assertEquals(0, fastAtEndOfHold.photoIndex)

        // The next round starts only after the composition hold. Its tiles
        // return to WAITING (closed) while the next shared image is selected.
        val nextRoundAt = globalHoldEnd
        assertEquals(1, controller.currentPhotoIndex(nextRoundAt))
        assertEquals(1L, controller.currentRound(nextRoundAt))
        val nextPhoto = controller.frame("fast", nextRoundAt)!!
        assertEquals(SharedPhotoPhase.WAITING, nextPhoto.phase)
        assertEquals(1, nextPhoto.photoIndex)
    }

    @Test
    fun enteringEffectsRemainSpecificToEachTileAndPhotoStaysRevealed() {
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

        val afterHold = dueAt + config.durationMillis + config.sharedPhotoHoldMillis + 150L
        val revealed = controller.frame("tile", afterHold)!!
        assertEquals(SharedPhotoPhase.HOLDING, revealed.phase)
        assertEquals(1f, revealed.progress)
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
        val firstRoundEnd = firstDue + config.durationMillis + config.sharedPhotoHoldMillis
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
        val secondRoundEnd = secondDue + config.durationMillis + config.sharedPhotoHoldMillis
        assertEquals(2L, controller.currentRound(secondRoundEnd))
        assertNotNull(controller.frame("offscreen", secondRoundEnd))
        assertEquals(0, controller.currentPhotoIndex(secondRoundEnd))
    }
}
