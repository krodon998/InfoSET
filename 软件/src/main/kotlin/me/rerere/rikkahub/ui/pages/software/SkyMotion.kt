package me.rerere.rikkahub.ui.pages.software

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion

/** An unwrapped clock in hours. Crossing midnight or the atan2 seam never reverses the wheel. */
internal fun dialStep(previous: Float, next: Float): Float {
    val d = next - previous
    return (-atan2(sin(d), cos(d)) * (12 / PI)).toFloat()
}

internal fun dayHour(value: Float): Float = ((value % 24f + 24f) % 24f)

internal fun observationTarget(start: Float, hour: Int): Float = start + 24f + dayHour(hour - start)

internal fun skyTime(hours: Float): String {
    val minutes = (dayHour(hours) * 60f).toInt().coerceIn(0, 1439)
    return (minutes / 60).toString().padStart(2, '0') +
        ":" +
        (minutes % 60).toString().padStart(2, '0')
}

internal enum class SkyEvent(val title: String, val hour: Int) {
    Pair("双星合相", 19),
    Shower("流星雨", 23),
    Aurora("极光", 3),
    Eclipse("月全食", 0),
}

internal fun Float.rise(from: Float, to: Float): Float {
    val x = ((this - from) / (to - from)).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

internal fun directedTarget(start: Float, hour: Int, forward: Boolean): Float =
    if (forward) observationTarget(start, hour) else start - 24f - dayHour(start - hour)

/**
 * All visual tracks sample one reversible playhead. The write barrier is never an animation
 * callback.
 */
internal object SkyCues {
    const val STOP = InfosetMotion.EPIC + InfosetMotion.SHORT
    const val CRACK = STOP - InfosetMotion.SHORT
    const val SKY = CRACK + InfosetMotion.LONG + InfosetMotion.SHORT
    const val DRAW = SKY - 4 * InfosetMotion.STAGGER
    const val LIFT = DRAW + InfosetMotion.STAGGER
    const val SCAN = LIFT + 2 * InfosetMotion.STAGGER
    const val BODY = SCAN + 2 * InfosetMotion.STAGGER
    const val END = BODY + InfosetMotion.MID

    fun at(ms: Float): SkyFrame {
        val turn = (ms / STOP).coerceIn(0f, 1f)
        // Wind up, sprint, then catch the detent. The last click follows a short hold.
        val rotation =
            if (turn >= 1f) 1f
            else
                .14f * turn.rise(0f, .28f) +
                    .785f * turn.rise(.215f, .684f) +
                    .067f * turn.rise(.64f, .825f) +
                    .008f * turn.rise(.89f, 1f)
        // The half-beat after fracture separates the ink front from the approaching sky.
        val gap = ((ms - CRACK) / (SKY - CRACK)).coerceIn(0f, 1f)
        val bloom =
            if (gap >= 1f) 1f
            else .22f * gap.rise(0f, .235f) + .47f * gap.rise(.31f, .62f) + .31f * gap.rise(.6f, 1f)
        return SkyFrame(
            flight = rotation.coerceIn(0f, 1f),
            reveal = bloom.coerceIn(0f, 1f),
            settle = ms.rise(LIFT.toFloat(), (LIFT + InfosetMotion.MID).toFloat()),
            scan = ms.rise(SCAN.toFloat(), (SCAN + InfosetMotion.MID).toFloat()),
            body = ms.rise(BODY.toFloat(), END.toFloat()),
        )
    }

    /** An attempted rewind after drawing can revisit the sky, never the write phase. */
    fun scrub(origin: Float, movedHours: Float, forward: Boolean, drawn: Boolean): Float {
        val min = if (drawn) STOP.toFloat() else 0f
        val max = if (drawn) END.toFloat() else DRAW.toFloat()
        val fraction = (if (forward) movedHours else -movedHours) / 12f
        return (origin + (max - min) * fraction).coerceIn(min, max)
    }
}

internal data class SkyFrame(
    val flight: Float,
    val reveal: Float,
    val settle: Float,
    val scan: Float,
    val body: Float,
)

internal enum class SkyPhase {
    Idle,
    Finding,
    Approach,
    Writing,
    Reveal,
    Open,
    Return;

    val busy
        get() = this != Idle && this != Open

    val canSeek
        get() = this == Approach || this == Reveal

    val canSkip
        get() = canSeek || this == Finding || this == Writing

    fun afterApproach(history: Boolean): SkyPhase =
        if (this != Approach) this else if (history) Reveal else Writing
}
