package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import me.rerere.rikkahub.ui.pages.software.universe.NebulaHitIndex
import me.rerere.rikkahub.ui.pages.software.universe.NebulaInfoSheet
import me.rerere.rikkahub.ui.pages.software.universe.NebulaVisual
import me.rerere.rikkahub.ui.pages.software.universe.SpecimenFlight
import me.rerere.rikkahub.ui.pages.software.universe.UniverseCamera
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaPresentation
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaReadModel
import me.rerere.rikkahub.ui.pages.software.universe.events.RecentPhenomenaSheet
import me.rerere.rikkahub.ui.pages.software.universe.inspector.EventDetailScreen
import org.junit.Rule
import org.junit.Test

class MemoryUniverseP14PhenomenaTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun capture() {
        val shots = P14Capture(compose)
        val w = P14Window(width = 390, height = 844)
        val camera = UniverseCamera(initialZoom = .72f)
        val model = P14Fixture.snapshot(100, focused = true)
        val scene = P14Fixture.scene(model, w, focus = true)
        val clouds = List(4) { i ->
            NebulaVisual(
                "n$i",
                List(4) { "a${i + it * 6}" },
                .82,
                4,
                3,
                3,
                if (i == 0) "proposal" else null,
                listOf("g$i"),
            )
        }
        val hits = NebulaHitIndex()
        val center = checkNotNull(SpecimenFlight.from(scene, "a0", camera.pose())).project()
        var selected by mutableStateOf<String?>(null)
        var requested = false
        shots.show(w) {
            Box {
                P14Field(model, scene, camera, nebulae = clouds.take(1), clouds = hits)
                selected?.let { id ->
                    NebulaInfoSheet(clouds.single { it.fingerprint == id }, { selected = null }, { requested = true })
                }
            }
        }
        shots.frame("P14-nebula-one", "p14.field")
        compose.runOnIdle {
            check(hits.size() == 1)
            selected = hits.hit(center.x, center.y)
            check(selected == "n0")
        }
        shots.frame("P14-nebula-info", "memory.nebula.establish")
        compose.onNodeWithTag("memory.nebula.establish").performClick()
        compose.runOnIdle { check(requested) }
        val variants = mapOf("four" to w, "fallback" to w.copy(noShader = true), "low" to w.copy(lowGpu = true))
        for ((name, window) in variants) {
            val index = NebulaHitIndex()
            shots.show(window) { P14Field(model, scene, camera, nebulae = clouds, clouds = index) }
            shots.frame("P14-nebula-$name", "p14.field", "nebulae=4")
            compose.runOnIdle { check(index.size() == 4) }
        }
        shots.checkIdleSurface("nebula-low")
        val log = P14Fixture.snapshot(1000, events = 20)
        val all = PhenomenaReadModel.presentAll(log.events, log.atoms.associate { it.id to it.topic.orEmpty() })
        check(all.size == 20 && all.any { it.seen } && all.any { !it.seen })
        var current by mutableStateOf<PhenomenaPresentation?>(null)
        var showLog by mutableStateOf(false)
        shots.show(w.copy(scale = 2f, reduced = true)) {
            val event = current
            if (event == null) {
                Box {
                    P14Archive(log)
                    me.rerere.rikkahub.ui.pages.software.universe.RecentSkyAction({ showLog = true })
                    if (showLog) RecentPhenomenaSheet(all, { showLog = false }, { current = it })
                }
            } else {
                EventDetailScreen(event, { current = null }, {})
            }
        }
        shots.frame("P14-events", "memory.phenomena.recent", "atoms=1000 events=20")
        compose.onNodeWithTag("memory.phenomena.recent").performClick()
        shots.frame("P14-events-log", "memory.phenomena.item.e0")
        compose.onNodeWithTag("memory.phenomena.item.e0").performClick()
        compose.runOnIdle { check(current == all.first()) }
        shots.frame("P14-event", "memory.phenomena.detail")
        val tag = "memory.phenomena.detail.technical.toggle"
        compose.reveal(tag)
        compose.onNodeWithTag(tag).performClick()
        compose.onNodeWithText(all.first().technicalFacts.first()).performScrollTo().assertIsDisplayed()
        shots.frame("P14-event-facts", tag)
    }
}
