package me.rerere.rikkahub.data.memory.universe.sync

import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.memory.universe.GalaxyChangeCodec
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalaxySyncV2CodecTest {
    private val codec = GalaxySyncV2Codec()

    @Test
    fun galaxyRoundTripCoversV53LifecycleAndOrganizationFields() {
        val statuses = listOf("ACTIVE", "REVIEW", "ARCHIVED", "MERGED", "SPLIT")
        for ((index, status) in statuses.withIndex()) {
            val galaxy =
                MemoryGalaxyEntity(
                    id = "g-$status",
                    memoryId = "m",
                    name = "Galaxy $status",
                    description = "description",
                    colorKey = "cobalt",
                    createdByActorId = "user:self",
                    createdAt = 10,
                    updatedAt = 20,
                    seedKey = if (index == 0) "about_yin" else null,
                    origin = if (index == 0) "SEED" else "MANUAL",
                    status = status,
                    redirectToId = if (status == "MERGED") "g-ACTIVE" else null,
                    archivedAt = if (status == "ARCHIVED") 21 else null,
                    lockLevel = "FIXED",
                    lockedByActorId = "user:self",
                    lockedAt = 18,
                    manualHoldUntil = 1000,
                    formHint = "SPIRAL",
                    revision = 7,
                )
            val memberships =
                listOf(
                    member(galaxy.id, "a3", "MEMBER", "AUTO", false, 0.61),
                    member(galaxy.id, "a1", "ANCHOR", "MANUAL", true, null),
                    member(galaxy.id, "a2", "MEMBER", "AIRE", true, 0.82),
                )
            val aliases =
                listOf(
                    MemoryGalaxyAliasEntity("m", galaxy.id, "old two", "oldtwo", "FORMER_NAME", 9),
                    MemoryGalaxyAliasEntity("m", galaxy.id, "old one", "oldone", "IMPORTED", 8),
                )

            val first = codec.encodeGalaxy(codec.galaxyFile(galaxy, memberships, aliases))
            val decoded = codec.decodeGalaxy(first)
            val second = codec.encodeGalaxy(decoded)

            assertEquals(first, second)
            assertEquals(galaxy, decoded.galaxy)
            assertEquals(listOf("a1", "a2", "a3"), decoded.memberships.map { it.atomId })
            assertEquals(listOf("oldone", "oldtwo"), decoded.aliases.map { it.aliasKey })
            assertFalse(first.contains("statement"))
            assertFalse(first.contains("sourceExcerpt"))
        }
    }

    @Test
    fun renamedSeedAndReviewRoundTripKeepIdentityAndState() {
        val seed =
            MemoryGalaxyEntity(
                id = "seed-id",
                memoryId = "m",
                name = "隐的新名字",
                description = "renamed",
                colorKey = "blue",
                createdByActorId = "infoset:migration",
                createdAt = 1,
                updatedAt = 9,
                seedKey = "about_yin",
                origin = "SEED",
                status = "REVIEW",
                lockLevel = "CONFIRM",
                revision = 12,
            )
        val file = codec.galaxyFile(seed, emptyList(), emptyList())
        val decoded = codec.decodeGalaxy(codec.encodeGalaxy(file))

        assertEquals("about_yin", decoded.galaxy.seedKey)
        assertEquals("隐的新名字", decoded.galaxy.name)
        assertEquals("REVIEW", decoded.galaxy.status)
        assertEquals(12, decoded.galaxy.revision)
    }

    @Test
    fun unknownFieldsAreIgnoredAndDefaultsAreEncoded() {
        val galaxy =
            MemoryGalaxyEntity(
                id = "g",
                memoryId = "m",
                name = "G",
                createdByActorId = "user:self",
                createdAt = 1,
                updatedAt = 2,
            )
        val encoded = codec.encodeGalaxy(codec.galaxyFile(galaxy, emptyList(), emptyList()))
        val withUnknown = encoded.dropLast(1) + ",\"future\":{\"x\":1}}"
        val decoded = codec.decodeGalaxy(withUnknown)
        assertEquals(galaxy, decoded.galaxy)
        assertTrue(encoded.contains("\"schemaVersion\":2"))
        assertTrue(encoded.contains("\"revision\":0"))
    }

    @Test
    fun changeRoundTripKeepsActorIdentityAndGalaxyChangeSnapshotSemantics() {
        val galaxy =
            MemoryGalaxyEntity(
                id = "g",
                memoryId = "m",
                name = "after",
                createdByActorId = "assistant:a",
                createdAt = 1,
                updatedAt = 2,
                revision = 3,
            )
        val alias = MemoryGalaxyAliasEntity("m", "g", "before", "before", "FORMER_NAME", 2)
        val lineage = MemoryGalaxyLineageEntity("m", "parent", "g", "MERGE", "change-1", 3)
        val snapshotCodec = GalaxyChangeCodec()
        val before =
            snapshotCodec.encode(
                snapshotCodec.snapshot(
                    listOf(galaxy.copy(name = "before", revision = 2)),
                    listOf(member("g", "a", "ANCHOR", "MANUAL", true, null)),
                    listOf(alias),
                    listOf(lineage),
                )
            )
        val after =
            snapshotCodec.encode(
                snapshotCodec.snapshot(
                    listOf(galaxy),
                    listOf(member("g", "a", "ANCHOR", "MANUAL", true, null)),
                    listOf(alias),
                    listOf(lineage),
                )
            )
        val change =
            MemoryGalaxyChangeEntity(
                id = "change-1",
                memoryId = "m",
                kind = "MERGE",
                actorKind = "AIRE",
                actorId = "assistant:a",
                reason = "because",
                basisJson = "{\"source\":\"device-a\"}",
                beforeJson = before,
                afterJson = after,
                galaxyIdsJson = "[\"g\"]",
                affectedAtomCount = 1,
                proposalId = "proposal",
                undoOfChangeId = "old-change",
                undoneByChangeId = "undo-change",
                createdAt = 100,
            )

        val first = codec.encodeChange(codec.changeFile(change))
        assertEquals(first, codec.encodeChangeEntity(change))
        val decoded = codec.decodeChange(first)
        val second = codec.encodeChange(decoded)

        assertEquals(first, second)
        assertEquals(change, decoded.change.toEntity())
        val decodedSnapshot = snapshotCodec.decode(decoded.change.afterJson)
        assertEquals(alias, decodedSnapshot.aliases.single())
        assertEquals(lineage, decodedSnapshot.lineage.single())
    }

    @Test
    fun layoutSeparatesV2DirectoryAndCheckpointNamespace() {
        assertEquals("galaxies/g.json", GalaxySyncV2Layout.galaxyRelativePath("g"))
        assertEquals("changes/c.json", GalaxySyncV2Layout.changeRelativePath("c"))
        val key =
            GalaxySyncV2Layout.checkpointKey(
                library = "m",
                bindingId = "binding",
                pathPrefix = "root",
                branch = "feature",
                path = "InfoSET/忆脉/m/${GalaxySyncV2Layout.ROOT_LABEL}/galaxies/g.json",
            )
        assertTrue(key.startsWith("galaxy-v2/m/binding/"))
        assertFalse(key.contains("/星系与归属/"))
    }

    @Test
    fun deterministicBirthIdUsesLibraryAndSortedCoreMemberSet() {
        val first = MemoryGalaxyService.deterministicBirthId("m", listOf("a3", "a1", "a2"))
        val reordered = MemoryGalaxyService.deterministicBirthId("m", listOf("a2", "a3", "a1", "a2"))
        val otherLibrary = MemoryGalaxyService.deterministicBirthId("other", listOf("a1", "a2", "a3"))
        val otherMembers = MemoryGalaxyService.deterministicBirthId("m", listOf("a1", "a2", "a4"))

        assertEquals(first, reordered)
        assertNotEquals(first, otherLibrary)
        assertNotEquals(first, otherMembers)
    }

    private fun member(
        galaxyId: String,
        atomId: String,
        role: String,
        origin: String,
        locked: Boolean,
        confidence: Double?,
    ) =
        MemoryGalaxyMembershipEntity(
            galaxyId = galaxyId,
            atomId = atomId,
            addedByActorId = if (origin == "AIRE") "assistant:a" else "user:self",
            createdAt = 4,
            role = role,
            origin = origin,
            locked = locked,
            confidence = confidence,
            updatedAt = 5,
        )
}
