package me.rerere.rikkahub.data.vault

import java.nio.file.Files
import java.util.UUID
import javax.crypto.KeyGenerator
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.ai.tools.diaryAccessReceipt
import me.rerere.rikkahub.data.ai.tools.diaryToolPage
import me.rerere.rikkahub.data.ai.tools.diaryTrashPage
import org.junit.Assert.*
import org.junit.Test

class LocalJournalTest {
    private val root = Files.createTempDirectory("actor").toFile()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val journal = LocalJournal(root, key)

    @org.junit.After fun cleanup() { root.deleteRecursively() }

    @Test fun requestFromYinIsVerifiableAfterGrantReopenAndRevocation() {
        val date = "2026-12-22"
        val time = java.time.Instant.parse("2026-12-22T08:00:00Z").toEpochMilli()
        val me = DiaryOwner.AIRE
        val yin = DiaryOwner.YIN
        val id = UUID.randomUUID()
        val second = UUID.randomUUID()
        for (key in listOf(id, second)) {
            journal.accept(newDiary(me, DiaryVisibility.PRIVATE, "synthetic-body", listOf("hidden-tag"),
                listOf(DiaryFile("hidden-file", "YWJj")), key, time, date))
        }
        fun reopen() = LocalJournal(root, key)
        fun fetch(t: Long) = reopen().access(id).diaryAccessReceipt(t)
        fun inbox() = diaryToolPage(reopen().pages(me, time, hidePrivate = true), true, date, "", null, 0, time)
        fun verify(t: Long, state: String, visible: Boolean) {
            val receipt = fetch(t)
            assertEquals(state, receipt.field("access_state"))
            assertEquals(JsonPrimitive(visible), receipt["yin_readable"])
            assertEquals(JsonPrimitive(true), receipt["aire_readable"])
            assertEquals(receipt["aire_readable"], receipt["readable"])
            val view = reopen().page(id, yin, t)
            assertEquals(visible, view.content != null)
            assertEquals(visible, view.matches("hidden-tag"))
            assertEquals(visible, view.matches("hidden-file"))
            assertNull(reopen().page(second, yin, t).content)
            assertNull(reopen().access(id).content)
            assertTrue(receipt.keys.none { it in setOf("body", "tags", "files", "source", "title") })
        }

        verify(time, "private", false)
        journal.share(id, 1, yin, DiaryAction.REQUEST, time)
        verify(time, "pending", false)
        val request = inbox().getValue("items").jsonArray.single().jsonObject
        assertEquals(id.toString(), request.field("segmentId"))
        assertEquals("2", request.field("version"))
        assertEquals(time.toString(), request.field("requested_at"))
        assertFalse(inbox().toString().contains("synthetic-body"))
        val grant = reopen().share(id, request.field("version").toLong(), me, DiaryAction.ALLOW_HOUR, time + 1)
        assertEquals(fetch(time + 1), grant.diaryAccessReceipt(time + 1))
        assertEquals("0", inbox().field("total"))
        val end = time + 1 + DIARY_HOUR
        assertEquals(end.toString(), fetch(time + 1).field("until"))
        verify(time + 1, "hour", true)
        assertEquals("synthetic-body", reopen().page(id, yin, time + 1).content?.body)
        assertEquals("YWJj", reopen().page(id, yin, time + 1).content?.files?.single()?.encoded)
        verify(end - 1, "hour", true)
        verify(end, "expired", false)
        assertFalse("until" in fetch(end))
        val stale = runCatching { reopen().share(id, 2, me, DiaryAction.REVOKE, time + 2) }.exceptionOrNull()
        assertTrue(stale is DiaryVersionChanged)
        val revoke = reopen().share(id, grant.version, me, DiaryAction.REVOKE, time + 2)
        assertEquals(4L, revoke.version)
        assertEquals(fetch(time + 2), revoke.diaryAccessReceipt(time + 2))
        verify(time + 2, "revoked", false)
        assertFalse("until" in fetch(time + 2))
        assertEquals("synthetic-body", reopen().page(id, me, time + 2).content?.body)
        assertEquals(setOf(id, second), reopen().ids(10).toSet())
    }

    @Test fun inboxPaginatesOnlyPendingRequestsForAireAndFiltersByExactPage() {
        val me = DiaryOwner.AIRE
        val yin = DiaryOwner.YIN
        val now = System.currentTimeMillis()
        val ids = List(25) { i ->
            val id = journal.append(UUID.randomUUID(), "JRN", "sensitive-request-$i")
            journal.share(id, 1, yin, DiaryAction.REQUEST, now + i)
            id
        }
        val mine = journal.writePage(yin, DiaryVisibility.PRIVATE, "private-yin", emptyList(), emptyList())
        journal.share(mine, 1, me, DiaryAction.REQUEST, now)
        journal.writePage(yin, DiaryVisibility.SHARED, "shared", emptyList(), emptyList())
        val pages = journal.pages(me, now + 100, hidePrivate = true)
        assertTrue(pages.filter { it.visibility == DiaryVisibility.PRIVATE }.all { it.content == null })
        fun batch(offset: Int = 0, id: UUID? = null, day: String = "", query: String = "") =
            diaryToolPage(pages, true, day, query, id, offset, now + 100)
        val first = batch()
        assertEquals("25", first.field("total"))
        assertEquals("true", first.field("has_more"))
        val second = batch(first.field("next_offset").toInt())
        assertEquals("false", second.field("has_more"))
        assertFalse("next_offset" in second)
        val results = first.getValue("items").jsonArray + second.getValue("items").jsonArray
        assertEquals(ids.reversed().map { it.toString() }, results.map { it.jsonObject.field("segmentId") })
        assertFalse(results.toString().contains("sensitive-request"))
        assertEquals("1", batch(id = ids.first()).field("total"))
        assertEquals("0", batch(id = mine).field("total"))
        assertEquals("0", batch(day = "1901").field("total"))
        assertEquals("0", batch(query = "sensitive-request").field("total"))
        assertTrue(batch(Int.MAX_VALUE).getValue("items").jsonArray.isEmpty())
        assertTrue(runCatching { batch(-1) }.isFailure)
        val listing = diaryToolPage(pages, false, "", "", mine, 0, now + 100)
        assertEquals("1", listing.field("total"))
        assertEquals("true", listing.getValue("items").jsonArray.single().jsonObject.field("yin_readable"))
        assertFalse(listing.toString().contains("private-yin"))
    }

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

    @Test fun sharedRecycleSurvivesRestartAndBindsEachRestoreToItsAuthorAndRevision() {
        val me = DiaryOwner.YIN
        val other = DiaryOwner.AIRE
        val id = journal.writePage(me, DiaryVisibility.SHARED, "fixture", listOf("tag"), listOf(DiaryFile("f", "YWJj")))
        val before = journal.page(id, other)
        val record = checkNotNull(journal.deletePage(id, before.version, me))
        val reopened = LocalJournal(root, key)
        assertEquals(2L, record.version)
        assertEquals(record, reopened.recyclePage(id, 1, me))
        assertEquals("fixture", reopened.trash(me).single().preview)
        assertTrue(reopened.trash(other).isEmpty())
        assertTrue(reopened.stamps().isEmpty())
        for (viewer in DiaryOwner.entries) {
            assertTrue(reopened.pages(viewer).isEmpty())
            assertTrue(runCatching { reopened.page(id, viewer) }.exceptionOrNull() is DiaryPageRecycled)
        }
        assertTrue(runCatching { reopened.access(id) }.exceptionOrNull() is DiaryPageRecycled)
        assertTrue(runCatching {
            reopened.writePage(me, DiaryVisibility.SHARED, "changed", emptyList(), emptyList(), id, 2)
        }.isFailure)
        assertTrue(runCatching { reopened.recyclePage(id, 2, other, record.receipt) }.isFailure)
        assertTrue(runCatching { reopened.recyclePage(id, 1, me, record.receipt) }.exceptionOrNull() is DiaryVersionChanged)
        assertTrue(runCatching { reopened.recyclePage(id, 2, me, UUID.randomUUID()) }.exceptionOrNull() is DiaryReceiptMismatch)
        val restored = reopened.recyclePage(id, 2, me, record.receipt)
        assertEquals(restored, journal.recyclePage(id, 2, me, record.receipt))
        assertEquals(3L, restored.version)
        assertTrue(journal.trash(me).isEmpty())
        val after = journal.page(id, other)
        assertEquals(before.created, after.created)
        assertEquals(before.day, after.day)
        assertEquals(before.edited, after.edited)
        assertEquals("fixture", after.content?.body)
        assertEquals(listOf("tag"), after.content?.tags)
        assertEquals("YWJj", after.content?.files?.single()?.encoded)
        assertTrue(runCatching { journal.recyclePage(id, 1, me) }.exceptionOrNull() is DiaryVersionChanged)
        val next = journal.recyclePage(id, 3, me)
        assertNotEquals(record.receipt, next.receipt)
        assertTrue(runCatching { journal.recyclePage(id, 4, me, record.receipt) }.exceptionOrNull() is DiaryReceiptMismatch)
        assertEquals(next, journal.trash(me).single().record)
        val secret = journal.writePage(other, DiaryVisibility.PRIVATE, "secret", emptyList(), emptyList())
        assertTrue(runCatching { journal.recyclePage(secret, 1, other) }.isFailure)
        assertEquals("secret", journal.page(secret, other).content?.body)
    }

    @Test fun purgeRequiresTheAuthorsCurrentTrashReceiptAndSurvivesReopen() {
        val me = DiaryOwner.YIN
        val id = journal.writePage(me, DiaryVisibility.SHARED, "remove me", listOf("tag"), listOf(DiaryFile("f", "YWJj")))
        val other = journal.writePage(DiaryOwner.AIRE, DiaryVisibility.SHARED, "keep", emptyList(), emptyList())
        val first = journal.recyclePage(id, 1, me)
        assertTrue(runCatching { journal.purgeRecycled(first, DiaryOwner.AIRE) }.isFailure)
        val restored = journal.recyclePage(id, first.version, me, first.receipt)
        assertTrue(runCatching { journal.purgeRecycled(first, me) }.exceptionOrNull() is DiaryReceiptMismatch)
        assertTrue(runCatching { journal.purgeRecycled(restored, me) }.isFailure)
        val second = journal.recyclePage(id, restored.version, me)
        assertTrue(runCatching { journal.purgeRecycled(first, me) }.isFailure)
        assertTrue(runCatching { journal.purgeRecycled(second.copy(receipt = UUID.randomUUID()), me) }.isFailure)
        journal.purgeRecycled(second, me)
        val fresh = LocalJournal(root, key)
        assertFalse(id in fresh.storedIds(Int.MAX_VALUE))
        assertTrue(fresh.trash(me).isEmpty())
        assertTrue(runCatching { fresh.recyclePage(id, second.version, me, second.receipt) }.isFailure)
        assertEquals("keep", fresh.page(other, me).content?.body)
    }

    @Test fun portablePackPreservesTrashAndBlocksStaleProjectionAndMalformedRecycleState() {
        val me = DiaryOwner.AIRE
        val id = journal.writePage(me, DiaryVisibility.SHARED, "fixture-body", listOf("fixture-tag"),
            listOf(DiaryFile("fixture-file", "YWJj")))
        val original = journal.page(id, me)
        val projection = newDiary(me, DiaryVisibility.SHARED, "fixture-body", emptyList(), emptyList(),
            id, original.created, original.day, original.edited, "room")
        val record = journal.recyclePage(id, 1, me)
        val row = journal.load(id)
        assertTrue(runCatching { DiaryEntry(JsonObject(row - "diaryRecycle")) }.isFailure)
        assertTrue(runCatching { DiaryEntry(JsonObject(row + ("diarySchema" to JsonPrimitive(2)))) }.isFailure)
        val pass = "twelve-little-moons".toCharArray()
        val output = java.io.ByteArrayOutputStream()
        assertEquals(1, JournalPack.write(journal, pass, output, true))
        assertFalse(output.toString("UTF-8").contains("fixture-"))
        val second = LocalJournal(root.resolve("device"), KeyGenerator.getInstance("AES").generateKey())
        second.importShared(projection)
        repeat(2) { assertEquals(1, JournalPack.restore(second, pass, output.toByteArray().inputStream(), true)) }
        assertTrue(second.pages(me).isEmpty())
        assertTrue(runCatching { second.importShared(projection) }.isFailure)
        assertEquals(record, second.trash(me).single().record)
        second.recyclePage(id, 2, me, record.receipt)
        assertEquals("YWJj", second.page(id, me).content?.files?.single()?.encoded)
        assertTrue(runCatching { JournalPack.restore(second, pass, output.toByteArray().inputStream(), true) }.isFailure)
        assertEquals(3L, second.page(id, me).version)
    }

    @Test fun trashPaginationOnlyReturnsAireReceiptsAndNoContent() {
        val me = DiaryOwner.AIRE
        for (n in 0..25) {
            val owner = if (n == 25) DiaryOwner.YIN else me
            val id = journal.writePage(owner, DiaryVisibility.SHARED, "fixture-body", listOf("fixture-tag"),
                listOf(DiaryFile("fixture-file", "YWJj")))
            journal.recyclePage(id, 1, owner, now = 100L + n)
        }
        val records = journal.trash(me) + journal.trash(DiaryOwner.YIN)
        val first = diaryTrashPage(records, "", null, 0)
        assertEquals("25", first.field("total"))
        assertFalse("fixture-" in first.toString() || "YWJj" in first.toString())
        assertEquals(24, first.getValue("items").jsonArray.size)
        val tail = diaryTrashPage(records, "", null, first.field("next_offset").toInt())
        assertEquals("false", tail.field("has_more"))
        val last = tail.getValue("items").jsonArray.single().jsonObject
        assertEquals("100", last.field("deleted_at"))
        assertEquals("trashed", last.field("status"))
        val exact = diaryTrashPage(records, last.field("day"), UUID.fromString(last.field("segmentId")), 0)
        assertEquals(last, exact.getValue("items").jsonArray.single())
        assertTrue(runCatching { diaryTrashPage(records, "", null, -1) }.isFailure)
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

    @Test fun handoffPagesIgnoreSearchCapAndRespectKindsVersionsAndOwnership() {
        fun run(vararg args: Pair<String, JsonElement>) =
            LocalJournal(root, key).handoffs(root.name, JsonObject(args.toMap()))
        val expected = (1..106).map { journal.append(UUID.randomUUID(), "HOF", "synthetic-secret-$it").toString() }.sorted()
        val diary = journal.append(UUID.randomUUID(), "JRN", "protected")
        val intent = journal.append(UUID.randomUUID(), "INT", "protected")
        val found = mutableListOf<String>()
        val list = "action" to JsonPrimitive("handoff_list")
        var page = run(list)
        while (true) {
            assertEquals(106, page.field("total").toInt())
            assertFalse(page.toString().contains("secret"))
            found.addAll(page.getValue("items").jsonArray.map { it.jsonObject.field("ref") })
            if (!page.getValue("hasMore").jsonPrimitive.boolean) break
            page = run(list, "after" to page.getValue("next"))
        }
        assertEquals(expected, found)
        fun set(id: String, version: Int, action: String = "handoff_archive") = run(
            "action" to JsonPrimitive(action), "ref" to JsonPrimitive(id), "version" to JsonPrimitive(version))
        assertThrows(IllegalStateException::class.java) { set(diary.toString(), 1) }
        assertThrows(IllegalStateException::class.java) { set(intent.toString(), 1) }
        assertThrows(IllegalStateException::class.java) { journal.handoffs("other", JsonObject(mapOf(list))) }
        val id = expected.first()
        val body = journal.load(UUID.fromString(id))["body"]
        val archived = set(id, 1)
        assertEquals(archived, set(id, 1))
        assertEquals("STALE_VERSION", set(id, 1, "handoff_restore").field("code"))
        assertEquals("105", run(list, "archived" to JsonPrimitive(false)).field("total"))
        assertEquals(archived, run(list, "archived" to JsonPrimitive(true)).getValue("items").jsonArray.single())
        assertEquals("false", set(id, 2, "handoff_restore").field("archived"))
        assertEquals("STALE_VERSION", set(id, 1).field("code"))
        assertEquals(body, journal.load(UUID.fromString(id))["body"])
    }

    @Test fun importedClosuresPreserveBodyAndNeverPromoteOrOverrideALocalDecision() {
        for ((category, state) in listOf("intent-completed" to "DONE", "intent-archived" to "DISMISSED",
                "intent-superseded" to "SUPERSEDED")) {
            val id = UUID.randomUUID()
            val row = verifiedJournal(buildJsonObject {
                put("id", id.toString()); put("source_tag", "AIRE-INT-$id"); put("body", "private")
                put("title",""); put("createdAt", 100L); put("digest", journalHash("private")); put("category", category)
            }, true)
            journal.accept(row)
            val before = journal.intent(root.name, id)
            assertEquals(state, before.state)
            assertTrue(before.archived)
            assertNull(before.target)
            val after = journal.commitIntent(root.name, before, JsonObject(emptyMap()), null, "restore")
            assertEquals("PENDING", after.state)
            assertFalse(after.archived)
            assertEquals("private", journal.load(id).field("body"))
        }
    }
}
