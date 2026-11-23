package com.odinwinchester.windowshome

enum class HistoricalEffect(val period: Long, val duration: Long) {
    FLIP(7_000, 560), PEEK(6_500, 440), CYCLE(7_500, 480), SURFACE(8_500, 640)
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

/** Deadlines vary by ID and step without running timers or replaying missed transitions. */
class TileSchedule(val startedAt: Long, private val seed: Int, private val spread: Long = 2_200L) {
    fun sample(now: Long, period: Long, duration: Long, count: Int): HistoricalFrame {
        if (count < 2) return HistoricalFrame()
        val elapsed = (now - startedAt).coerceAtLeast(0L)
        val window = spread.coerceIn(0L, (period - duration - 1).coerceAtLeast(0L))
        fun deadline(step: Long): Long {
            val mixed = ((step * 0x9E3779B9L) xor (seed.toLong() * 0x85EBCA6BL))
            val offset = Math.floorMod((mixed xor (mixed ushr 16)) * 0x27D4EB2DL, window + 1)
            return step * period + offset
        }
        var step = elapsed / period
        if (step > 0 && elapsed < deadline(step)) step--
        val wait = deadline(step + 1) - elapsed
        val current = (step % count).toInt()
        if (step == 0L) return HistoricalFrame(wait = wait)
        val age = elapsed - deadline(step)
        if (age >= duration) return HistoricalFrame(current, current, wait = wait)
        val linear = age / duration.toFloat()
        val progress = linear * linear * (3f - 2f * linear)
        return HistoricalFrame(((step - 1) % count).toInt(), current, progress, 16)
    }
}

object AppTileMotion {
    fun effect(hasIcon: Boolean, hasSummary: Boolean, heightDp: Float): HistoricalEffect? = when {
        hasSummary && heightDp >= 56f -> HistoricalEffect.PEEK
        hasIcon && heightDp > 0f -> HistoricalEffect.SURFACE
        else -> null
    }

    // Scale the complete face uniformly about the fixed center of the cell.
    fun surfaceScale(frame: HistoricalFrame): Float =
        1f - .14f * (4f * frame.progress * (1f - frame.progress))
}

fun cycleAppointments(appointments: List<Appointment>, showTime: Boolean): List<Appointment> =
    appointments.distinctBy { it.title to if (showTime) it.start else null }

fun publicTileSummary(notices: List<Notice>, packageName: String?, profile: Long?, excluding: String? = null): String? =
    notices.firstNotNullOfOrNull { notice ->
        notice.summary?.takeIf {
            it.isNotBlank() && it != excluding && (packageName == null || notice.packageName == packageName && notice.profile == profile)
        }
    }
