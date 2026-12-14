package me.rerere.rikkahub.ui.pages.software.universe

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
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
                if (now - last >= 48_000_000L) {
                    clock.floatValue += (now - last).coerceAtMost(100_000_000L) * 1e-9f
                    last = now
                }
            }
        }
    }
    return clock
}

internal fun starPulse(seconds: Float, phase: Float) = .78f + sin(seconds * 1.3f + phase) * .22f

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

@Composable
internal fun SkyTilt(camera: UniverseCamera, enabled: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(camera, enabled, context, view) {
        if (!enabled) return@DisposableEffect onDispose {}
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gyro = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        if (sensors == null || gyro == null) return@DisposableEffect onDispose {}
        val x = SkyDrift()
        val y = SkyDrift()
        val listener = object : SensorEventListener {
            private var last = 0L
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val dt = if (last == 0L) 0f else (event.timestamp - last) * 1e-9f
                last = event.timestamp
                val dx = x.step(event.values[1], dt)
                val dy = y.step(event.values[0], dt)
                if (dx == 0f && dy == 0f) return
                when (view.display?.rotation) {
                    Surface.ROTATION_90 -> camera.shiftBearing(-dy, dx)
                    Surface.ROTATION_180 -> camera.shiftBearing(-dx, -dy)
                    Surface.ROTATION_270 -> camera.shiftBearing(dy, -dx)
                    else -> camera.shiftBearing(dx, dy)
                }
            }
        }
        sensors.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_UI)
        onDispose { sensors.unregisterListener(listener) }
    }
}
