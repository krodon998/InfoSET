package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import me.rerere.rikkahub.ui.pages.software.SkyEvent
import me.rerere.rikkahub.ui.pages.software.observatory
import me.rerere.rikkahub.ui.pages.software.observatoryPaper
import me.rerere.rikkahub.ui.pages.software.rememberObservatoryAtlas
import org.junit.Rule
import org.junit.Test

/** Actual observatory drawing components at fixed event endpoints. Not route/animation proof. */
class FreshVisualObservatoryTest {
    @get:Rule val compose = createComposeRule()
    @Test fun fixedEventStills() {
        val shots = P14Capture(compose)
        val ready = java.util.concurrent.atomic.AtomicBoolean()
        var index by mutableIntStateOf(0)
        shots.show(P14Window(night = false, reduced = true)) {
            val atlas = rememberObservatoryAtlas()
            Canvas(Modifier.fillMaxSize().background(observatoryPaper)) {
                val event = SkyEvent.entries[index]
                observatory(event.hour.toFloat(), event, 1.6f, 1f, 1f, .8f, false, atlas)
                ready.set(atlas != null)
            }
        }
        compose.waitUntil(10_000) { ready.get() }
        SkyEvent.entries.forEachIndexed { i, event ->
            compose.runOnIdle { index = i }
            compose.awaitUniverseFrame()
            captureJourneyWindow("fresh-observatory-${event.name}.png")
        }
    }
}
