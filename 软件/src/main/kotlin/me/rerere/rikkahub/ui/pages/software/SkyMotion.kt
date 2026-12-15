package me.rerere.rikkahub.ui.pages.software

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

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
