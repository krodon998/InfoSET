package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import me.rerere.rikkahub.ui.pages.software.universe.NebulaLayer
import me.rerere.rikkahub.ui.pages.software.universe.NebulaVisual
import me.rerere.rikkahub.ui.pages.software.universe.ProjectionBuffer
import me.rerere.rikkahub.ui.pages.software.universe.RenderBudgetPolicy
import me.rerere.rikkahub.ui.pages.software.universe.Scene
import me.rerere.rikkahub.ui.pages.software.universe.UniverseProjection
import me.rerere.rikkahub.ui.pages.software.universe.UniverseRenderPalette
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSceneMode
import me.rerere.rikkahub.ui.pages.software.universe.UniverseViewport
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaRenderer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP12VisualTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun p12EveryPhenomenonHasStaticAndFinalScreenshotEvidence() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.executeShellCommand("mkdir -p /sdcard/Download/InfoSET-native-preview")
        val visual = mutableStateOf(VisualCase(event(UniverseEventKind.IGNITE), static = true, progress = 1f))
        val scene = sceneFixture()
        val palette = palette()
        compose.setContent {
            val projection = remember { ProjectionBuffer() }
            Canvas(Modifier.fillMaxSize().testTag("p12.visual")) {
                drawRect(Color(0xFF050712))
                UniverseProjection.project(
                    scene = scene,
                    width = size.width,
                    height = size.height,
                    yaw = 0.12f,
                    pitch = 0.18f,
                    zoom = 1.15f,
                    targetX = 0f,
                    targetY = 0f,
                    targetZ = 0f,
                    out = projection,
                )
                val current = visual.value
                val budget = RenderBudgetPolicy.forScene(
                    100,
                    focused = true,
                    lowGpu = current.lowGpu,
                    thermalSevere = false,
                    jankDegraded = false
                )
                if (current.nebulaFallback) {
                    with(NebulaLayer) {
                        draw(
                            nebulae = listOf(
                                NebulaVisual(
                                    fingerprint = "evidence",
                                    memberIds = listOf("a", "b", "c", "d"),
                                    cohesion = .82,
                                    days = 4,
                                    sources = 3,
                                    persistence = 3,
                                    proposalId = "proposal",
                                    anchorGalaxyIds = listOf("g0"),
                                )
                            ),
                            scene = scene,
                            projection = projection,
                            budget = budget,
                            palette = palette,
                            shaders = null,
                            night = true,
                            lowGpu = current.lowGpu,
                        )
                    }
                } else if (current.static) {
                    with(PhenomenaRenderer) {
                        drawStaticMarker(current.event, scene, projection, budget, palette, current.lowGpu)
                    }
                } else {
                    with(PhenomenaRenderer) {
                        check(render(current.event, current.progress, scene, projection, budget, palette, current.lowGpu)) {
                            "Expected executable renderer fixture: " + current.event.kind
                        }
                    }
                }
            }
        }

        UniverseEventKind.entries.forEach { kind ->
            capture(
                device,
                visual,
                VisualCase(event(kind), static = true, progress = 1f),
                "P12-${kind.name.lowercase()}-static.png"
            )
            capture(
                device,
                visual,
                VisualCase(event(kind), static = false, progress = 1f),
                "P12-${kind.name.lowercase()}-final.png"
            )
        }
        listOf(
            UniverseEventKind.STARBURST,
            UniverseEventKind.CAPTURE,
            UniverseEventKind.IGNITE,
            UniverseEventKind.COMET,
            UniverseEventKind.LENS,
            UniverseEventKind.FLARE,
            UniverseEventKind.GALAXY_MERGE,
            UniverseEventKind.ATOM_SPLIT,
        ).forEach { kind ->
            capture(
                device,
                visual,
                VisualCase(event(kind), static = false, progress = 0f),
                "P12-${kind.name.lowercase()}-start.png"
            )
            capture(
                device,
                visual,
                VisualCase(event(kind), static = false, progress = .5f),
                "P12-${kind.name.lowercase()}-mid.png"
            )
        }
        capture(
            device,
            visual,
            VisualCase(event(UniverseEventKind.COMET), static = true, progress = 1f),
            "P12-reduced-motion.png"
        )
        capture(
            device,
            visual,
            VisualCase(event(UniverseEventKind.COMET), static = false, progress = .5f, lowGpu = true),
            "P12-low-gpu.png"
        )
        listOf(UniverseEventKind.STARBURST, UniverseEventKind.CAPTURE).forEach { kind ->
            capture(device, visual, VisualCase(event(kind), static = false, progress = .5f, lowGpu = true),
                "P12-" + kind.name.lowercase() + "-low-gpu.png")
        }
        capture(
            device,
            visual,
            VisualCase(event(UniverseEventKind.IGNITE), static = false, progress = 1f, nebulaFallback = true),
            "P12-nebula-fallback.png"
        )
    }

    private fun capture(device: UiDevice, state: androidx.compose.runtime.MutableState<VisualCase>, next: VisualCase, name: String) {
        compose.runOnIdle { state.value = next }
        compose.awaitUniverseFrame()
        val path = "/sdcard/Download/InfoSET-native-preview/InfoSET-Memory-" + name
        device.executeShellCommand("screencap -p " + path)
        device.executeShellCommand("sync")
    }

    private data class VisualCase(
        val event: UniverseEvent,
        val static: Boolean,
        val progress: Float,
        val lowGpu: Boolean = false,
        val nebulaFallback: Boolean = false,
    )

    private fun event(kind: UniverseEventKind): UniverseEvent {
        val galaxy =
            kind in
                setOf(
                    UniverseEventKind.GALAXY_BORN,
                    UniverseEventKind.CAPTURE,
                    UniverseEventKind.GALAXY_MERGE,
                    UniverseEventKind.GALAXY_SPLIT,
                    UniverseEventKind.GALAXY_UNMERGE,
                    UniverseEventKind.GALAXY_UNSPLIT
                )
        val source = kind == UniverseEventKind.STARBURST
        val subjectKind = if (source) {
            "SOURCE"
        } else if (galaxy) {
            "GALAXY"
        } else {
            "ATOM"
        }
        val subjectId = if (source) {
            "source"
        } else if (kind == UniverseEventKind.CAPTURE) {
            "g1" // destination d is actually in g1
        } else if (galaxy) {
            "g0"
        } else {
            "a"
        }
        val related = when (kind) {
            UniverseEventKind.STARBURST -> listOf("a", "b", "c")
            UniverseEventKind.CAPTURE -> listOf("d")
            UniverseEventKind.LENS -> listOf("b")
            UniverseEventKind.GALAXY_MERGE, UniverseEventKind.GALAXY_SPLIT, UniverseEventKind.GALAXY_UNMERGE, UniverseEventKind.GALAXY_UNSPLIT -> listOf(
                "g1",
                "g2"
            )
            UniverseEventKind.ATOM_SPLIT, UniverseEventKind.ATOM_MERGE -> listOf("b", "c")
            else -> emptyList()
        }
        return UniverseEvent(
            id = kind.name.lowercase(),
            kind = kind.name,
            subjectKind = subjectKind,
            subjectId = subjectId,
            relatedIdsJson = if (related.isEmpty()) {
                "[]"
            } else {
                related.joinToString(
                    prefix = "[\"",
                    separator = "\",\"",
                    postfix = "\"]"
                )
            },
            occurredAt = 1L,
            sourceKind = "ATOM",
            sourceId = subjectId,
            intensity = .7,
            payloadJson = "{}",
            seenAt = null,
        )
    }

    private fun sceneFixture() =
        Scene(
            sourceVersion = 1L,
            viewport = UniverseViewport(720f, 1400f),
            mode = UniverseSceneMode.FOCUSED,
            focusedGalaxyId = "g0",
            galaxyIds = arrayOf("g0", "g1", "g2"),
            galaxyNames = arrayOf("G0", "G1", "G2"),
            galaxyWorldX = floatArrayOf(0f, -.72f, .74f),
            galaxyWorldY = floatArrayOf(0f, .18f, -.12f),
            galaxyWorldZ = floatArrayOf(0f, -.1f, .08f),
            galaxyExtent = floatArrayOf(.72f, .52f, .48f),
            galaxyColorBuckets = byteArrayOf(0, 3, 5),
            galaxyMemberCounts = intArrayOf(3, 1, 1),
            galaxyLabelIndices = intArrayOf(0, 1, 2),
            starAtomIds = arrayOf("a", "b", "c", "d", "e"),
            starWorldX = floatArrayOf(-.15f, .12f, .28f, -.52f, .58f),
            starWorldY = floatArrayOf(-.08f, .10f, -.18f, .08f, -.04f),
            starWorldZ = floatArrayOf(0f, .02f, -.03f, .01f, -.02f),
            starBaseRadius = floatArrayOf(5f, 4f, 4f, 4f, 4f),
            starAlpha = floatArrayOf(1f, 1f, 1f, 1f, 1f),
            starColorBuckets = byteArrayOf(0, 1, 2, 3, 4),
            starFlags = intArrayOf(0, 0, 0, 0, 0),
            starGalaxyIndex = intArrayOf(0, 0, 0, 1, 2),
            relationFromStar = intArrayOf(0),
            relationToStar = intArrayOf(1),
            secondaryMembershipStar = intArrayOf(),
            secondaryMembershipGalaxy = intArrayOf(),
            dustWorldX = floatArrayOf(),
            dustWorldY = floatArrayOf(),
            dustWorldZ = floatArrayOf(),
            dustSizeBuckets = byteArrayOf(),
            dustGalaxyIndex = intArrayOf(),
        )

    private fun palette() =
        UniverseRenderPalette(
            base = Color(0xFF050712),
            ink = Color(0xFFF4F6FF),
            ink2 = Color(0xFFB9C3D8),
            lineFaint = Color(0xFF4F6384),
            accent = Color(0xFF7BA2FF),
            steel = Color(0xFF91A8C8),
            gold = Color(0xFFD4B36A),
        )
}
