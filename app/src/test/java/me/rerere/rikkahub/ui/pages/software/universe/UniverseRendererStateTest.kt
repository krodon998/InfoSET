package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class UniverseRendererStateTest {
    @Test
    fun twoSecondsOfDraggingDoesNotInvalidateCompositionPhase() {
        val scene = tinyScene()
        val camera = UniverseCamera(initialYaw = 0f, initialPitch = 0f)
        val observer = SnapshotStateObserver { command -> command() }
        var compositionInvalidations = 0

        observer.start()
        try {
            observer.observeReads(
                scope = Unit,
                onValueChangedForScope = { compositionInvalidations += 1 },
            ) {
                Modifier.universeRenderer(
                    scene = scene,
                    camera = camera,
                    hitIndex = HitIndex(),
                    palette =
                        UniverseRenderPalette(
                            base = Color.Black,
                            ink = Color.White,
                            ink2 = Color.Gray,
                            lineFaint = Color.Gray,
                            accent = Color.Blue,
                            steel = Color.Gray,
                            gold = Color.Yellow,
                        ),
                    budget =
                        RenderBudgetPolicy.forScene(
                            totalAtomCount = 1,
                            focused = false,
                            lowGpu = false,
                            thermalSevere = false,
                            jankDegraded = false,
                        ),
                )
            }

            repeat(120) {
                camera.orbit(dragX = 1.5f, dragY = 0.8f, focused = false)
                Snapshot.sendApplyNotifications()
            }

            assertEquals(0, compositionInvalidations)
        } finally {
            observer.stop()
        }
    }

    private fun tinyScene() =
        Scene(
            sourceVersion = 1L,
            viewport = UniverseViewport(320f, 480f),
            mode = UniverseSceneMode.OVERVIEW,
            focusedGalaxyId = null,
            galaxyIds = arrayOf("g"),
            galaxyNames = arrayOf("Galaxy"),
            galaxyWorldX = floatArrayOf(0f),
            galaxyWorldY = floatArrayOf(0f),
            galaxyWorldZ = floatArrayOf(0f),
            galaxyExtent = floatArrayOf(0.5f),
            galaxyColorBuckets = byteArrayOf(0),
            galaxyMemberCounts = intArrayOf(1),
            galaxyLabelIndices = intArrayOf(0),
            starAtomIds = arrayOf("a"),
            starWorldX = floatArrayOf(0f),
            starWorldY = floatArrayOf(0f),
            starWorldZ = floatArrayOf(0f),
            starBaseRadius = floatArrayOf(4f),
            starAlpha = floatArrayOf(1f),
            starColorBuckets = byteArrayOf(0),
            starFlags = intArrayOf(0),
            starGalaxyIndex = intArrayOf(0),
            relationFromStar = intArrayOf(),
            relationToStar = intArrayOf(),
            secondaryMembershipStar = intArrayOf(),
            secondaryMembershipGalaxy = intArrayOf(),
            dustWorldX = floatArrayOf(),
            dustWorldY = floatArrayOf(),
            dustWorldZ = floatArrayOf(),
            dustSizeBuckets = byteArrayOf(),
            dustGalaxyIndex = intArrayOf(),
        )
}
