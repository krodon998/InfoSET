package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import kotlin.coroutines.coroutineContext

object AmbientRotationPolicy {
    const val IDLE_DELAY_MS = 10_000L
    const val PERIOD_SECONDS = 6f * 60f

    fun allowed(
        active: Boolean,
        reducedMotion: Boolean,
        lowGpu: Boolean,
        thermalSevere: Boolean,
        enabled: Boolean,
        moving: Boolean,
    ): Boolean =
        active &&
            !reducedMotion &&
            !lowGpu &&
            !thermalSevere &&
            enabled &&
            !moving

    fun radiansForSeconds(seconds: Float): Float =
        seconds * (2f * kotlin.math.PI.toFloat() / PERIOD_SECONDS)
}

@Composable
fun UniverseAmbientRotationEffect(
    enabled: Boolean,
    moving: Boolean,
    interactionEpoch: Int,
    onFrame: (deltaSeconds: Float) -> Unit,
) {
    val env = Infoset.env
    LaunchedEffect(
        enabled,
        moving,
        interactionEpoch,
        env.active,
        env.reducedMotion,
        env.lowGpu,
        env.thermalSevere,
    ) {
        if (
            !AmbientRotationPolicy.allowed(
                active = env.active,
                reducedMotion = env.reducedMotion,
                lowGpu = env.lowGpu,
                thermalSevere = env.thermalSevere,
                enabled = enabled,
                moving = moving,
            )
        ) {
            return@LaunchedEffect
        }

        delay(AmbientRotationPolicy.IDLE_DELAY_MS)
        var previousNanos = -1L
        while (coroutineContext.isActive) {
            withFrameNanos { now ->
                if (previousNanos >= 0L) {
                    val deltaSeconds =
                        ((now - previousNanos) / 1_000_000_000f)
                            .coerceIn(0f, .10f)
                    onFrame(deltaSeconds)
                }
                previousNanos = now
            }
        }
    }
}
