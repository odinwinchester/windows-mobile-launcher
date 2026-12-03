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
 * Coordinates one shared photo per round while retaining an independent schedule
 * for every participating tile. Time is supplied by the caller so the launcher
 * can pause this timeline with its existing motion lifecycle.
 *
 * This class does not render images or start Android animations.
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
    private var roundStartAt = startAt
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
        advance(now)
    }

    fun setPhotoCount(count: Int, now: Long) {
        require(count >= 0)
        advance(now)
        photoCount = count
        photoIndex = if (count == 0) 0 else photoIndex % count
    }

    fun frame(tileId: String, now: Long): SharedPhotoTileFrame? {
        advance(now)
        if (photoCount == 0) return null
        val schedule = tiles[tileId] ?: return null
        val config = schedule.config
        val enterEnd = schedule.dueAt + config.durationMillis
        val holdEnd = enterEnd + config.sharedPhotoHoldMillis
        val exitEnd = holdEnd + config.durationMillis
        val (phase, progress) = when {
            now < schedule.dueAt -> SharedPhotoPhase.WAITING to 0f
            now < enterEnd -> SharedPhotoPhase.ENTERING to
                ((now - schedule.dueAt).toFloat() / config.durationMillis).coerceIn(0f, 1f)
            now < holdEnd -> SharedPhotoPhase.HOLDING to 1f
            now < exitEnd -> SharedPhotoPhase.EXITING to
                ((now - holdEnd).toFloat() / config.durationMillis).coerceIn(0f, 1f)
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
        while (true) {
            val roundCompleteAt = tiles.values.maxOf { schedule ->
                schedule.dueAt + schedule.config.durationMillis * 2 +
                    schedule.config.sharedPhotoHoldMillis
            }
            if (lastNow < roundCompleteAt) return
            roundStartAt = roundCompleteAt
            round++
            photoIndex = (photoIndex + 1) % photoCount
            tiles.forEach { (id, schedule) ->
                val completedAt = schedule.dueAt + schedule.config.durationMillis * 2 +
                    schedule.config.sharedPhotoHoldMillis
                schedule.dueAt = maxOf(
                    roundStartAt,
                    completedAt + schedule.config.intervalMillis + staggerFor(id)
                )
            }
        }
    }

    companion object {
        internal fun staggerFor(tileId: String): Long =
            Math.floorMod(tileId.hashCode(), 1_501).toLong()
    }
}
