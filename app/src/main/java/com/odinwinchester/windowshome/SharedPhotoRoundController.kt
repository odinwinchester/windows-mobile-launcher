package com.odinwinchester.windowshome

import kotlin.math.roundToLong

enum class SharedPhotoPhase {
    WAITING, ENTERING, HOLDING, EXITING, COMPLETE
}

data class SharedPhotoTileFrame(
    val photoIndex: Int,
    val round: Long,
    val phase: SharedPhotoPhase,
    val progress: Float,
    val effects: List<TileMotionEffect>,
    val exitEffects: List<TileMotionEffect>,
    val direction: TileMotionDirection,
    val roundActive: Boolean = false
)

/**
 * Coordinates one shared photo per round. Tiles reveal independently. After
 * the global hold, they close one at a time in reveal-completion order. The
 * next photo is selected only after the final tile has completed its exit.
 *
 * Time is supplied by the caller so the launcher can pause this timeline with
 * its existing motion lifecycle. This class does not render or animate views.
 */
internal class SharedPhotoRoundController(
    configs: Map<String, TileMotionConfig>,
    private var photoCount: Int,
    startAt: Long
) {
    private data class TileSchedule(
        var config: TileMotionConfig,
        var dueAt: Long,
        var exitDelayMillis: Long = 0L,
        var lastBudgetAt: Long = 0L,
        var blockedPhase: SharedPhotoPhase? = null,
        var blockedProgress: Float = 0f,
        var lastAppliedPhase: SharedPhotoPhase? = null,
        var lastAppliedProgress: Float = 0f
    )

    private val tiles = linkedMapOf<String, TileSchedule>()
    private val visibleTiles = linkedSetOf<String>()
    private val roundParticipants = linkedSetOf<String>()
    // A denied animation slot freezes that participant's visual clock. While
    // any participant is waiting for a slot, the round cannot be discarded.
    private val budgetBlockedTiles = linkedSetOf<String>()
    private var round = 0L
    private var photoIndex = 0
    private var lastNow = startAt
    private var pausedAt: Long? = null

    fun setPaused(paused: Boolean, now: Long) {
        if (paused) {
            if (pausedAt == null) {
                advance(now)
                pausedAt = lastNow
            }
            return
        }
        val started = pausedAt ?: return
        val pauseDuration = (now - started).coerceAtLeast(0L)
        tiles.values.forEach {
            it.dueAt += pauseDuration
            it.lastBudgetAt += pauseDuration
        }
        lastNow += pauseDuration
        pausedAt = null
    }

    init {
        require(photoCount >= 0)
        configs.forEach { (id, config) ->
            tiles[id] = TileSchedule(
                config, startAt + config.intervalMillis + staggerFor(id),
                lastBudgetAt = startAt
            )
            visibleTiles += id
            roundParticipants += id
        }
    }

    fun updateParticipants(configs: Map<String, TileMotionConfig>, now: Long) {
        advance(now)
        // Viewport visibility controls the next round, not the round already in progress.
        // Keep offscreen tiles in the current barrier so scrolling cannot cut the shared
        // photo into a partial composition. Only the next round adopts the latest viewport.
        val nextVisible = configs.keys
        val wasEmpty = roundParticipants.isEmpty()
        visibleTiles.clear()
        visibleTiles.addAll(nextVisible)

        configs.forEach { (id, config) ->
            val existing = tiles[id]
            if (existing == null) {
                tiles[id] = TileSchedule(
                    config, lastNow + config.intervalMillis + staggerFor(id),
                    lastBudgetAt = lastNow
                )
                if (wasEmpty) roundParticipants += id
            } else {
                existing.config = config
                if (id !in roundParticipants && wasEmpty) {
                    existing.dueAt = lastNow + config.intervalMillis + staggerFor(id)
                    existing.exitDelayMillis = 0L
                    existing.lastBudgetAt = lastNow
                    roundParticipants += id
                }
            }
        }
    }

    fun setPhotoCount(count: Int, now: Long) {
        require(count >= 0)
        val wasDisabled = photoCount == 0
        advance(now)
        photoCount = count
        photoIndex = if (count == 0) 0 else photoIndex % count
        if (count == 0) {
            budgetBlockedTiles.clear()
            tiles.values.forEach { schedule ->
                schedule.blockedPhase = null
                schedule.blockedProgress = 0f
                schedule.lastBudgetAt = lastNow
            }
        }
        if (wasDisabled && count > 0) {
            tiles.forEach { (id, schedule) ->
                schedule.dueAt = lastNow + schedule.config.intervalMillis + staggerFor(id)
                schedule.exitDelayMillis = 0L
                schedule.lastBudgetAt = lastNow
            }
        }
    }

    fun frame(tileId: String, now: Long): SharedPhotoTileFrame? {
        advance(now)
        if (photoCount == 0 || tileId !in roundParticipants) return null
        val schedule = tiles[tileId] ?: return null
        val participants = orderedParticipants()
        if (participants.isEmpty()) return null
        val compositionCompleteAt = participants.maxOf {
            it.second.dueAt + it.second.config.durationMillis
        }
        val holdDuration = participants.maxOf { it.second.config.sharedPhotoHoldMillis }
        val exitSequenceStart = compositionCompleteAt + holdDuration
        val exitStart = exitStartAt(tileId, participants, exitSequenceStart)
            ?: return null
        val exitEnd = exitStart + schedule.config.durationMillis
        val entranceEnd = schedule.dueAt + schedule.config.durationMillis
        // While this participant is blocked by the animation budget, keep
        // sampling its visual phase at the last denied/applied timestamp.
        // deferForBudget advances that timestamp only when the coordinator
        // retries; this prevents the first retry that is admitted from
        // consuming an extra frame interval before the renderer can apply it.
        val time = when {
            tileId !in budgetBlockedTiles -> lastNow
            schedule.blockedPhase == SharedPhotoPhase.ENTERING ->
                schedule.dueAt + (schedule.blockedProgress * schedule.config.durationMillis.toFloat()).roundToLong()
            schedule.blockedPhase == SharedPhotoPhase.EXITING ->
                exitStart + (schedule.blockedProgress * schedule.config.durationMillis.toFloat()).roundToLong()
            else -> schedule.lastBudgetAt
        }

        val (timelinePhase, timelineProgress) = when {
            time < schedule.dueAt -> SharedPhotoPhase.WAITING to 0f
            time < entranceEnd -> SharedPhotoPhase.ENTERING to
                ((time - schedule.dueAt).toFloat() / schedule.config.durationMillis).coerceIn(0f, 1f)
            time < exitStart -> SharedPhotoPhase.HOLDING to 1f
            time < exitEnd -> SharedPhotoPhase.EXITING to
                ((time - exitStart).toFloat() / schedule.config.durationMillis).coerceIn(0f, 1f)
            else -> SharedPhotoPhase.COMPLETE to 1f
        }

        // A denied participant must keep the exact phase and Float progress
        // captured on its first denied frame. Do not derive either value again
        // from reconstructed millisecond timestamps: rounding can move the
        // phase boundary or quantize progress before the renderer is admitted.
        val isBudgetBlocked = tileId in budgetBlockedTiles && schedule.blockedPhase != null
        val phase = if (isBudgetBlocked) schedule.blockedPhase!! else timelinePhase
        val progress = if (isBudgetBlocked) schedule.blockedProgress else timelineProgress

        return SharedPhotoTileFrame(
            photoIndex = photoIndex,
            round = round,
            phase = phase,
            progress = progress,
            roundActive = isRoundActiveAt(participants, time),
            effects = schedule.config.effects,
            exitEffects = schedule.config.photoExitEffects,
            direction = schedule.config.direction
        )
    }

    /**
     * Called when TileCoordinator cannot grant this tile an animation slot.
     * Shift only the phase that was waiting, so a denied frame does not consume
     * entrance/exit time. The global round remains alive until the tile resumes.
     */
    internal fun deferForBudget(tileId: String, now: Long) {
        val schedule = tiles[tileId] ?: return
        val participants = orderedParticipants()
        val compositionCompleteAt = participants.maxOfOrNull {
            it.second.dueAt + it.second.config.durationMillis
        } ?: return
        val exitSequenceStart = compositionCompleteAt +
            participants.maxOfOrNull { it.second.config.sharedPhotoHoldMillis }.orZero()
        val exitStart = exitStartAt(tileId, participants, exitSequenceStart) ?: return
        val entranceEnd = schedule.dueAt + schedule.config.durationMillis

        // Identify the transition before calculating the blocked duration.
        // If its first requested frame was denied before any frame in that
        // phase was rendered, the freeze begins now (at progress zero); time
        // spent waiting for the scheduled transition is not blocked time.
        if (schedule.blockedPhase == null) {
            val requestedPhase = when {
                now >= schedule.dueAt && now < entranceEnd -> SharedPhotoPhase.ENTERING
                now >= exitStart && now < exitStart + schedule.config.durationMillis ->
                    SharedPhotoPhase.EXITING
                else -> null
            }
            if (requestedPhase != null) {
                if (schedule.lastAppliedPhase != requestedPhase) {
                    schedule.lastBudgetAt = now
                }
                schedule.blockedPhase = requestedPhase
                schedule.blockedProgress = if (schedule.lastAppliedPhase == requestedPhase) {
                    schedule.lastAppliedProgress
                } else {
                    0f
                }
            }
        }

        val delta = (now - schedule.lastBudgetAt).coerceAtLeast(0L)
        if (delta > 0L) {
            when (schedule.blockedPhase) {
                SharedPhotoPhase.ENTERING -> schedule.dueAt += delta
                SharedPhotoPhase.EXITING -> schedule.exitDelayMillis += delta
                else -> Unit
            }
        }
        schedule.lastBudgetAt = now
        budgetBlockedTiles += tileId
    }

    /** Called only after the renderer has actually applied this exact frame. */
    internal fun markBudgetFrameApplied(
        tileId: String,
        now: Long,
        frame: SharedPhotoTileFrame?
    ) {
        val schedule = tiles[tileId] ?: return

        // Keep the freeze until the renderer confirms that the frozen frame
        // itself was applied. This prevents a retry from clearing it too early.
        if (tileId in budgetBlockedTiles &&
            frame != null &&
            frame.phase == schedule.blockedPhase &&
            frame.progress == schedule.blockedProgress
        ) {
            // The denied interval ends only when this frozen frame is really
            // applied. Include the final retry-to-admission gap in the phase
            // schedule, otherwise the entrance/exit timeline can catch up
            // while the renderer is still waiting for its animation slot.
            val blockedDuration = (now - schedule.lastBudgetAt).coerceAtLeast(0L)
            when (schedule.blockedPhase) {
                SharedPhotoPhase.ENTERING -> schedule.dueAt += blockedDuration
                SharedPhotoPhase.EXITING -> schedule.exitDelayMillis += blockedDuration
                else -> Unit
            }
            budgetBlockedTiles.remove(tileId)
            schedule.blockedPhase = null
            schedule.blockedProgress = 0f
        }

        schedule.lastBudgetAt = now
        schedule.lastAppliedPhase = frame?.phase
        schedule.lastAppliedProgress = frame?.progress ?: 0f
    }

    /** Compatibility helper for phase-only unit fixtures; production passes the full frame. */
    internal fun markBudgetFrameApplied(tileId: String, now: Long, phase: SharedPhotoPhase?) {
        val schedule = tiles[tileId] ?: return
        val progress = if (schedule.lastAppliedPhase == phase) schedule.lastAppliedProgress else 0f
        val frame = phase?.let {
            SharedPhotoTileFrame(
                photoIndex = photoIndex,
                round = round,
                phase = it,
                progress = progress,
                effects = schedule.config.effects,
                exitEffects = schedule.config.photoExitEffects,
                direction = schedule.config.direction,
                roundActive = true
            )
        }
        markBudgetFrameApplied(tileId, now, frame)
    }

    internal fun isRoundActive(now: Long): Boolean {
        advance(now)
        return isRoundActiveAt(orderedParticipants(), lastNow)
    }

    private fun isRoundActiveAt(
        participants: List<Pair<String, TileSchedule>>,
        time: Long
    ): Boolean {
        if (photoCount == 0 || participants.isEmpty()) return false
        val firstEntrance = participants.minOf { it.second.dueAt }
        val compositionComplete = participants.maxOf {
            it.second.dueAt + it.second.config.durationMillis
        }
        val hold = participants.maxOf { it.second.config.sharedPhotoHoldMillis }
        val allExitsComplete = compositionComplete + hold +
            participants.sumOf { it.second.config.durationMillis + it.second.exitDelayMillis }
        return time >= firstEntrance && time < allExitsComplete
    }

    fun currentPhotoIndex(now: Long): Int {
        advance(now)
        return photoIndex
    }

    fun currentRound(now: Long): Long {
        advance(now)
        return round
    }

    internal fun dueAt(tileId: String): Long? = tiles[tileId]?.dueAt

    /** True while this tile still needs retries to apply its frozen shared-photo frame. */
    internal fun isBudgetBlocked(tileId: String): Boolean = tileId in budgetBlockedTiles

    private fun orderedParticipants(): List<Pair<String, TileSchedule>> =
        roundParticipants.mapNotNull { id -> tiles[id]?.let { id to it } }
            .sortedWith(compareBy<Pair<String, TileSchedule>> { it.second.dueAt + it.second.config.durationMillis }
                .thenBy { it.first })

    private fun exitStartAt(
        tileId: String,
        ordered: List<Pair<String, TileSchedule>>,
        sequenceStart: Long
    ): Long? {
        var cursor = sequenceStart
        for ((id, schedule) in ordered) {
            cursor += schedule.exitDelayMillis
            if (id == tileId) return cursor
            cursor += schedule.config.durationMillis
        }
        return null
    }

    private fun advance(now: Long) {
        if (pausedAt != null) return
        lastNow = maxOf(lastNow, now)
        if (photoCount == 0 || roundParticipants.isEmpty() || budgetBlockedTiles.isNotEmpty()) return
        var catchUpRounds = 0
        while (true) {
            val participants = orderedParticipants()
            if (participants.isEmpty()) return
            val compositionCompleteAt = participants.maxOf {
                it.second.dueAt + it.second.config.durationMillis
            }
            val holdDuration = participants.maxOf { it.second.config.sharedPhotoHoldMillis }
            val nextRoundAt = compositionCompleteAt + holdDuration +
                participants.sumOf { it.second.config.durationMillis + it.second.exitDelayMillis }
            if (lastNow < nextRoundAt) return

            round++
            photoIndex = (photoIndex + 1) % photoCount
            roundParticipants.clear()
            roundParticipants.addAll(visibleTiles)
            tiles.forEach { (id, schedule) ->
                schedule.dueAt = nextRoundAt + schedule.config.sharedPhotoPauseMillis + staggerFor(id)
                schedule.exitDelayMillis = 0L
                schedule.lastBudgetAt = nextRoundAt
            }
            if (roundParticipants.isEmpty()) return
            catchUpRounds++
            if (catchUpRounds >= MAX_CATCH_UP_ROUNDS && lastNow >= nextRoundAt) {
                tiles.forEach { (id, schedule) ->
                    schedule.dueAt = lastNow + schedule.config.intervalMillis + staggerFor(id)
                    schedule.exitDelayMillis = 0L
                    schedule.lastBudgetAt = lastNow
                }
                return
            }
        }
    }

    private fun Long?.orZero(): Long = this ?: 0L

    companion object {
        private const val MAX_CATCH_UP_ROUNDS = 256

        internal fun staggerFor(tileId: String): Long =
            Math.floorMod(tileId.hashCode(), 1_501).toLong()
    }
}
