package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyCardSheet
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyMorphologyCode
import me.rerere.rikkahub.ui.pages.software.universe.GalaxySceneFlags
import me.rerere.rikkahub.ui.pages.software.universe.SceneStarFlags
import me.rerere.rikkahub.ui.pages.software.universe.SpecimenFlight
import me.rerere.rikkahub.ui.pages.software.universe.StarLifecycleCode
import me.rerere.rikkahub.ui.pages.software.universe.UniverseCamera
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSearch
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSearchOverlay
import org.junit.Rule
import org.junit.Test

class MemoryUniverseP14SkyTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun capture() {
        val shots = P14Capture(compose)
        val w = P14Window()
        for (count in listOf(0, 100, 1000, 5000)) {
            val model = P14Fixture.snapshot(count, groups = if (count == 1000) 12 else 6)
            val scene = P14Fixture.scene(model, w)
            check(scene.starAtomIds.size == count)
            check(scene.galaxyFlags[2] and GalaxySceneFlags.CURRENT_FOCUS != 0)
            if (count > 0) {
                check(scene.galaxyFlags[5] and GalaxySceneFlags.DORMANT != 0)
                check(scene.galaxyMorphology[3] == GalaxyMorphologyCode.RING)
                check(scene.bridgeFromGalaxy.isNotEmpty() && model.driftingAtoms.isNotEmpty())
            }
            val camera = UniverseCamera(initialZoom = .8f)
            val note = "atoms=$count galaxies=${scene.galaxyIds.size} bridges=${scene.bridgeFromGalaxy.size}"
            shots.show(w) { P14Field(model, scene, camera) }
            shots.frame("P14-sky-$count", "memory.universe.footer", note)
            if (count == 1000) {
                compose.runOnIdle {
                    camera.orbit(110f, -32f, focused = false)
                    camera.zoomBy(1.3f)
                }
                compose.mainClock.advanceTimeBy(180L)
                shots.frame("P14-sky-orbit", "memory.universe.footer", note)
            }
        }
        val model = P14Fixture.snapshot(24, focused = true)
        val scene = P14Fixture.scene(model, w, focus = true)
        fun proof(name: String, id: String, flags: Int, wide: Boolean = false) {
            val i = scene.starAtomIds.indexOf(id)
            check(i >= 0 && scene.starFlags[i] and flags == flags)
            val camera = UniverseCamera(initialZoom = if (wide) 1.16f else 2.16f)
            camera.target(scene.starWorldX[i], scene.starWorldY[i], scene.starWorldZ[i])
            val point = checkNotNull(SpecimenFlight.from(scene, id, camera.pose())).project()
            check(point.x == w.widthPx / 2 && point.y == w.heightPx / 2)
            var picked by mutableStateOf<String?>(null)
            shots.show { P14Field(model, scene, camera, selected = picked, onSelect = { picked = it }) }
            val tag = "memory.universe.semantic.atom/$id"
            val target = compose.onNodeWithTag(tag).assertIsDisplayed()
            val bounds = target.fetchSemanticsNode().boundsInRoot
            check(bounds.width >= 72f && bounds.height >= 72f)
            if (!wide) {
                target.performSemanticsAction(SemanticsActions.OnClick)
                compose.runOnIdle { check(picked == id) }
            }
            val note = "atom=$id index=$i flags=${scene.starFlags[i]} life=${scene.starLifecycle[i]} " +
                "selected=$picked zoom=${camera.zoom} center=${point.x},${point.y}"
            shots.frame("P9-$name", tag, note)
        }
        proof("high-core-bulge", "a0", SceneStarFlags.CORE or SceneStarFlags.BULGE, wide = true)
        proof("new-high-core-pinned", "a0", SceneStarFlags.PINNED or SceneStarFlags.CORE)
        check(scene.starLifecycle[scene.starAtomIds.indexOf("a1")] == StarLifecycleCode.DORMANT)
        proof("dormant", "a1", 0)
        proof("white-dwarf", "a2", SceneStarFlags.WHITE_DWARF)
        proof("accretion-disk", "a3", SceneStarFlags.ACCRETION)
        check(scene.starFlags[scene.starAtomIds.indexOf("a5")] and SceneStarFlags.BINARY != 0)
        proof("binary", "a4", SceneStarFlags.BINARY)
        check(scene.starAtomIds.indexOf("a6") in scene.companionOwnerStar)
        proof("multi-membership-companion", "a6", 0)

        val camera = UniverseCamera()
        shots.show {
            Box {
                P14Field(model, scene, camera)
                GalaxyCardSheet(model.activeGalaxies.first(), model, {}, onManage = {})
            }
        }
        shots.frame("P14-dossier", "memory.galaxy.card")
        compose.onNodeWithText("展开").performClick()
        compose.onNodeWithText("收起").assertIsDisplayed()
        shots.frame("P14-dossier-open", "memory.galaxy.card")

        var query by mutableStateOf("")
        var chosen by mutableStateOf<String?>(null)
        shots.show {
            Box {
                P14Field(model, scene, camera)
                UniverseSearchOverlay(
                    query,
                    UniverseSearch.search(model, query),
                    {},
                    { query = it },
                    { chosen = it.id }
                )
            }
        }
        val input = "memory.universe.search.input"
        shots.frame("P14-search-empty", input)
        for ((suffix, text) in listOf("miss" to "未曾收录".repeat(20), "hits" to "河", "alias" to "旧手记")) {
            compose.onNodeWithTag(input).performTextReplacement(text)
            compose.runOnIdle { check(query == text) }
            shots.frame("P14-search-$suffix", input, "matches=${UniverseSearch.search(model, query).size}")
        }
        compose.onNode(
            hasText(model.activeGalaxies.first().name) and hasAnyAncestor(hasTestTag("memory.universe.search.panel"))
        ).performClick()
        compose.runOnIdle { check(chosen == "g0") }
    }
}
