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

    private val tiles = linkedMapOf<String, TileSchedule>()
    private var round = 0L
    private var photoIndex = 0
    private var lastNow = startAt

    init {
        require(photoCount >= 0)
        configs.forEach { (id, config) ->
            tiles[id] = TileSchedule(config, startAt + config.intervalMillis + staggerFor(id))
        }
    }

    fun updateParticipants(configs: Map<String, TileMotionConfig>, now: Long) {
        advance(now)
        tiles.keys.retainAll(configs.keys)
        configs.forEach { (id, config) ->
            val existing = tiles[id]
            if (existing == null) {
                tiles[id] = TileSchedule(config, lastNow + config.intervalMillis + staggerFor(id))
            } else {
                existing.config = config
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
        if (photoCount == 0) return null
        val schedule = tiles[tileId] ?: return null
        val time = lastNow
        val config = schedule.config
        val entranceCompleteAt = schedule.dueAt + config.durationMillis
        val compositionCompleteAt = tiles.values.maxOfOrNull {
            it.dueAt + it.config.durationMillis
        } ?: return null
        val holdDuration = tiles.values.maxOfOrNull { it.config.sharedPhotoHoldMillis } ?: 0L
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
        lastNow = maxOf(lastNow, now)
        if (photoCount == 0 || tiles.isEmpty()) return
        var catchUpRounds = 0
        while (true) {
            val compositionCompleteAt = tiles.values.maxOf { it.dueAt + it.config.durationMillis }
            val holdDuration = tiles.values.maxOf { it.config.sharedPhotoHoldMillis }
            val exitCompleteAt = compositionCompleteAt + holdDuration +
                (tiles.values.maxOf { it.config.durationMillis })
            if (lastNow < exitCompleteAt) return
            round++
            photoIndex = (photoIndex + 1) % photoCount
            tiles.forEach { (id, schedule) ->
                schedule.dueAt = exitCompleteAt + schedule.config.intervalMillis + staggerFor(id)
            }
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
