package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Clock angles use the device's civil time. No location request or sunrise prediction. */
internal fun civilDay(at: Long, zone: ZoneId = ZoneId.systemDefault()): Float =
    Instant.ofEpochMilli(at).atZone(zone).toLocalTime().toSecondOfDay() / 86400f

@Composable
internal fun rememberDaylight(): Float {
    val active = Infoset.env.active
    return produceState(civilDay(System.currentTimeMillis()), active) {
        while (active) {
            val now = System.currentTimeMillis()
            value = civilDay(now)
            delay(60000L - now % 60000L)
        }
    }.value
}

internal fun dayHeight(time: Float): Float = -cos(time * (2f * PI.toFloat()))

internal fun dayLight(time: Float): Float = ((dayHeight(time) + .24f) / .75f).coerceIn(0f, 1f)

internal fun twilight(time: Float): Float {
    val height = dayHeight(time)
    return (1f - height * height * 8.6f).coerceIn(0f, 1f)
}

internal fun skyTrack(time: Float): Float = .5f - .33f * dayHeight(time)

internal fun orbitalAngle(index: Int, count: Int): Float =
    ((index.toFloat() / count.coerceAtLeast(1)) - .25f) * TAU

internal fun nodeX(index: Int, count: Int) = cos(orbitalAngle(index, count))
internal fun nodeY(index: Int, count: Int) = sin(orbitalAngle(index, count))

internal fun eclipseFront(progress: Float): Float {
    val u = progress.coerceIn(0f, 1f)
    return 1f - u * u * (3f - 2f * u)
}
