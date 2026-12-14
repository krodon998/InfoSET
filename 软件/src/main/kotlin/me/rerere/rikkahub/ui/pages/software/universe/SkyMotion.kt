package me.rerere.rikkahub.ui.pages.software.universe

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Surface
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/** Read by draw only. No per-star coroutine or independent camera. */
@Composable
internal fun rememberSkyLight(running: Boolean): State<Float> {
    val clock = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        var last = withInfiniteAnimationFrameNanos { it }
        while (true) {
            withInfiniteAnimationFrameNanos { now ->
                // Match the actual display cadence. The same frame also consumes gyro input.
                clock.floatValue += (now - last).coerceIn(0L, 50_000_000L) * 1e-9f
                last = now
            }
        }
    }
    return clock
}

internal fun starPulse(seconds: Float, phase: Float): Float {
    val slow = sin(seconds * (.90f + phase * .105f) + phase)
    val glint = sin(seconds * (1.71f + phase * .128f) + phase * 2.4f)
    return .78f + slow * .164f + glint * .056f
}

/** A leaky integrator rejects static sensor bias and stays within four degrees. */
internal class SkyDrift {
    var offset = 0f
        private set

    fun step(velocity: Float, seconds: Float): Float {
        if (!velocity.isFinite() || !seconds.isFinite() || seconds <= 0f) return 0f
        val previous = offset
        val dt = seconds.coerceAtMost(.06f)
        val speed = if (abs(velocity) < .026f) 0f else velocity.coerceIn(-3f, 3f)
        offset = (offset * exp(-2.8f * dt) + speed * dt * .24f).coerceIn(-.065f, .065f)
        if (abs(offset) < .0002f) offset = 0f
        return offset - previous
    }
}

/** Integrate the hardware timestamps, then interpolate at display time. A slow
 * sensor never steps the camera directly. No snapshot writes from callbacks. */
internal class SkyAxis {
    private val target = SkyDrift()
    private var shown = 0f
    private var last = 0L

    fun sample(value: Float, at: Long) {
        if (!value.isFinite() || at <= last) return
        if (last != 0L) target.step(value, (at - last) * 1e-9f)
        last = at
    }

    fun advance(seconds: Float, now: Long): Float {
        if (!seconds.isFinite() || seconds <= 0f || last == 0L) return 0f
        val dt = seconds.coerceAtMost(.05f)
        if (now - last > 85_000_000L) target.step(0f, dt)
        val remaining = target.offset - shown
        val delta = if (abs(remaining) < .00001f) remaining else remaining * (1f - exp(-32f * dt))
        shown += delta
        return delta
    }
}

@Composable
internal fun SkyTilt(camera: UniverseCamera, enabled: Boolean, focused: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    LaunchedEffect(camera, enabled, context, view, focused) {
        if (!enabled) return@LaunchedEffect
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return@LaunchedEffect
        val gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: return@LaunchedEffect
        val x = SkyAxis()
        val y = SkyAxis()
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val a = event.values[1]
                val b = event.values[0]
                val at = event.timestamp
                when (view.display?.rotation) {
                    Surface.ROTATION_90 -> {
                        x.sample(-b, at)
                        y.sample(a, at)
                    }
                    Surface.ROTATION_180 -> {
                        x.sample(-a, at)
                        y.sample(-b, at)
                    }
                    Surface.ROTATION_270 -> {
                        x.sample(b, at)
                        y.sample(-a, at)
                    }
                    else -> {
                        x.sample(a, at)
                        y.sample(b, at)
                    }
                }
            }
        }
        if (!sensors.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_GAME)) return@LaunchedEffect
        try {
            var last = withInfiniteAnimationFrameNanos { it }
            while (true) {
                withInfiniteAnimationFrameNanos { now ->
                    val dt = (now - last) * 1e-9f
                    last = now
                    val elapsed = SystemClock.elapsedRealtimeNanos()
                    val dx = x.advance(dt, elapsed)
                    val dy = y.advance(dt, elapsed)
                    if (dx != 0f || dy != 0f) camera.shiftBearing(dx, dy, focused)
                }
            }
        } finally {
            sensors.unregisterListener(listener)
        }
    }
}
