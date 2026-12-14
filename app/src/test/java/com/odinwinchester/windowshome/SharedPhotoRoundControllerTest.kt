package com.odinwinchester.windowshome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun offscreenTileStaysInCurrentBarrierWhenViewportChangesAndJoinsNextRound() {
        val config = TileMotionConfig(
            durationMillis = 120L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val controller = SharedPhotoRoundController(
            linkedMapOf("visible" to config, "offscreen" to config), 2, 0L
        )
        val firstDue = minOf(controller.dueAt("visible")!!, controller.dueAt("offscreen")!!)
        val latestEntranceEnd = maxOf(
            controller.dueAt("visible")!!, controller.dueAt("offscreen")!!
        ) + config.durationMillis
        val firstRoundEnd = latestEntranceEnd + config.sharedPhotoHoldMillis +
            config.durationMillis * 2

        // Simulate scrolling so only one tile is currently visible. The other
        // tile must remain in this round's shared-photo barrier.
        controller.updateParticipants(mapOf("visible" to config), firstDue)
        assertNotNull(controller.frame("offscreen", firstDue))
        assertEquals(0L, controller.currentRound(firstRoundEnd - 1L))
        assertEquals(1L, controller.currentRound(firstRoundEnd))
        assertEquals(1, controller.currentPhotoIndex(firstRoundEnd))
        assertEquals(null, controller.frame("offscreen", firstRoundEnd))

        // It becomes visible again. It is queued for the next round, not
        // injected halfway through the current one.
        controller.updateParticipants(
            linkedMapOf("visible" to config, "offscreen" to config), firstRoundEnd
        )
        assertEquals(null, controller.frame("offscreen", firstRoundEnd))

        val visibleRoundEnd = controller.dueAt("visible")!! + config.durationMillis +
            config.sharedPhotoHoldMillis + config.durationMillis
        assertEquals(2L, controller.currentRound(visibleRoundEnd))
        assertNotNull(controller.frame("offscreen", visibleRoundEnd))
    }

    @Test
    fun tilesWithDifferentDurationsExitInRevealOrderAndHoldPhotoUntilBothFinish() {
        val short = TileMotionConfig(
            durationMillis = 120L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val long = TileMotionConfig(
            durationMillis = 360L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val controller = SharedPhotoRoundController(
            linkedMapOf("short" to short, "long" to long), 2, 0L
        )
        val shortEnd = controller.dueAt("short")!! + short.durationMillis
        val longEnd = controller.dueAt("long")!! + long.durationMillis
        val firstId = if (shortEnd <= longEnd) "short" else "long"
        val secondId = if (firstId == "short") "long" else "short"
        val firstConfig = if (firstId == "short") short else long
        val secondConfig = if (secondId == "short") short else long
        val sequenceStart = maxOf(shortEnd, longEnd) + 500L

        assertEquals(SharedPhotoPhase.EXITING,
            controller.frame(firstId, sequenceStart + 40L)!!.phase)
        assertEquals(SharedPhotoPhase.HOLDING,
            controller.frame(secondId, sequenceStart + 40L)!!.phase)

        val secondExitStart = sequenceStart + firstConfig.durationMillis
        assertEquals(SharedPhotoPhase.COMPLETE,
            controller.frame(firstId, secondExitStart)!!.phase)
        assertEquals(SharedPhotoPhase.EXITING,
            controller.frame(secondId, secondExitStart)!!.phase)
        assertEquals(0, controller.currentPhotoIndex(secondExitStart))

        val allExitsEnd = secondExitStart + secondConfig.durationMillis
        assertEquals(1, controller.currentPhotoIndex(allExitsEnd))
    }

    @Test
    fun pauseDuringPhotoExitPreservesProgressAndResumesTheSameSequence() {
        val config = TileMotionConfig(
            durationMillis = 200L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val controller = SharedPhotoRoundController(
            linkedMapOf("first" to config, "second" to config), 2, 0L
        )
        val firstDue = controller.dueAt("first")!!
        val secondDue = controller.dueAt("second")!!
        val firstId = if (firstDue <= secondDue) "first" else "second"
        val secondId = if (firstId == "first") "second" else "first"
        val entranceEnd = maxOf(firstDue, secondDue) + config.durationMillis
        val exitStart = entranceEnd + config.sharedPhotoHoldMillis
        val pauseAt = exitStart + 80L

        val beforePause = controller.frame(firstId, pauseAt)!!
        assertEquals(SharedPhotoPhase.EXITING, beforePause.phase)
        assertEquals(.4f, beforePause.progress, .0001f)
        controller.setPaused(true, pauseAt)

        val paused = controller.frame(firstId, pauseAt + 60_000L)!!
        assertEquals(SharedPhotoPhase.EXITING, paused.phase)
        assertEquals(beforePause.progress, paused.progress, .0001f)
        assertEquals(0, controller.currentPhotoIndex(pauseAt + 60_000L))

        val resumeAt = pauseAt + 60_000L
        controller.setPaused(false, resumeAt)
        val resumed = controller.frame(firstId, resumeAt)!!
        assertEquals(SharedPhotoPhase.EXITING, resumed.phase)
        assertEquals(beforePause.progress, resumed.progress, .0001f)

        val firstExitEnd = resumeAt + (config.durationMillis - 80L)
        assertEquals(SharedPhotoPhase.COMPLETE, controller.frame(firstId, firstExitEnd)!!.phase)
        assertEquals(SharedPhotoPhase.EXITING, controller.frame(secondId, firstExitEnd)!!.phase)
        assertEquals(0, controller.currentPhotoIndex(firstExitEnd))
        assertEquals(1, controller.currentPhotoIndex(firstExitEnd + config.durationMillis))
    }


    @Test
    fun globalPhotoPhaseWaitsForEveryExitThenUsesIndependentRestPause() {
        val config = TileMotionConfig(
            durationMillis = 200L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L,
            sharedPhotoPauseMillis = 16_000L
        )
        val controller = SharedPhotoRoundController(
            linkedMapOf("first" to config, "second" to config), 2, 0L
        )
        val firstDue = controller.dueAt("first")!!
        val secondDue = controller.dueAt("second")!!
        val firstId = if (firstDue <= secondDue) "first" else "second"
        val secondId = if (firstId == "first") "second" else "first"
        val entranceEnd = maxOf(firstDue, secondDue) + config.durationMillis
        val exitStart = entranceEnd + config.sharedPhotoHoldMillis
        val firstExitEnd = exitStart + config.durationMillis
        val allExitsEnd = firstExitEnd + config.durationMillis

        assertTrue(controller.frame(firstId, firstDue)!!.roundActive)
        assertTrue(controller.frame(firstId, firstExitEnd)!!.roundActive)
        assertEquals(SharedPhotoPhase.COMPLETE, controller.frame(firstId, firstExitEnd)!!.phase)
        assertEquals(SharedPhotoPhase.EXITING, controller.frame(secondId, firstExitEnd)!!.phase)
        assertFalse(controller.frame(firstId, allExitsEnd)!!.roundActive)
        assertEquals(allExitsEnd + config.sharedPhotoPauseMillis +
            SharedPhotoRoundController.staggerFor(firstId), controller.dueAt(firstId))
    }
    

    @Test
    fun deniedAnimationSlotsFreezeEntranceAndExitWithoutSkippingTheRound() {
        val config = TileMotionConfig(
            durationMillis = 300L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val controller = SharedPhotoRoundController(mapOf("tile" to config), 2, 0L)
        val dueAt = controller.dueAt("tile")!!
        var now = dueAt - 80L
        val waiting = controller.frame("tile", now)!!
        assertEquals(SharedPhotoPhase.WAITING, waiting.phase)
        controller.markBudgetFrameApplied("tile", now, waiting)

        // Keep denying slots for much longer than the original entrance/hold/exit
        // timeline. Each retry must preserve the closed face and keep this round.
        repeat(40) {
            now += 80L
            val frame = controller.frame("tile", now)!!
            if (frame.phase == SharedPhotoPhase.ENTERING ||
                frame.phase == SharedPhotoPhase.EXITING) {
                controller.deferForBudget("tile", now)
            } else {
                controller.markBudgetFrameApplied("tile", now, frame)
            }
            assertEquals(0L, controller.currentRound(now))
        }

        now += 80L
        val admittedEntrance = controller.frame("tile", now)!!
        assertEquals(SharedPhotoPhase.ENTERING, admittedEntrance.phase)
        assertEquals(0f, admittedEntrance.progress, .0001f)
        controller.markBudgetFrameApplied("tile", now, admittedEntrance)

        val entranceEnd = now + config.durationMillis
        val holding = controller.frame("tile", entranceEnd)!!
        assertEquals(SharedPhotoPhase.HOLDING, holding.phase)
        controller.markBudgetFrameApplied("tile", entranceEnd, holding)

        val exitStart = entranceEnd + config.sharedPhotoHoldMillis
        val beforeExit = controller.frame("tile", exitStart - 80L)!!
        assertEquals(SharedPhotoPhase.HOLDING, beforeExit.phase)
        controller.markBudgetFrameApplied("tile", exitStart - 80L, beforeExit)
        val deniedExit = controller.frame("tile", exitStart)!!
        assertEquals(SharedPhotoPhase.EXITING, deniedExit.phase)
        controller.deferForBudget("tile", exitStart)

        val resumedExitAt = exitStart + 80L
        val admittedExit = controller.frame("tile", resumedExitAt)!!
        assertEquals(SharedPhotoPhase.EXITING, admittedExit.phase)
        assertEquals(0f, admittedExit.progress, .0001f)
        controller.markBudgetFrameApplied("tile", resumedExitAt, admittedExit)

        val exitEnd = resumedExitAt + config.durationMillis
        assertEquals(1L, controller.currentRound(exitEnd))
        assertEquals(1, controller.currentPhotoIndex(exitEnd))
    }


    @Test
    fun firstDeniedEntranceStartsAtZeroUntilThatFrameIsActuallyApplied() {
        val config = TileMotionConfig(
            durationMillis = 300L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val controller = SharedPhotoRoundController(mapOf("tile" to config), 2, 0L)
        val dueAt = controller.dueAt("tile")!!

        // No ENTERING frame has been rendered yet. The first request is denied
        // after the timeline has advanced; resumption must still begin closed.
        val rejected = controller.frame("tile", dueAt + 120L)!!
        assertEquals(SharedPhotoPhase.ENTERING, rejected.phase)
        controller.deferForBudget("tile", dueAt + 120L)

        val resumed = controller.frame("tile", dueAt + 200L)!!
        assertEquals(SharedPhotoPhase.ENTERING, resumed.phase)
        assertEquals(0f, resumed.progress, .0001f)
        controller.markBudgetFrameApplied("tile", dueAt + 200L, resumed)

        val next = controller.frame("tile", dueAt + 216L)!!
        assertEquals(SharedPhotoPhase.ENTERING, next.phase)
        assertTrue(next.progress > 0f)
    }

    @Test
    fun multipleTilesDeniedByAnimationBudgetResumeTogetherWithoutLosingSharedRound() {
        val config = TileMotionConfig(
            durationMillis = 300L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val ids = listOf("tile-a", "tile-b", "tile-c", "tile-d")
        val controller = SharedPhotoRoundController(ids.associateWith { config }, 2, 0L)
        var now = ids.maxOf { controller.dueAt(it)!! }
        val initialProgress = mutableMapOf<String, Float>()

        // Establish the currently visible entrance progress for every tile.
        ids.forEach { id ->
            val frame = controller.frame(id, now)!!
            assertEquals(SharedPhotoPhase.ENTERING, frame.phase)
            initialProgress[id] = frame.progress
            controller.markBudgetFrameApplied(id, now, frame)
        }

        // Simulate the coordinator denying every tile repeatedly while other
        // launcher animations occupy the budget.
        repeat(40) {
            now += 80L
            ids.forEach { id ->
                val frame = controller.frame(id, now)!!
                assertEquals(SharedPhotoPhase.ENTERING, frame.phase)
                controller.deferForBudget(id, now)
            }
            assertEquals(0L, controller.currentRound(now))
            assertEquals(0, controller.currentPhotoIndex(now))
        }

        // Once slots become available, every tile must resume at the same
        // visual progress it had before waiting, not consume queued time.
        now += 80L
        ids.forEach { id ->
            val resumed = controller.frame(id, now)!!
            assertEquals(SharedPhotoPhase.ENTERING, resumed.phase)
            assertEquals(initialProgress[id]!!, resumed.progress, .0001f)
            controller.markBudgetFrameApplied(id, now, resumed)
        }

        val latestEntranceEnd = ids.maxOf { controller.dueAt(it)!! + config.durationMillis }
        ids.forEach { id ->
            val holding = controller.frame(id, latestEntranceEnd)!!
            assertEquals(SharedPhotoPhase.HOLDING, holding.phase)
            controller.markBudgetFrameApplied(id, latestEntranceEnd, holding)
        }

        val allExitsEnd = latestEntranceEnd + config.sharedPhotoHoldMillis +
            config.durationMillis * ids.size
        assertEquals(1L, controller.currentRound(allExitsEnd))
        assertEquals(1, controller.currentPhotoIndex(allExitsEnd))
    }

    @Test
    fun disablingSharedPhotosClearsBlockedParticipantStateBeforeReenable() {
        val config = TileMotionConfig(
            durationMillis = 300L,
            intervalMillis = 1_000L,
            sharedPhotoHoldMillis = 500L
        )
        val controller = SharedPhotoRoundController(mapOf("tile" to config), 2, 0L)
        val dueAt = controller.dueAt("tile")!!

        val denied = controller.frame("tile", dueAt + 120L)!!
        assertEquals(SharedPhotoPhase.ENTERING, denied.phase)
        controller.deferForBudget("tile", dueAt + 120L)
        assertTrue(controller.isBudgetBlocked("tile"))

        controller.setPhotoCount(0, dueAt + 200L)
        assertFalse(controller.isBudgetBlocked("tile"))
        assertEquals(null, controller.frame("tile", dueAt + 200L))

        controller.setPhotoCount(2, dueAt + 300L)
        val restartedDueAt = controller.dueAt("tile")!!
        val waiting = controller.frame("tile", restartedDueAt - 1L)!!
        assertEquals(SharedPhotoPhase.WAITING, waiting.phase)
        val entrance = controller.frame("tile", restartedDueAt)!!
        assertEquals(SharedPhotoPhase.ENTERING, entrance.phase)
        assertEquals(0f, entrance.progress, .0001f)
    }

}
