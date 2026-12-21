package me.rerere.rikkahub.data.vault

import java.nio.file.Files
import java.util.UUID
import javax.crypto.KeyGenerator
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class LocalJournalTest {
    private val root = Files.createTempDirectory("actor").toFile()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val journal = LocalJournal(root, key)

    @org.junit.After fun cleanup() { root.deleteRecursively() }

    @Test fun durableAndIdempotent() {
        for (prefix in listOf("JRN", "HOF", "INT")) {
            val req = UUID.randomUUID()
            val id = journal.append(req, prefix, "private-marker")
            val reopened = LocalJournal(root, key)
            assertEquals(id, reopened.append(req, prefix, "retry"))
            assertEquals(JsonPrimitive("private-marker"), reopened.load(id)["body"])
            assertTrue(runCatching { reopened.append(req, "BAD", "x") }.isFailure)
        }
        assertEquals(3, journal.ids(100).size)
        assertTrue(root.listFiles()!!.none { "private-marker" in it.readBytes().decodeToString() })
    }

    @Test fun deleteOnlyBoundObject() {
        val id = journal.append(UUID.randomUUID(), "INT", "marker")
        val kept = journal.append(UUID.randomUUID(), "JRN", "keep")
        journal.remove(id)
        assertEquals(listOf(kept), journal.ids(10))
        assertTrue(runCatching { journal.load(id) }.isFailure)
    }

    @Test fun rollbackAndStaleRevision() {
        val id = journal.append(UUID.randomUUID(), "INT", "x")
        journal.revise(id, "1", buildJsonObject { put("title", "hidden") })
        assertTrue(runCatching { journal.revise(id, "1", null) }.isFailure)
        journal.revise(id, "2", null)
        assertEquals(JsonPrimitive(""), journal.load(id)["title"])
    }

    @Test fun substitutionAndDamageFailClosed() {
        val id = journal.append(UUID.randomUUID(), "JRN", "private-marker")
        val other = journal.append(UUID.randomUUID(), "HOF", "different")
        val file = root.resolve("$id.a1")
        file.copyTo(root.resolve("$other.a1"), overwrite = true)
        assertTrue(runCatching { journal.load(other) }.isFailure)
        file.appendBytes(byteArrayOf(1))
        val failure = runCatching { journal.load(id) }.exceptionOrNull()
        assertNotNull(failure)
        assertFalse(failure.toString().contains("private-marker"))
    }
}
