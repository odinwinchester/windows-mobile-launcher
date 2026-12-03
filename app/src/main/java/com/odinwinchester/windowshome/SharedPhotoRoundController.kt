package com.odinwinchester.windowshome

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
    val direction: TileMotionDirection
)

/**
 * Coordinates one shared photo per round. Tiles enter independently, but every
 * revealed window stays open until the final participant has entered and the
 * global composition hold has elapsed. Only then do tiles exit independently.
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
        var dueAt: Long
    )

    // Keep schedules for temporarily off-screen tiles, but only visible tiles
    // participate in the current composition barrier.
    private val tiles = linkedMapOf<String, TileSchedule>()
    private val visibleTiles = linkedSetOf<String>()
    private val roundParticipants = linkedSetOf<String>()
    private var round = 0L
    private var photoIndex = 0
    private var lastNow = startAt
    private var pausedAt: Long? = null

    /** Freeze the round clock while the launcher suspends motion. */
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
        tiles.values.forEach { it.dueAt += pauseDuration }
        lastNow += pauseDuration
        pausedAt = null
    }

    init {
        require(photoCount >= 0)
        configs.forEach { (id, config) ->
            tiles[id] = TileSchedule(config, startAt + config.intervalMillis + staggerFor(id))
            visibleTiles += id
            roundParticipants += id
        }
    }

    /**
     * Updates the currently visible participants. A tile leaving the viewport
     * is suspended and removed from this round's barrier, but its schedule is
     * retained. A tile returning while another round is active rejoins the
     * next round, so it cannot unexpectedly extend or reopen the composition
     * that the visible tiles are already watching.
     */
    fun updateParticipants(configs: Map<String, TileMotionConfig>, now: Long) {
        advance(now)
        val nextVisible = configs.keys
        roundParticipants.retainAll(nextVisible)
        val wasEmpty = roundParticipants.isEmpty()
        visibleTiles.clear()
        visibleTiles.addAll(nextVisible)

        configs.forEach { (id, config) ->
            val existing = tiles[id]
            if (existing == null) {
                tiles[id] = TileSchedule(config, lastNow + config.intervalMillis + staggerFor(id))
                if (wasEmpty) roundParticipants += id
            } else {
                existing.config = config
                if (id !in roundParticipants && wasEmpty) {
                    existing.dueAt = lastNow + config.intervalMillis + staggerFor(id)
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
        if (wasDisabled && count > 0) {
            tiles.forEach { (id, schedule) ->
                schedule.dueAt = lastNow + schedule.config.intervalMillis + staggerFor(id)
            }
        }
    }

    fun frame(tileId: String, now: Long): SharedPhotoTileFrame? {
        advance(now)
        if (photoCount == 0 || tileId !in roundParticipants) return null
        val schedule = tiles[tileId] ?: return null
        val time = lastNow
        val config = schedule.config
        val entranceCompleteAt = schedule.dueAt + config.durationMillis
        val participants = roundParticipants.mapNotNull(tiles::get)
        val compositionCompleteAt = participants.maxOfOrNull {
            it.dueAt + it.config.durationMillis
        } ?: return null
        val holdDuration = participants.maxOfOrNull { it.config.sharedPhotoHoldMillis } ?: 0L
        val exitStartAt = compositionCompleteAt + holdDuration
        val exitEndAt = exitStartAt + config.durationMillis
        val (phase, progress) = when {
            time < schedule.dueAt -> SharedPhotoPhase.WAITING to 0f
            time < entranceCompleteAt -> SharedPhotoPhase.ENTERING to
                ((time - schedule.dueAt).toFloat() / config.durationMillis).coerceIn(0f, 1f)
            time < exitStartAt -> SharedPhotoPhase.HOLDING to 1f
            time < exitEndAt -> SharedPhotoPhase.EXITING to
                ((time - exitStartAt).toFloat() / config.durationMillis).coerceIn(0f, 1f)
            else -> SharedPhotoPhase.COMPLETE to 1f
        }
        return SharedPhotoTileFrame(
            photoIndex = photoIndex,
            round = round,
            phase = phase,
            progress = progress,
            effects = config.effects,
            exitEffects = config.photoExitEffects,
            direction = config.direction
        )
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

    private fun advance(now: Long) {
        if (pausedAt != null) return
        lastNow = maxOf(lastNow, now)
        if (photoCount == 0 || roundParticipants.isEmpty()) return
        var catchUpRounds = 0
        while (true) {
            val participants = roundParticipants.mapNotNull(tiles::get)
            if (participants.isEmpty()) return
            val compositionCompleteAt = participants.maxOf { it.dueAt + it.config.durationMillis }
            val holdDuration = participants.maxOf { it.config.sharedPhotoHoldMillis }
            val exitCompleteAt = compositionCompleteAt + holdDuration +
                participants.maxOf { it.config.durationMillis }
            if (lastNow < exitCompleteAt) return
            round++
            photoIndex = (photoIndex + 1) % photoCount
            // The next round snapshots whoever is visible at this boundary.
            roundParticipants.clear()
            roundParticipants.addAll(visibleTiles)
            tiles.forEach { (id, schedule) ->
                schedule.dueAt = exitCompleteAt + schedule.config.intervalMillis + staggerFor(id)
            }
            if (roundParticipants.isEmpty()) return
            catchUpRounds++
            if (catchUpRounds >= MAX_CATCH_UP_ROUNDS && lastNow >= exitCompleteAt) {
                tiles.forEach { (id, schedule) ->
                    schedule.dueAt = lastNow + schedule.config.intervalMillis + staggerFor(id)
                }
                return
            }
        }
    }

    companion object {
        private const val MAX_CATCH_UP_ROUNDS = 256

        internal fun staggerFor(tileId: String): Long =
            Math.floorMod(tileId.hashCode(), 1_501).toLong()
    }
}
