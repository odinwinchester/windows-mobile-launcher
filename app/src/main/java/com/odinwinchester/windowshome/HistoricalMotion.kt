package com.odinwinchester.windowshome

enum class HistoricalEffect(val period: Long, val duration: Long) {
    FLIP(7_000, 560), PEEK(6_500, 440), CYCLE(7_500, 480)
}

data class HistoricalFrame(
    val previous: Int = 0,
    val current: Int = 0,
    val progress: Float = 1f,
    val wait: Long = Long.MAX_VALUE
) {
    val isTransitioning get() = progress < 1f
    val flipFace get() = if (progress < .5f) previous else current
    val flipAngle get() = if (progress < .5f) 180f * progress else 180f * (progress - 1f)

    fun peekOffset(height: Float): Float {
        val visible = if (current == 1) progress else if (previous == 1) 1f - progress else 0f
        return -height * (1f - visible)
    }

    fun cycleOffsets(height: Float) = -height * progress to height * (1f - progress)
}

class VisibleTileClock(initialElapsed: Long) {
    private var accumulated = initialElapsed
    private var visibleSince: Long? = null

    fun setVisible(visible: Boolean, now: Long) {
        if (visible) {
            if (visibleSince == null) visibleSince = now
        } else {
            accumulated = elapsed(now)
            visibleSince = null
        }
    }

    fun elapsed(now: Long) = accumulated + (visibleSince?.let { (now - it).coerceAtLeast(0L) } ?: 0L)
}

/** Only timing is retained here. The renderer always reads current, authorized content. */
class HistoricalPlayback(private val initialStagger: Long, private val periodOffset: Long = 0L) {
    private var started: Long? = null

    fun sample(effect: HistoricalEffect, count: Int, elapsed: Long): HistoricalFrame {
        if (count < 2) return HistoricalFrame()
        val origin = started ?: elapsed.also { started = it }
        val period = effect.period + periodOffset
        val time = (elapsed - origin).coerceAtLeast(0L)
        val first = period + initialStagger
        if (time < first) return HistoricalFrame(wait = first - time)
        val local = time - first
        val step = local / period
        val current = ((step + 1) % count).toInt()
        val position = local % period
        if (position >= effect.duration) {
            return HistoricalFrame(current, current, wait = period - position)
        }
        val linear = position / effect.duration.toFloat()
        val progress = linear * linear * (3f - 2f * linear)
        return HistoricalFrame((step % count).toInt(), current, progress, 16)
    }
}

fun cycleAppointments(appointments: List<Appointment>, showTime: Boolean): List<Appointment> =
    appointments.distinctBy { it.title to if (showTime) it.start else null }

fun publicTileSummary(notices: List<Notice>, packageName: String?, profile: Long?, excluding: String? = null): String? =
    notices.firstNotNullOfOrNull { notice ->
        notice.summary?.takeIf {
            it.isNotBlank() && it != excluding && (packageName == null || notice.packageName == packageName && notice.profile == profile)
        }
    }


internal class AppDecorationPlayback(tileId: String) {
    private val seed = tileId.hashCode()
    internal val period = 6_500L + Math.floorMod(seed, 1_901)
    internal val firstDelay = period + Math.floorMod(seed, 2_900)
    private val clock = VisibleTileClock(0)
    private var cachedStep = -1L
    private var cachedEffect = HistoricalEffect.FLIP

    fun sample(enabled: Boolean, visibleElapsed: Long): Pair<HistoricalEffect, HistoricalFrame>? {
        clock.setVisible(enabled, visibleElapsed)
        if (!enabled) return null
        val time = clock.elapsed(visibleElapsed)
        val local = (time - firstDelay).coerceAtLeast(0L)
        val step = local / period
        if (step != cachedStep) {
            cachedEffect = effectAt(step)
            cachedStep = step
        }
        val effect = cachedEffect
        if (time < firstDelay) return effect to HistoricalFrame(wait = firstDelay - time)
        val from = (step % 2).toInt()
        val to = 1 - from
        val position = local % period
        if (position >= effect.duration) return effect to HistoricalFrame(to, to, wait = period - position)
        val t = position / effect.duration.toFloat()
        return effect to HistoricalFrame(from, to, t * t * (3f - 2f * t), 16)
    }

    private fun effectAt(step: Long): HistoricalEffect {
        // Each round uses all three effects. Keep the last choice fixed so that
        // swapping the first two can prevent a repeat across the round boundary.
        val round = step / 3
        val last = lastOf(round)
        val a = (last + 1) % 3
        val b = (last + 2) % 3
        val previousLast = if (round > 0) lastOf(round - 1) else -1
        val preferred = if (randomFor(round).nextBoolean()) a else b
        val first = if (preferred == previousLast) a + b - preferred else preferred
        val index = when ((step % 3).toInt()) {
            0 -> first
            1 -> a + b - first
            else -> last
        }
        return HistoricalEffect.entries[index]
    }

    private fun randomFor(round: Long) = kotlin.random.Random(seed.toLong().shl(32) xor round)
    private fun lastOf(round: Long) = randomFor(round).nextInt(3)
}

/** Existing transitions are considered first, then newly due faces. */
internal class TileAnimationBudget(private val limit: Int = 4) {
    private var used = 0

    fun reset() { used = 0 }

    fun admit(): Boolean {
        if (used >= limit) return false
        used++
        return true
    }
}
