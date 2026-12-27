package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Rect
import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import me.rerere.rikkahub.ui.pages.reading.SolidVolume
import me.rerere.rikkahub.ui.pages.software.DiaryCurtain
import me.rerere.rikkahub.ui.pages.software.SkyEvent
import me.rerere.rikkahub.ui.pages.software.observatory
import me.rerere.rikkahub.ui.pages.software.observatoryPaper
import me.rerere.rikkahub.ui.pages.software.rememberObservatoryAtlas
import me.rerere.rikkahub.ui.pages.software.visual.EnvelopeLook
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.archivePaper
import me.rerere.rikkahub.ui.pages.software.visual.envelope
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
import androidx.compose.ui.test.performScrollToKey
import me.rerere.rikkahub.ui.pages.software.visual.HabitatObjectUi
import me.rerere.rikkahub.ui.pages.software.visual.HabitatRuntimeUi
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import me.rerere.rikkahub.ui.pages.software.homeNodes
import me.rerere.rikkahub.ui.pages.software.visual.HabitatScreen
import me.rerere.rikkahub.ui.pages.software.visual.HomeHero
import me.rerere.rikkahub.ui.pages.software.visual.TraceUi
import androidx.compose.ui.unit.dp
import kotlin.uuid.Uuid
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyRecord
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyLens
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
            check(sky.galaxyIds.size == 6 && overview.driftingAtoms.size == 58)
            fun lens() = "atoms=1000 galaxies=6 drift=58 pose=" + camera.pose()
            shots.frame(if (night) "Night" else "Day", "p14.field", lens())
            if (night) {
                compose.runOnIdle {
                    camera.orbit(110f, -32f, focused = false)
                    camera.zoomBy(1.13f)
                }
                compose.mainClock.advanceTimeBy(180L)
                shots.frame("Orbit", "p14.field", lens())
            }
        }
        val model = P14Fixture.snapshot(1369, focused = true)
        val scene = P14Fixture.scene(model, w, focus = true)
        val camera = UniverseCamera(initialZoom = .84f)
        camera.applyPose(checkNotNull(GalaxyLens.from(sky, "g0")).closeUp(camera.pose()))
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
            down(Offset(width * .86f, height * .97f))
            for (i in 1..8) moveTo(Offset(width * (.86f - i * .04f), height * .97f), 40)
        }
        compose.runOnIdle { check((record.drag ?: 0f) in 0.34f..0.62f) }
        shots.frame("Half-turn")
        compose.onNodeWithTag("p14.surface").performTouchInput {
            for (i in 1..5) moveTo(Offset(width * (.54f + i * .05f), height * .97f), 40)
            up()
        }
        compose.runOnIdle { check(!record.lyrics && record.drag == null) }
        shots.frame("Reversed")
        compose.onNodeWithTag("p14.surface").performTouchInput {
            down(Offset(width * .86f, height * .97f))
        }
        // Dispatch across frames so the recorder sees the intermediate poses.
        for (i in 1..16) {
            compose.onNodeWithTag("p14.surface").performTouchInput {
                moveTo(Offset(width * (.86f - i * .046f), height * .97f), 40)
            }
            compose.awaitUniverseFrame()
        }
        compose.onNodeWithTag("p14.surface").performTouchInput {
            up()
        }
        compose.runOnIdle { check(record.lyrics) }
        shots.frame("Lyrics", "memory.record.mini.disc")
        compose.onNodeWithTag("memory.record.face").performClick()
        compose.runOnIdle { check(!record.lyrics) }
        shots.frame("Returned", "memory.record.face")
        repeat(18) {
            compose.runOnIdle { camera.orbit(-7f, -5f, focused = true, viewportPx = w.widthPx) }
            compose.awaitUniverseFrame()
        }
        shots.frame("Inclination")
        shots.show(w.copy(reduced = true, lowGpu = true, noShader = true)) {
            P14Field(model, scene, camera, tools = false)
        }
        shots.frame("LowGPU")
        shots.show(w.copy(night = false)) { P14Archive(overview) }
        shots.frame("Archive")
        shots.show(w.copy(night = false, reduced = true)) {
            HomeHero("12.27", homeNodes({}, {}, {}, {}, {}), {}, "夜色", 0.dp)
        }
        shots.frame("Home")
        shots.show(w.copy(reduced = true)) {
            HabitatScreen(List(3) { TraceUi("note-$it", "窗边的手记", "阅读", 1L, false) },
                onOpenTrace = {}, onOpenJournal = {}, onOpenDaddyHome = {}, onOpenVault = {},
                vaultLabel = "私库", onBack = null, statusInset = 0.dp, bottomInset = 0.dp)
        }
        shots.frame("Habitat")
    }

    @Test fun walkDownstairs() {
        val shots = P14Capture(compose)
        val w = P14Window(width = 390, height = 844, night = false)
        val notes = listOf("窗边的手记", "读到页尾", "写一封信").mapIndexed { i, title ->
            TraceUi("note-$i", title, "阅读", 1L, false)
        }
        var opened = ""
        var visits = 0
        val displayed = HabitatObjectUi("o1", "夜航", "书签", 5, 0, favorite = true)
        shots.show(w) {
            HabitatScreen(notes, roomObjects = listOf(displayed),
                onOpenTrace = { opened = it; visits++ }, onOpenJournal = {}, onOpenDaddyHome = {},
                onOpenVault = {}, vaultLabel = "私库", onBack = null, statusInset = 0.dp, bottomInset = 0.dp,
                runtime = HabitatRuntimeUi(runningCount = 2))
        }
        shots.frame("Studio")
        val floors = compose.onNodeWithTag("software.habitat.floors")
        floors.performTouchInput { down(Offset(width*.10f,height*.28f)) }
        shots.frame("West")
        for (i in 1..10) {
            floors.performTouchInput { moveTo(Offset(width*(.10f+.08f*i),height*.28f), 40L) }
            compose.awaitUniverseFrame()
        }
        shots.frame("East")
        floors.performTouchInput { up() }
        compose.onNodeWithTag("software.habitat.paper.0").performClick()
        compose.runOnIdle { check(opened == "note-0" && visits == 1) }
        floors.performScrollToKey("collection")
        shots.frame("Collection")
        floors.performScrollToKey("machine")
        shots.frame("Engine")
        floors.performScrollToKey("head")
        shots.frame("Upstairs")
    }

    @Test fun printedAndOpticalSurfaces() {
        val shots = P14Capture(compose)
        val w = P14Window(width = 390, height = 844)
        shots.show(w.copy(reduced = true)) {
            DiaryCurtain(emptyList(), "2026-12-27", rememberLazyListState(), false,
                true, 0f, { _, _ -> }, {}, remember { mutableFloatStateOf(.32f) })
        }
        shots.frame("Diary")
        val day = w.copy(night = false, reduced = true)
        val title = ReadingItemEntity("r1", "object", "fixture", 1, "晚风里的河", "晚舟",
            "text", "", createdAt = 1L, updatedAt = 1L)
        shots.show(day) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SolidVolume(title, 0f, Modifier.size(320.dp), yaw = -.68f, pitch = .23f)
            }
        }
        shots.frame("Reading")
        shots.show(day) {
            val p = Infoset.palette
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width * .38f
                envelope(Rect(center.x - w, center.y - .61f * w, center.x + w, center.y + .61f * w),
                    EnvelopeLook(), p, archivePaper(p))
            }
        }
        shots.frame("Mailbox")
        val ready = java.util.concurrent.atomic.AtomicBoolean()
        var index by mutableIntStateOf(0)
        shots.show(day) {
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
            shots.frame("Observatory-" + event.name)
        }
    }
}
