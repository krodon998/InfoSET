package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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

    @Test
    fun specimenStartsAtTheRenderedStarAndRetracesWithTheLensAtEveryTurn() {
        val scene = tinyScene().copy(
            mode = UniverseSceneMode.FOCUSED,
            focusedGalaxyId = "g",
            starWorldX = floatArrayOf(.32f),
            starWorldY = floatArrayOf(-.14f),
            starWorldZ = floatArrayOf(-.35f),
            starDepthBias = floatArrayOf(.18f),
        )
        val original = CameraPose(-.24f, .48f, 1.3f, .05f, -.02f, .09f)
        val projection = ProjectionBuffer()
        UniverseProjection.project(
            scene, 320f, 480f, original.yaw, original.pitch, original.zoom,
            original.targetX, original.targetY, original.targetZ, projection,
        )
        val expected = Offset(projection.starX[0], projection.starY[0])
        val flight = requireNotNull(SpecimenFlight.from(scene, "a", original))
        val mark = Offset(72f, 30f)
        fun sample(p: Float): Offset {
            flight.aim(p)
            return specimenPoint(flight.project(), mark, p, 24f)
        }

        val stops = listOf(0f, .25f, .5f, .75f, 1f)
        val outward = stops.map(::sample)
        assertEquals(expected, outward.first())
        assertNotEquals(expected, outward[2])
        assertNotEquals(mark, outward[2])
        assertEquals(mark, outward.last())
        for (turn in 1..stops.lastIndex) {
            for (i in 0..turn) assertEquals(outward[i], sample(stops[i]))
            for (i in turn downTo 0) assertEquals(outward[i], sample(stops[i]))
            assertEquals(original, flight.camera.pose())
        }
    }

    @Test
    fun specimenRejectsMissingAndOffscreenStarsAndLeavesTheOverviewStill() {
        val pose = CameraPose(0f, 0f, 1f, 0f, 0f, 0f)
        val scene = tinyScene()
        assertNull(SpecimenFlight.from(scene, "other", pose))
        assertNull(SpecimenFlight.from(scene.copy(viewport = UniverseViewport(0f, 0f)), "a", pose))
        assertNull(SpecimenFlight.from(scene.copy(starWorldX = floatArrayOf(8f)), "a", pose))
        val overview = requireNotNull(SpecimenFlight.from(scene, "a", pose))
        overview.aim(.52f)
        assertEquals(pose, overview.camera.pose())
        assertEquals(Offset(160f, 240f), overview.project())
    }

    @Test
    fun bothLayersTrackTheSameAtomButOnlyTheDiscAllowsAtomHits() {
        val far = tinyScene().copy(starWorldX = floatArrayOf(-.41f), starDepthBias = floatArrayOf(.08f))
        val near = far.copy(
            localDisc = true,
            mode = UniverseSceneMode.FOCUSED,
            focusedGalaxyId = "g",
            starWorldX = floatArrayOf(.36f),
            starWorldY = floatArrayOf(.25f),
            starDepthBias = floatArrayOf(0f),
        )
        for ((from, to) in listOf(far to near, near to far)) {
            val a = UniverseCamera(0f, 0f)
            val b = UniverseCamera(0f, 0f)
            val bridge = GalaxyPassage(from, to, a, b, economical = false)
            val hits = HitIndex()
            val before = UniverseFrameProjector(from, HitIndex(), bridge)
            val after = UniverseFrameProjector(to, hits, bridge)
            var last = Float.NaN
            repeat(101) { frame ->
                bridge.progress = frame / 100f
                val x = before.project(from, 320f, 480f, 48f, 0f, 0f, 1f, 0f, 0f, 0f)
                val y = after.project(to, 320f, 480f, 48f, 0f, 0f, 1f, 0f, 0f, 0f)
                assertEquals(x.starX[0], y.starX[0], .0001f)
                assertEquals(x.starY[0], y.starY[0], .0001f)
                if (to.mode == UniverseSceneMode.FOCUSED) {
                    assertEquals(0, hits.hitStar(y.starX[0], y.starY[0]))
                } else {
                    assertEquals(-1, hits.hitStar(y.starX[0], y.starY[0]))
                    assertEquals(0, hits.hitGalaxy(y.galaxyX[0], y.galaxyY[0]))
                }
                if (frame == 100) assertEquals(last, y.starX[0], .15f)
                last = y.starX[0]
            }
            assertEquals(0f, bridge.opacity, 0f)
        }
    }

    @Test
    fun missingOrReplacedAtomsDoNotInheritAPreviousPosition() {
        val from = tinyScene()
        for (to in listOf(from.copy(sourceVersion = 2L), from.copy(starAtomIds = arrayOf("b")))) {
            val bridge = GalaxyPassage(from, to, UniverseCamera(), UniverseCamera(), economical = true)
            val buffer = ProjectionBuffer(1)
            buffer.starX[0] = 23f
            bridge.project(to, 320f, 480f, buffer)
            assertEquals(23f, buffer.starX[0], 0f)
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
