package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import kotlin.uuid.Uuid
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyRecord
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyRecordSurface
import me.rerere.rikkahub.ui.pages.software.universe.RecordViewportPolicy
import me.rerere.rikkahub.ui.pages.software.universe.UniverseCamera
import me.rerere.rikkahub.ui.pages.software.universe.recordSwipe
import org.junit.Rule
import org.junit.Test

/** Android PixelCopy, the production sky and record controls, and a disposable in-memory catalogue. */
class AtlasMotionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun skyAndRecord() {
        val shots = P14Capture(compose)
        val w = P14Window(width = 390, height = 844)
        val overview = P14Fixture.snapshot(1000)
        val sky = P14Fixture.scene(overview, w)
        for (night in listOf(false, true)) {
            val camera = UniverseCamera(initialZoom = .84f)
            shots.show(w.copy(night = night)) { P14Field(overview, sky, camera) }
            shots.frame(if (night) "Night" else "Day")
        }
        val model = P14Fixture.snapshot(1369, focused = true)
        val scene = P14Fixture.scene(model, w, focus = true)
        val camera = UniverseCamera()
        val record = GalaxyRecord("g0", playing = false)
        val actor = Uuid.random()
        val requester = FocusRequester()
        var footer by mutableIntStateOf(0)
        val top = 84
        shots.show(w) {
            val offset = RecordViewportPolicy.verticalShift(w.heightPx.toInt(), top, footer)
            Box(Modifier.fillMaxSize().recordSwipe(record, top.toFloat(), w.heightPx - footer)) {
                P14Field(model, scene, camera, Modifier.graphicsLayer { translationY = offset }, tools = false)
                GalaxyRecordSurface(
                    record, model, actor, "g0", true, true, false, 24.dp, {}, requester,
                    {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { footer = it }, offset, top, {},
                )
            }
        }
        shots.frame("Record", "memory.record.face")
        compose.onNodeWithTag("p14.surface").performTouchInput {
            swipeLeft(startX = width * .86f, endX = width * .15f, y = height * .97f, durationMillis = 680)
        }
        compose.runOnIdle { check(record.lyrics) }
        shots.frame("Lyrics", "memory.record.mini.disc")
        compose.onNodeWithTag("memory.record.face").performClick()
        compose.runOnIdle { check(!record.lyrics) }
        shots.frame("Returned", "memory.record.face")
    }
}
