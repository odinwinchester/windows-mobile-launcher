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

/** Phase is measured in visible uptime. Replacing content starts at the canonical face. */
class HistoricalPlayback<T>(private val initialStagger: Long) {
    var content: T? = null
        private set
    private var started = 0L

    fun sample(value: T?, effect: HistoricalEffect, count: Int, elapsed: Long): HistoricalFrame {
        if (value == null || count < 2) {
            content = null
            return HistoricalFrame()
        }
        if (content != value) {
            content = value
            started = elapsed
        }
        val time = (elapsed - started).coerceAtLeast(0L)
        val first = effect.period + initialStagger
        if (time < first) return HistoricalFrame(wait = first - time)
        val local = time - first
        val step = local / effect.period
        val current = ((step + 1) % count).toInt()
        val position = local % effect.period
        if (position >= effect.duration) {
            return HistoricalFrame(current, current, wait = effect.period - position)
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
