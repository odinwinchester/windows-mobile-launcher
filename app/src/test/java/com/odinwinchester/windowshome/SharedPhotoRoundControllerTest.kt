package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedPhotoRoundControllerTest {
    @Test
    fun sharedPhotoTilesExitSequentiallyInRevealOrderBeforeNextPhotoIsSelected() {
        val config = TileMotionConfig(
            effects = listOf(TileMotionEffect.FADE, TileMotionEffect.SLIDE),
            direction = TileMotionDirection.RIGHT,
            durationMillis = 300L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L,
            photoExitEffects = listOf(TileMotionEffect.ZOOM, TileMotionEffect.SLIDE)
        )
        val controller = SharedPhotoRoundController(linkedMapOf("first" to config, "second" to config), 3, 0L)
        val firstDue = controller.dueAt("first")!!
        val secondDue = controller.dueAt("second")!!
        val firstId = if (firstDue <= secondDue) "first" else "second"
        val secondId = if (firstId == "first") "second" else "first"
        val firstEntranceEnd = controller.dueAt(firstId)!! + config.durationMillis
        val secondEntranceEnd = controller.dueAt(secondId)!! + config.durationMillis
        val exitSequenceStart = maxOf(firstEntranceEnd, secondEntranceEnd) + config.sharedPhotoHoldMillis

        val firstExits = controller.frame(firstId, exitSequenceStart + 100L)!!
        val secondWaits = controller.frame(secondId, exitSequenceStart + 100L)!!
        assertEquals(SharedPhotoPhase.EXITING, firstExits.phase)
        assertTrue(firstExits.progress in .32f..0.34f)
        assertEquals(SharedPhotoPhase.HOLDING, secondWaits.phase)
        assertEquals(0, firstExits.photoIndex)
        assertEquals(0, secondWaits.photoIndex)

        val firstHasReturned = controller.frame(firstId, exitSequenceStart + config.durationMillis)!!
        val secondStillHolds = controller.frame(secondId, exitSequenceStart + config.durationMillis)!!
        assertEquals(SharedPhotoPhase.COMPLETE, firstHasReturned.phase)
        assertEquals(SharedPhotoPhase.EXITING, secondStillHolds.phase)
        assertEquals(0, controller.currentPhotoIndex(exitSequenceStart + config.durationMillis))
        assertEquals(0L, controller.currentRound(exitSequenceStart + config.durationMillis))

        val secondStarts = controller.frame(secondId, exitSequenceStart + config.durationMillis)!!
        assertEquals(SharedPhotoPhase.EXITING, secondStarts.phase)
        val lastExitEnd = exitSequenceStart + config.durationMillis * 2
        assertEquals(1, controller.currentPhotoIndex(lastExitEnd))
        assertEquals(1L, controller.currentRound(lastExitEnd))
        val nextRound = controller.frame(firstId, lastExitEnd)!!
        assertEquals(SharedPhotoPhase.WAITING, nextRound.phase)
        assertEquals(1, nextRound.photoIndex)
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

        val endOfHold = dueAt + config.durationMillis + config.sharedPhotoHoldMillis - 1L
        val revealed = controller.frame("tile", endOfHold)!!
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

        controller.updateParticipants(mapOf("visible" to config), firstDue)
        assertEquals(null, controller.frame("offscreen", firstDue))
        val firstRoundEnd = firstDue + config.durationMillis + config.sharedPhotoHoldMillis +
            config.durationMillis
        assertEquals(1L, controller.currentRound(firstRoundEnd))
        assertEquals(1, controller.currentPhotoIndex(firstRoundEnd))

        controller.updateParticipants(
            linkedMapOf("visible" to config, "offscreen" to config), firstRoundEnd
        )
        assertEquals(null, controller.frame("offscreen", firstRoundEnd))

        // Round 1 still contains only the visible tile. The offscreen tile
        // joins at the next boundary, and both then share the following round.
        val roundOneDue = controller.dueAt("visible")!!
        val roundOneEnd = roundOneDue + config.durationMillis + config.sharedPhotoHoldMillis +
            config.durationMillis
        assertEquals(2L, controller.currentRound(roundOneEnd))
        assertNotNull(controller.frame("offscreen", roundOneEnd))
        val roundTwoDue = maxOf(
            roundOneEnd + config.intervalMillis + SharedPhotoRoundController.staggerFor("visible"),
            roundOneEnd + config.intervalMillis + SharedPhotoRoundController.staggerFor("offscreen")
        )
        val secondRoundEnd = roundTwoDue + config.durationMillis + config.sharedPhotoHoldMillis +
            config.durationMillis * 2
        assertEquals(3L, controller.currentRound(secondRoundEnd))
        assertNotNull(controller.frame("offscreen", secondRoundEnd))
        assertEquals(1, controller.currentPhotoIndex(secondRoundEnd))
    }
}