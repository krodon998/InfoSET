package me.rerere.rikkahub.data.memory.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalaxyChangeCodecTest {
    private val codec = GalaxyChangeCodec()

    @Test
    fun snapshotEncodingIsDeterministicAndDoesNotContainAtomBody() {
        val galaxy = galaxy("g2")
        val member = membership("g2", "a2")
        val first = codec.encode(codec.snapshot(listOf(galaxy), listOf(member)))
        val second = codec.encode(codec.snapshot(listOf(galaxy), listOf(member)))
        assertTrue(first == second)
        assertFalse(first.contains("statement"))
        assertFalse(first.contains("sourceExcerpt"))
    }

    @Test
    fun updatedAtDriftIsIgnoredButRevisionRemainsSemantic() {
        val galaxy = galaxy("g").copy(updatedAt = 100, revision = 7)
        val member = membership("g", "a").copy(updatedAt = 100)
        val expected = codec.snapshot(listOf(galaxy), listOf(member))
        val drifted =
            codec.snapshot(
                listOf(galaxy.copy(updatedAt = 999)),
                listOf(member.copy(updatedAt = 999)),
            )
        assertTrue(codec.semanticallyEquals(expected, drifted))
        val revisionDrift =
            codec.snapshot(listOf(galaxy.copy(revision = 8)), listOf(member))
        assertFalse(codec.semanticallyEquals(expected, revisionDrift))
        assertTrue(codec.semanticallyEqualsIgnoringRevision(expected, revisionDrift))
        assertFalse(
            codec.semanticallyEqualsIgnoringRevision(
                expected,
                codec.snapshot(listOf(galaxy.copy(revision = 8, name = "Changed")), listOf(member)),
            )
        )
    }

    @Test
    fun membershipRoleAndCreatedAtRemainSemantic() {
        val galaxy = galaxy("g")
        val member = membership("g", "a")
        val expected = codec.snapshot(listOf(galaxy), listOf(member))
        assertFalse(
            codec.semanticallyEquals(
                expected,
                codec.snapshot(listOf(galaxy), listOf(member.copy(role = "ANCHOR"))),
            )
        )
        assertFalse(
            codec.semanticallyEquals(
                expected,
                codec.snapshot(listOf(galaxy), listOf(member.copy(createdAt = 2))),
            )
        )
    }

    private fun galaxy(id: String) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = "m",
            name = "Galaxy " + id,
            createdByActorId = "user:self",
            createdAt = 1,
            updatedAt = 1,
            revision = 1,
        )

    private fun membership(galaxyId: String, atomId: String) =
        MemoryGalaxyMembershipEntity(
            galaxyId = galaxyId,
            atomId = atomId,
            addedByActorId = "user:self",
            createdAt = 1,
            updatedAt = 1,
        )
}
