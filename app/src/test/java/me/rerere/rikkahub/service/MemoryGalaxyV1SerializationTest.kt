package me.rerere.rikkahub.service

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryGalaxyV1SerializationTest {
    @Serializable
    private data class LegacyMemoryGalaxy(
        val id: String,
        val memoryId: String,
        val name: String,
        val description: String?,
        val colorKey: String?,
        val createdByActorId: String,
        val createdAt: Long,
        val updatedAt: Long,
        val atomIds: Set<String>,
    )

    @Test
    fun v53LocalFieldsDoNotChangeV1Json() {
        val atoms = sortedSetOf("a", "b")
        val legacy =
            LegacyMemoryGalaxy(
                id = "g",
                memoryId = "m",
                name = "renamed seed",
                description = "d",
                colorKey = "blue",
                createdByActorId = "user:self",
                createdAt = 1,
                updatedAt = 2,
                atomIds = atoms,
            )
        val current =
            MemoryGalaxy(
                id = legacy.id,
                memoryId = legacy.memoryId,
                name = legacy.name,
                description = legacy.description,
                colorKey = legacy.colorKey,
                createdByActorId = legacy.createdByActorId,
                createdAt = legacy.createdAt,
                updatedAt = legacy.updatedAt,
                atomIds = atoms,
                seedKey = "about_yin",
                status = "REVIEW",
                lockLevel = "CONFIRM",
                revision = 9,
            )
        assertEquals(JsonInstant.encodeToString(legacy), JsonInstant.encodeToString(current))
    }
}
