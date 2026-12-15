package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.ui.pages.software.MemoryDisplayMode
import me.rerere.rikkahub.ui.pages.software.universe.AtlasAddress
import me.rerere.rikkahub.ui.pages.software.universe.AtlasTransfer
import me.rerere.rikkahub.ui.pages.software.universe.AtlasTransferInk
import me.rerere.rikkahub.ui.pages.software.universe.LocalAtlasTransfer
import me.rerere.rikkahub.ui.pages.software.universe.SpecimenFlight
import me.rerere.rikkahub.ui.pages.software.universe.SpecimenTrace
import me.rerere.rikkahub.ui.pages.software.universe.UniverseCamera
import me.rerere.rikkahub.ui.pages.software.universe.UniverseToolbar
import me.rerere.rikkahub.ui.pages.software.universe.atlasLayer
import me.rerere.rikkahub.ui.pages.software.universe.specimenPoint
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.rikkahub.ui.pages.software.visual.archivePaper
import org.junit.Rule
import org.junit.Test

class MemoryUniverseP14ContinuityTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun capture() {
        val shots = P14Capture(compose)
        atlas(shots)
        specimen(shots)
    }

    private fun sample(take: (String, Float, Boolean) -> Unit) {
        for (back in listOf(false, true)) {
            val direction = if (back) "return" else "forward"
            take("$direction-start", if (back) 1f else 0f, back)
            take("$direction-mid", .5f, back)
            take("$direction-end", if (back) 0f else 1f, back)
        }
    }

    private fun atlas(shots: P14Capture) {
        val w = P14Window()
        val model = P14Fixture.snapshot(17)
        val scene = P14Fixture.scene(model, w)
        val transfer = AtlasTransfer(
            scene,
            UniverseCamera(initialZoom = .8f).pose(),
            w.widthPx.toInt(),
            w.heightPx.toInt(),
            maxStars = 100,
            fromSky = true,
            skyTop = 90,
            skyBottom = 108,
        )
        var paper by mutableStateOf(true)
        shots.show(w) {
            Box(Modifier.fillMaxSize()) {
                P14Field(
                    model,
                    scene,
                    transfer.camera,
                    Modifier.atlasLayer(transfer, paper = false, active = !paper),
                    toolbar = false,
                )
                InfosetVisualTheme(false, Infoset.env, Infoset.fonts) {
                    CompositionLocalProvider(LocalAtlasTransfer provides transfer) {
                        P14Archive(
                            model,
                            modifier = Modifier.atlasLayer(transfer, paper = true, active = paper)
                                .background(archivePaper(Infoset.palette).sheet).padding(top = 60.dp),
                        )
                    }
                }
                AtlasTransferInk(transfer)
                InfosetVisualTheme(!paper, Infoset.env, Infoset.fonts) {
                    Box(Modifier.background(if (paper) archivePaper(Infoset.palette).sheet else Infoset.palette.base)) {
                        UniverseToolbar(
                            if (paper) MemoryDisplayMode.ARCHIVE else MemoryDisplayMode.SKY, {}, false, null,
                            {}, {}, {}, remember { FocusRequester() }, chrome = {},
                        )
                    }
                }
            }
        }
        sample { phase, p, back ->
            compose.runOnIdle {
                paper = !back
                runBlocking { transfer.progress.snapTo(p) }
            }
            shots.frame("P14-atlas-$phase", note = "progress=$p anchor=a0/g0")
            if (p == .5f) {
                compose.runOnIdle {
                    check(transfer.carries(AtlasAddress("a0", "g0", true, ribbon = true)))
                    check(!transfer.carries(AtlasAddress("a0", "g1", false, ribbon = true)))
                }
            }
        }
    }

    private fun specimen(shots: P14Capture) {
        val w = P14Window()
        val model = P14Fixture.snapshot(24, focused = true)
        val scene = P14Fixture.scene(model, w, focus = true)
        val atom = model.atoms.single { it.id == "a7" }
        val flight = checkNotNull(SpecimenFlight.from(scene, atom.id, UniverseCamera().pose()))
        val start = flight.project()
        val positions = mutableMapOf<Float, Offset>()
        shots.show(w) {
            Box(Modifier.fillMaxSize()) {
                P14Field(model, scene, flight.camera, carried = flight.index, tools = false)
                P14Detail(model, atom, flight)
                SpecimenTrace(flight)
            }
        }
        sample { phase, p, back ->
            val point = compose.runOnIdle {
                flight.returning = back
                runBlocking { flight.progress.snapTo(p) }
                flight.aim(p)
                val mark = checkNotNull(flight.landing())
                val here = specimenPoint(flight.project(), mark, p, 42f)
                check(here.x in 0f..w.widthPx && here.y in 0f..w.heightPx)
                if (p == 0f) check((here - start).getDistance() < 1f)
                if (p == 1f) check(here == mark)
                if (back) check((positions.getValue(p) - here).getDistance() < 1f)
                positions[p] = here
                here
            }
            shots.frame("P14-specimen-$phase", note = "progress=$p atom=${atom.id} point=${point.x},${point.y}")
        }
        check(positions.values.distinct().size == 3)
        shots.checkIdleSurface("specimen-return")
    }
}
