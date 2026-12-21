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

    @Test fun onlyWriterCanDeleteTheReviewedPage() {
        for (owner in DiaryOwner.entries) for (visibility in DiaryVisibility.entries) {
            val id = journal.writePage(owner, visibility, "a", emptyList(), emptyList())
            val version = journal.page(id, owner).version
            val other = DiaryOwner.entries.first { it != owner }
            assertTrue(runCatching { journal.deletePage(id, version, other) }.isFailure)
            assertTrue(runCatching { journal.deletePage(id, version + 1, owner) }.isFailure)
            journal.deletePage(id, version, owner)
            assertFalse(id in journal.ids(100))
        }
    }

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

    @Test fun symmetricConsentSurvivesRestartAndExpiresExactly() {
        for (owner in DiaryOwner.entries) {
            val other = DiaryOwner.entries.single { it != owner }
            val file = DiaryFile("密页.txt", "YWJj")
            val id = journal.writePage(owner, DiaryVisibility.PRIVATE, "私密正文", listOf("旅行"), listOf(file))
            val now = System.currentTimeMillis()
            fun page(t: Long = now) = LocalJournal(root, key).page(id, other, t)
            assertNull(page().content)
            for (term in listOf("私密", "旅行", "密页", "AIRE-JRN")) assertFalse(page().matches(term))
            assertTrue(runCatching { journal.share(id, 1, other, DiaryAction.ALLOW_ALWAYS, now) }.isFailure)
            assertTrue(runCatching { journal.share(id, 1, owner, DiaryAction.REQUEST, now) }.isFailure)
            journal.share(id, 1, other, DiaryAction.REQUEST, now)
            assertTrue(page().access.pending)
            assertTrue(runCatching { journal.share(id, 1, owner, DiaryAction.ALLOW_ALWAYS, now) }.isFailure)
            journal.share(id, 2, owner, DiaryAction.DENY, now)
            assertNull(page().content)
            journal.share(id, 3, other, DiaryAction.REQUEST, now)
            journal.share(id, 4, owner, DiaryAction.ALLOW_HOUR, now)
            assertTrue(page(now + DIARY_HOUR - 1).matches("#旅行"))
            assertEquals("YWJj", page().content?.files?.single()?.encoded)
            assertNull(page(now + DIARY_HOUR).content)
            journal.share(id, 5, owner, DiaryAction.ALLOW_ALWAYS, now + DIARY_HOUR)
            assertEquals("私密正文", page(now + DIARY_HOUR * 2).content?.body)
            journal.share(id, 6, owner, DiaryAction.REVOKE, now + DIARY_HOUR * 2)
            assertNull(page(now + DIARY_HOUR * 2).content)
            assertEquals(6, page().events.size)
            assertEquals("私密正文", journal.page(id, owner).content?.body)
            if (owner == DiaryOwner.YIN) {
                assertTrue(runCatching { journal.aireRecord(id) }.isFailure)
                assertTrue(runCatching { journal.remove(id) }.isFailure)
                assertTrue(runCatching { journal.revise(id, "7", null) }.isFailure)
            }
        }
    }

    @Test fun fourCombinationsAndPortableDiaryOnly() {
        for (author in DiaryOwner.entries) for (visibility in DiaryVisibility.entries) {
            val id = journal.writePage(author, visibility, "日光", listOf("夏"), listOf(DiaryFile("a.txt", "YQ==")))
            val other = DiaryOwner.entries.single { it != author }
            assertTrue(runCatching { journal.writePage(other, visibility, "伪造", emptyList(), emptyList(), id, 1) }.isFailure)
            assertEquals(visibility == DiaryVisibility.SHARED, journal.page(id, other).content != null)
            if (visibility == DiaryVisibility.PRIVATE) journal.share(id, 1, author, DiaryAction.ALLOW_ALWAYS)
        }
        journal.append(UUID.randomUUID(), "HOF", "handoff")
        journal.append(UUID.randomUUID(), "INT", "intent")
        val output = java.io.ByteArrayOutputStream()
        val pass = "twelve-little-moons".toCharArray()
        assertEquals(4, JournalPack.write(journal, pass, output, true))
        val bytes = output.toByteArray()
        assertFalse(bytes.decodeToString().contains("日光"))
        val other = LocalJournal(root.resolve("device2"), KeyGenerator.getInstance("AES").generateKey())
        assertTrue(runCatching { JournalPack.restore(other, pass, bytes.dropLast(1).toByteArray().inputStream()) }.isFailure)
        assertTrue(other.ids(10).isEmpty())
        repeat(2) { assertEquals(4, JournalPack.restore(other, pass, bytes.inputStream())) }
        assertEquals(4, other.ids(10).size)
        for (page in other.pages(DiaryOwner.YIN)) {
            assertEquals(journal.load(page.id), other.load(page.id))
            assertEquals("日光", page.content?.body)
            assertEquals("a.txt", page.content?.files?.single()?.name)
        }
        val old = other.pages(DiaryOwner.AIRE).first { it.visibility == DiaryVisibility.PRIVATE }
        other.share(old.id, old.version, old.owner, DiaryAction.REVOKE)
        assertTrue(runCatching { JournalPack.restore(other, pass, bytes.inputStream()) }.isFailure)
        assertFalse(other.page(old.id, old.owner).access.active(System.currentTimeMillis()))
    }

    @Test fun oldRoomProjectionIsIdempotentAndCannotReplacePrivate() {
        val row = newDiary(DiaryOwner.YIN, DiaryVisibility.SHARED, "first", emptyList(), emptyList(), origin = "room")
        val id = UUID.fromString(row.field("id"))
        repeat(2) { journal.importShared(row) }
        assertEquals(1, journal.pages(DiaryOwner.AIRE).size)
        val secret = journal.append(UUID.randomUUID(), "JRN", "protected")
        assertTrue(runCatching { journal.importShared(JsonObject(row + ("id" to JsonPrimitive(secret.toString())))) }.isFailure)
        assertNull(journal.page(secret, DiaryOwner.YIN).content)
        assertEquals("protected", journal.page(secret, DiaryOwner.AIRE).content?.body)
    }

    @Test fun publicBackupThenEncryptedPackRestoresAttachmentWithoutOverwritingEdits() {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID()
        val owner = DiaryOwner.YIN
        val full = newDiary(owner, DiaryVisibility.SHARED, "summer", listOf("river"),
            listOf(DiaryFile("water.txt", "YQ==")), id, now)
        journal.accept(full)
        val out = java.io.ByteArrayOutputStream()
        val pass = "spring-autumn".toCharArray()
        JournalPack.write(journal, pass, out, true)
        val target = LocalJournal(root.resolve("next"), KeyGenerator.getInstance("AES").generateKey())
        target.importShared(newDiary(owner, DiaryVisibility.SHARED, "summer", emptyList(), emptyList(), id, now, origin = "room"))
        JournalPack.restore(target, pass, out.toByteArray().inputStream())
        assertEquals(full, target.load(id))
        target.writePage(owner, DiaryVisibility.SHARED, "updated", emptyList(), emptyList(), id, 1)
        assertTrue(runCatching { JournalPack.restore(target, pass, out.toByteArray().inputStream()) }.isFailure)
        assertEquals("updated", target.page(id, owner).content?.body)
    }

    @Test fun cancelledRequestAndConcurrentResponses() {
        val id = journal.writePage(DiaryOwner.AIRE, DiaryVisibility.PRIVATE, "hidden", emptyList(), emptyList())
        journal.share(id, 1, DiaryOwner.YIN, DiaryAction.REQUEST)
        journal.share(id, 2, DiaryOwner.YIN, DiaryAction.WITHDRAW)
        assertFalse(journal.page(id, DiaryOwner.AIRE).access.pending)
        assertTrue(runCatching { journal.share(id, 2, DiaryOwner.AIRE, DiaryAction.ALLOW_ALWAYS) }.isFailure)
        journal.share(id, 3, DiaryOwner.YIN, DiaryAction.REQUEST)
        val gate = java.util.concurrent.CountDownLatch(1)
        val success = java.util.concurrent.atomic.AtomicInteger()
        val writers = listOf(DiaryAction.DENY, DiaryAction.ALLOW_HOUR).map { action ->
            kotlin.concurrent.thread {
                gate.await()
                if (runCatching { LocalJournal(root, key).share(id, 4, DiaryOwner.AIRE, action) }.isSuccess) success.incrementAndGet()
            }
        }
        gate.countDown()
        writers.forEach { it.join() }
        assertEquals(1, success.get())
        assertEquals(5L, journal.page(id, DiaryOwner.YIN).version)
    }
}
