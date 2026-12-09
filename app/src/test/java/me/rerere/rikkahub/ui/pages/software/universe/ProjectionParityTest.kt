package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.p7LegacyProjectDrifting
import me.rerere.rikkahub.ui.pages.software.p7LegacyProjectGalaxyMember
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

class ProjectionParityTest {
    @Test
    fun oldAndNewProjectionStayWithinHalfPixelAcrossRandomCameras() {
        val a = atom("a", 1L)
        val b = atom("b", 2L)
        val c = atom("c", 3L)
        val free = atom("free", 4L)
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = listOf(a, b, c, free),
                galaxies =
                listOf(
                    galaxy("g1", "about_yin", 1L),
                    galaxy("g2", "about_aire", 2L),
                ),
                memberships =
                listOf(
                    membership("g1", "a", "ANCHOR"),
                    membership("g1", "b"),
                    membership("g2", "b"),
                    membership("g2", "c", "ANCHOR"),
                ),
                events = emptyList(),
                proposals = emptyList(),
            )
        val random = Random(0xA17E)

        repeat(10) {
            val width = 720f + random.nextInt(721)
            val height = 960f + random.nextInt(961)
            val yaw = -1.1f + random.nextFloat() * 2.2f
            val pitch = -1.05f + random.nextFloat() * 2.1f
            val zoom = 0.60f + random.nextFloat() * 1.75f

            val overview =
                SceneBuilder.build(
                    snapshot,
                    UniverseViewport(width, height),
                    UniverseSceneMode.OVERVIEW,
                )
            val overviewProjection = ProjectionBuffer()
            UniverseProjection.project(
                overview,
                width,
                height,
                yaw,
                pitch,
                zoom,
                0f,
                0f,
                0f,
                overviewProjection,
            )

            val legacyOverview =
                mapOf(
                    "a" to
                        p7LegacyProjectGalaxyMember(
                            a, 0, 2, 1L, 2L, "a", "g1", 0, 2,
                            width, height, yaw, pitch, zoom,
                        ),
                    "b" to
                        p7LegacyProjectGalaxyMember(
                            b, 1, 2, 1L, 2L, "a", "g1", 0, 2,
                            width, height, yaw, pitch, zoom,
                        ),
                    "c" to
                        p7LegacyProjectGalaxyMember(
                            c, 0, 1, 3L, 3L, "c", "g2", 1, 2,
                            width, height, yaw, pitch, zoom,
                        ),
                    "free" to
                        p7LegacyProjectDrifting(
                            free,
                            0,
                            1,
                            width,
                            height,
                            yaw,
                            pitch,
                            zoom,
                        ),
                )
            overview.starAtomIds.forEachIndexed { index, atomId ->
                assertProjectedWithinHalfPixel(
                    atomId,
                    legacyOverview.getValue(atomId).x,
                    legacyOverview.getValue(atomId).y,
                    overviewProjection.starX[index],
                    overviewProjection.starY[index],
                )
            }

            val focused =
                SceneBuilder.build(
                    snapshot,
                    UniverseViewport(width, height),
                    UniverseSceneMode.FOCUSED,
                    focusedGalaxyId = "g1",
                )
            val focusedProjection = ProjectionBuffer()
            UniverseProjection.project(
                focused,
                width,
                height,
                yaw,
                pitch,
                zoom,
                0f,
                0f,
                0f,
                focusedProjection,
            )
            val legacyFocused =
                mapOf(
                    "a" to
                        p7LegacyProjectGalaxyMember(
                            a, 0, 2, 1L, 2L, "a", "g1", 0, 1,
                            width, height, yaw, pitch, zoom,
                        ),
                    "b" to
                        p7LegacyProjectGalaxyMember(
                            b, 1, 2, 1L, 2L, "a", "g1", 0, 1,
                            width, height, yaw, pitch, zoom,
                        ),
                )
            focused.starAtomIds.forEachIndexed { index, atomId ->
                assertProjectedWithinHalfPixel(
                    atomId,
                    legacyFocused.getValue(atomId).x,
                    legacyFocused.getValue(atomId).y,
                    focusedProjection.starX[index],
                    focusedProjection.starY[index],
                )
            }
        }
    }

    private fun assertProjectedWithinHalfPixel(
        atomId: String,
        legacyX: Float,
        legacyY: Float,
        nextX: Float,
        nextY: Float,
    ) {
        val dx = abs(legacyX - nextX)
        val dy = abs(legacyY - nextY)
        assertTrue("$atomId x error=$dx", dx < 0.5f)
        assertTrue("$atomId y error=$dy", dy < 0.5f)
    }

    private fun atom(
        id: String,
        time: Long,
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = "Memory $id",
            occurredAt = time,
            createdAt = time,
            updatedAt = time,
        )

    private fun galaxy(
        id: String,
        seedKey: String,
        createdAt: Long,
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = LIBRARY,
            name = "Galaxy $id",
            createdByActorId = "test",
            createdAt = createdAt,
            updatedAt = createdAt,
            seedKey = seedKey,
            status = "ACTIVE",
        )

    private fun membership(
        galaxyId: String,
        atomId: String,
        role: String = "MEMBER",
    ) =
        MemoryGalaxyMembershipEntity(
            galaxyId = galaxyId,
            atomId = atomId,
            addedByActorId = "test",
            createdAt = 1L,
            role = role,
        )

    private companion object {
        const val LIBRARY = "test:p7-parity"
    }
}
