package me.rerere.rikkahub.ui.pages.software.universe

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.metrics.performance.JankStats

@Stable
class JankBudgetController {
    private val ring = BooleanArray(WINDOW_SIZE)
    private var count = 0
    private var cursor = 0
    private var jankCount = 0

    var degraded by mutableStateOf(false)
        private set

    val message: String?
        get() = if (degraded) "已为流畅度简化画面" else null

    fun recordFrame(isJank: Boolean) {
        if (count == WINDOW_SIZE) {
            if (ring[cursor]) jankCount -= 1
        } else {
            count += 1
        }
        ring[cursor] = isJank
        if (isJank) jankCount += 1
        cursor = (cursor + 1) % WINDOW_SIZE
        if (count < WINDOW_SIZE) return

        val ratio = jankCount.toFloat() / WINDOW_SIZE
        if (!degraded && ratio > DEGRADE_THRESHOLD) {
            degraded = true
        } else if (degraded && ratio <= RECOVERY_THRESHOLD) {
            degraded = false
        }
    }

    fun reset() {
        ring.fill(false)
        count = 0
        cursor = 0
        jankCount = 0
        degraded = false
    }

    companion object {
        const val WINDOW_SIZE = 120
        const val DEGRADE_THRESHOLD = 0.25f
        const val RECOVERY_THRESHOLD = 0.10f
    }
}

@Composable
fun rememberJankBudgetController(): JankBudgetController =
    remember { JankBudgetController() }

@Composable
fun TrackUniverseJank(controller: JankBudgetController) {
    val view = LocalView.current
    DisposableEffect(view, controller) {
        val activity = view.context.findActivity()
        if (activity == null) {
            onDispose { }
        } else {
            val stats =
                JankStats.createAndTrack(activity.window) { frameData ->
                    controller.recordFrame(frameData.isJank)
                }
            onDispose {
                stats.isTrackingEnabled = false
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
