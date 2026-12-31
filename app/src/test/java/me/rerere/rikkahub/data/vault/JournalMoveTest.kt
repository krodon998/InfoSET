package me.rerere.rikkahub.data.vault

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*

class JournalMoveTest {
    private val dir = Files.createTempDirectory("private").toFile()
    private fun newStore(name: String) = LocalJournal(dir.resolve(name), KeyGenerator.getInstance("AES").generateKey())

    @After fun cleanup() {
        dir.deleteRecursively()
    }

    @Test fun batchesAndResume() = runBlocking {
        for (n in listOf(1, 10, 105)) {
            val store = newStore("actor$n")
            val manifest = journalHash("fake$n")
            val rows = (0 until n).map { i ->
                buildJsonObject {
                    put("id", UUID.randomUUID().toString())
                    put("source_tag", "AIRE-HOF-$i")
                    put("createdAt", 123L)
                    put("category", "test")
                    put("title", "private")
                    put("body", "entry$i")
                    put("digest", journalHash("entry$i"))
                }
            }
            suspend fun run(stop: Int) = receiveLegacy(store, manifest, n, { offset ->
                buildJsonObject {
                    put("manifest", manifest)
                    put("offset", offset)
                    put("count", n)
                    put("rows", JsonArray(rows.drop(offset).take(4)))
                }
            }) { check(it != stop) }
            assertTrue(runCatching { run(1) }.isFailure)
            run(-1)
            run(-1)
            assertEquals(n, store.ids(n + 1).size)
            rows.forEach { assertEquals(verifiedJournal(it, true), store.load(UUID.fromString(it.field("id")))) }
            assertTrue(runCatching { verifiedJournal(JsonObject(rows.first() + ("body" to JsonPrimitive("wrong"))), true) }.isFailure)
        }
    }

    @Test fun packCrossDevice() {
        val journal = newStore("old")
        val id = journal.append(UUID.randomUUID(), "JRN", "private-marker")
        val out = ByteArrayOutputStream()
        val pass = "码头的星光/secret/pass".toCharArray()
        JournalPack.write(journal, pass, out)
        val bytes = out.toByteArray()
        assertFalse(bytes.decodeToString().contains("private-marker"))
        val target = newStore("new")
        assertTrue(runCatching { JournalPack.restore(target, "wrong-password".toCharArray(), bytes.inputStream()) }.isFailure)
        assertTrue(target.ids(10).isEmpty())
        assertEquals(1, JournalPack.restore(target, pass, bytes.inputStream()))
        assertEquals(journal.load(id), target.load(id))
        bytes[42] = bytes[42].inc()
        assertTrue(runCatching { JournalPack.restore(target, pass, bytes.inputStream()) }.isFailure)
    }

    @Test fun portablePackRejectsWrongActorGenerationAndTruncationBeforeWrites() {
        val old = newStore("portable-old")
        old.append(UUID.randomUUID(), "JRN", "portable-private-marker")
        val actor = UUID.randomUUID().toString()
        val generation = UUID.randomUUID().toString()
        val pass = "synthetic-distinct-pass".toCharArray()
        val output = ByteArrayOutputStream()
        assertEquals(1, JournalPack.write(old, pass, output, actor = actor, generation = generation))
        val bytes = output.toByteArray()
        assertFalse(bytes.decodeToString().contains("portable-private-marker"))
        val target = newStore("portable-new")
        fun restore(content: ByteArray, restoreActor: String, restoreGeneration: String) =
            JournalPack.restore(target, pass, content.inputStream(), expectedActor = restoreActor,
                expectedGeneration = restoreGeneration, requireBound = true)
        assertTrue(runCatching { JournalPack.restore(target, pass, bytes.inputStream()) }.isFailure)
        assertTrue(runCatching { JournalPack.restore(target, pass, bytes.inputStream(),
            expectedActor = actor, requireBound = true) }.isFailure)
        assertTrue(runCatching { JournalPack.restore(target, pass, bytes.inputStream(),
            expectedActor = actor, expectedGeneration = generation) }.isFailure)
        assertTrue(runCatching { restore(bytes, UUID.randomUUID().toString(), generation) }.isFailure)
        assertTrue(runCatching { restore(bytes, actor, UUID.randomUUID().toString()) }.isFailure)
        assertTrue(runCatching { restore(bytes.copyOf(bytes.size - 1), actor, generation) }.isFailure)
        assertTrue(target.ids(10).isEmpty())
        assertEquals(1, restore(bytes, actor, generation))
        assertEquals(old.load(old.ids(1).single()), target.load(target.ids(1).single()))
    }

    @Test fun upgradeFromTwentyEightAndRestartAfterAnotherBatch() = runBlocking {
        val key = KeyGenerator.getInstance("AES").generateKey()
        fun reopen() = LocalJournal(dir.resolve("actor"), key)
        val journal = reopen()
        val manifest = journalHash("fixture")
        val rows = (1..143).map { i ->
            val suffix = when (i) {
                29, 30 -> "archive+$i / old"
                125, 126, 127 -> "date($i)"
                128 -> "手写（第128页）"
                else -> i.toString()
            }
            val kind = when {
                i <= 4 -> "HOF"
                i <= 30 -> "INT"
                else -> "JRN"
            }
            buildJsonObject {
                put("id", UUID.randomUUID().toString())
                put("source_tag", "AIRE-$kind-$suffix")
                put("createdAt", i)
                put("category", "test")
                put("title", "hidden")
                put("body", "test-$i")
                put("digest", journalHash("test-$i"))
            }
        }
        rows.take(28).forEach { journal.accept(verifiedJournal(it, true)) }
        val first = UUID.fromString(rows.first().field("id"))
        journal.revise(first, "1", buildJsonObject { put("title", "local title") })
        val offsets = mutableListOf<Int>()
        suspend fun attempt(stop: Int) = receiveLegacy(reopen(), manifest, rows.size, { offset ->
            offsets.add(offset)
            check(offset != stop)
            buildJsonObject {
                put("manifest", manifest)
                put("count", rows.size)
                put("offset", offset)
                put("rows", JsonArray(rows.drop(offset).take(4)))
            }
        }) { }
        assertTrue(runCatching { attempt(32) }.isFailure)
        assertEquals(32, reopen().stamps().size)
        assertTrue(reopen().prefix(journalHash("changed"), 143).isEmpty())
        offsets.clear()
        attempt(-1)
        assertEquals(32, offsets.first())
        assertEquals("local title", reopen().load(first).field("title"))
        assertEquals(
            mapOf("HOF" to 4, "INT" to 26, "JRN" to 113),
            reopen().stamps().filter { it.imported }.groupingBy { it.kind }.eachCount()
        )
        assertTrue(reopen().prefix(manifest, 143).isEmpty())
        for (bad in listOf("AIRE-JRN-", "AIRE-XFER-1", "AIRE-INT-abc\nabc", "AIRE-HOF-" + "x".repeat(192))) {
            assertTrue(runCatching { verifiedJournal(JsonObject(rows.first() + ("source_tag" to JsonPrimitive(bad))), true) }.isFailure)
        }
        val entries = reopen().stamps()
        assertTrue(entries.all { it.matches == true })
        assertEquals("test-29", reopen().inspect(entries.single { it.position == 29 }.id))
        val old = entries.single { it.position == 128 }
        assertEquals("", old.tag)
        assertEquals("手写（第128页）", reopen().load(old.id).field("source_tag").substring(9))
        assertNull(reopen().page(old.id, DiaryOwner.YIN).content)
        assertEquals("test-128", reopen().page(old.id, DiaryOwner.AIRE).content?.body)
        assertEquals(113, reopen().pages(DiaryOwner.YIN).size)
        assertTrue(runCatching { reopen().inspect(old.id) }.isFailure)
        val shared = reopen().share(old.id, 1, DiaryOwner.AIRE, DiaryAction.ALLOW_ALWAYS)
        attempt(-1)
        assertEquals(shared.version, reopen().page(old.id, DiaryOwner.YIN).version)
        assertEquals("test-128", reopen().page(old.id, DiaryOwner.YIN).content?.body)
        assertTrue(entries.all { it.day.isNotBlank() })
        val bytes = ByteArrayOutputStream()
        JournalPack.write(reopen(), "cloud-orbit-resume".toCharArray(), bytes)
        assertEquals(143, JournalPack.restore(newStore("device2"), "cloud-orbit-resume".toCharArray(), bytes.toByteArray().inputStream()))
    }
}
