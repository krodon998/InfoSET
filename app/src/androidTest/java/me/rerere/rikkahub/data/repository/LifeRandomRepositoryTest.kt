package me.rerere.rikkahub.data.repository

import android.content.Context
import me.rerere.rikkahub.data.ai.tools.planLifeZip
import me.rerere.rikkahub.data.ai.tools.applyLifeFiles
import me.rerere.rikkahub.data.model.Assistant
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.LifeImportAccess
import me.rerere.rikkahub.data.ai.tools.boundLifeTool
import me.rerere.rikkahub.data.ai.tools.toolDirectoryTool
import me.rerere.rikkahub.data.db.entity.GitHubRepositoryBindingEntity
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolIds
import me.rerere.rikkahub.data.db.entity.SourceIdentityKinds
import me.rerere.rikkahub.data.db.entity.SourceObjectStates
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LifeRandomRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var life: LifeRandomRepository
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun skyKeepsTenDrawsAndPreservesSavedSnapshotsAndPool() = runBlocking {
        val prize = life.addPrize("actor", "prize01", "lottery", "合成", "星")
        val pool = setOf(LifeRandomPoolIds.LOTTERY)
        val saved = life.draw(pool, now = 1L).draw
        life.setFavorite(saved.drawId, true)
        val ids = List(15) { life.draw(pool, now = 2L, observationMicros = it.toLong()).draw.drawId }
        val dao = db.lifeRandomDao()
        assertEquals(ids.takeLast(10).reversed(), life.observeHistory(100).first().map { it.drawId })
        assertTrue(ids.take(5).all { dao.getDraw(it) == null })
        assertEquals(saved.drawId, life.observeSavedDraws(0).first().single().drawId)
        assertTrue(life.readDraw(saved.drawId).draw.favorite)
        life.setFavorite(saved.drawId, false)
        assertTrue(dao.getDraw(saved.drawId) == null)
        repeat(18) { dao.insertDraw(saved.copy(drawId = "legacy-$it")) }
        assertEquals(18, life.trimHistory())
        assertEquals(0, life.trimHistory())
        assertEquals(1L, dao.drawableCount(pool.toList(), null))
        assertEquals(prize, life.draw(pool, now = 3L).draw.sourceObjectId)
    }

    @Test fun datedBoxUsesOriginalScheduleOnFirstImportAndRetry() = runBlocking {
        val path = "一年延时盒/2027/01/01-27/礼物.md"
        val bytes = "# 合成礼物\n\n测试".toByteArray()
        import("box", path, bytes.decodeToString(), LifeMigrationTargets.MAILBOX)
        val scheduled = requireNotNull(me.rerere.rikkahub.data.gifts.DelayedBoxArchiveParser.parseBoundEntry(path, bytes))
        repeat(2) {
            val result = life.routeImported("box", LifeMigrationTargets.MAILBOX, 1L)
            assertEquals(letterRef(scheduled.id).stableKey, result.targetRef)
        }
        val saved = requireNotNull(db.mailboxLetterDao().getLetter(scheduled.id))
        assertEquals(java.time.Instant.parse("2027-01-26T16:00:00Z").toEpochMilli(), saved.unlockAt)
        assertTrue(saved.openedAt == null)
        assertEquals(bytes.decodeToString(), saved.body)
    }

    @Test fun prizeRequestIsIdempotentAndIsolated() = runBlocking {
        suspend fun add(text: String) = life.addPrize("actor", "gift01", "lottery", "合成", text)
        val key = add("小礼物")
        assertEquals(key, add("小礼物"))
        assertEquals(1, db.lifeRandomDao().membersForSource(key).size)
        val pools = setOf(LifeRandomPoolIds.LOTTERY)
        assertEquals(pools.single(), life.chooseSkyPool(pools, key))
        val a = life.draw(pools, now = 10L, observationMicros = 1234567L)
        val b = life.draw(pools, previousSourceObjectId = key, now = 10L, observationMicros = 1234567L)
        assertTrue(a.draw.drawId != b.draw.drawId)
        assertEquals("小礼物", life.readDraw(b.draw.drawId).text)
        assertEquals(1234567L, skyMicros(b.draw.drawId))
        assertTrue(runCatching { add("不同礼物") }.isFailure)
    }

    @Test
    fun offlineZipImportCanMoveRepeatAndUndoWithoutLosingSource() = runBlocking {
        val actor = Assistant(name = "fixture")
        val owner = actor.id.toString()
        val history = HistoricalImportService(db, java.io.File(context.cacheDir, "fixture-$owner"))
        val reading = ReadingRepository(context, db)
        val body = "# 小纸条\n\n synthetic ".toByteArray()
        suspend fun plan(path: String, bytes: ByteArray = body) = planLifeZip(
            LifeZipIndex(sourceSha256(path.toByteArray()), "fixture", mapOf(path to bytes.size.toLong()), 0),
            mapOf(path to bytes), actor, emptyMap(), db.sourceMigrationDao().allObjects(),
        )
        suspend fun write(path: String): String {
            val p = plan(path)
            assertEquals(LifeMigrationTargets.NOTE, p.destinations.single().target)
            return applyLifeFiles(owner, p.files, p.tree, p.fingerprint, db, reading, history)
                .getValue("operationId").jsonPrimitive.content
        }
        val first = write("抽奖/小纸条.md")
        val copy = write("抽奖/小纸条.md")
        assertEquals("0", history.verifyLife(owner, copy).getValue("inserted").jsonPrimitive.content)
        val edited = plan("抽奖/小纸条.md", body + "合并新段落".toByteArray())
        assertTrue(edited.files.single().file.bindingId.startsWith("zip:fixture:copy:"))
        assertTrue(edited.destinations.single().warning.orEmpty().contains("另存"))
        val moved = write("新目录/改名.txt")
        val id = db.lifeRandomDao().allMembers().single().sourceObjectId
        assertEquals("新目录/改名.txt", db.sourceMigrationDao().getObject(id)?.currentPath)
        assertTrue(body.contentEquals(db.sourceMigrationDao().getVersion(id, 1)!!.bytes))
        history.rollback(owner, moved)
        assertEquals("抽奖/小纸条.md", db.sourceMigrationDao().getObject(id)?.currentPath)
        history.rollback(owner, first)
        assertTrue(db.lifeRandomDao().allMembers().isEmpty())
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        life = LifeRandomRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun import(
        objectId: String,
        path: String,
        text: String,
        target: String,
        commit: String = "commit-1",
        allowRelocation: Boolean = false,
    ) {
        val bytes = text.toByteArray()
        SourceMigrationStore(db).importSnapshot(
            SourceSnapshotInput(
                objectId = objectId,
                sourceBindingId = "aire-memory",
                sourceRepo = "krodon998/Aire-memory",
                sourcePath = path,
                gitCommit = commit,
                blobSha = "blob-" + commit,
                bytes = bytes,
                sourceKind = sourceKindForPath(path),
                targetKind = target,
                identityKind = SourceIdentityKinds.SIDECAR,
                expectedContentSha256 = sourceSha256(bytes),
            ),
            allowRelocation = allowRelocation,
        )
    }

    @Test
    fun repeatedNoteRouteDoesNotDuplicateAndMoveKeepsMembership() = runBlocking {
        val raw = "# 小纸条\n今天也要记得吃饭。"
        import("note-1", "旧生活/小纸条/01.md", raw, LifeMigrationTargets.NOTE)
        life.routeImported("note-1")
        life.routeImported("note-1")
        assertEquals(1, db.lifeRandomDao().allMembers().count { it.sourceObjectId == "note-1" })

        import(
            "note-1",
            "搬家后/纸条/01.md",
            raw,
            LifeMigrationTargets.NOTE,
            commit = "commit-2",
            allowRelocation = true,
        )
        life.routeImported("note-1")
        val membership = db.lifeRandomDao().allMembers().single { it.sourceObjectId == "note-1" }
        assertEquals(LifeRandomPoolIds.NOTES, membership.poolId)
        assertEquals("搬家后/纸条/01.md", db.sourceMigrationDao().getObject("note-1")?.currentPath)
    }

    @Test
    fun unavailableAdultSourceStillDrawsExactSavedSnapshotAndFavoritePersists() = runBlocking {
        val raw = "# 欲望碎片\n\n完整正文，原样保存。"
        import("adult-1", "任何位置/欲望碎片/01.md", raw, LifeMigrationTargets.ADULT)
        life.routeImported("adult-1")
        val source = requireNotNull(db.sourceMigrationDao().getObject("adult-1"))
        db.sourceMigrationDao().upsertObject(source.copy(state = SourceObjectStates.SOURCE_UNAVAILABLE))

        val drawn = life.draw(setOf(LifeRandomPoolIds.ADULT), random = Random(0))
        assertEquals(raw, drawn.text)
        assertFalse(drawn.sourceAvailable)
        assertEquals(1, drawn.draw.documentVersion)

        val favorite = life.setFavorite(drawn.draw.drawId, true)
        assertTrue(favorite.favorite)
        assertEquals(raw, life.readDraw(drawn.draw.drawId).text)
    }

    @Test
    fun newlyImportedAdultFragmentEntersPoolOnRoute() = runBlocking {
        import("adult-new", "新位置/欲望碎片/13.md", "# 第十三篇\n正文", LifeMigrationTargets.ADULT)
        life.routeImported("adult-new")

        val member = db.lifeRandomDao().allMembers().single { it.sourceObjectId == "adult-new" }
        assertEquals(LifeRandomPoolIds.ADULT, member.poolId)
    }

    private val sampleBody = "# Fixture\n\n> 写于：2026-12-15 凌晨\n> 当前状态：正式归类仍为待拆信。\n\nSynthetic only"
    private fun historicalFixture(name: String): me.rerere.rikkahub.data.db.entity.MailboxLetterEntity {
        val location = """{"bindingId":"aire-memory","repository":"krodon998/Aire-memory","path":"$name.md","blob":"blob-commit-1"}"""
        val parsed = parseLifeMailboxSource(sampleBody.toByteArray(), name, 1L)
        val row = me.rerere.rikkahub.data.gifts.HistoricalLetters.Letter(
            name, location, "fixture", name, sampleBody, parsed.writtenAt, parsed.unlockAt
        )
        return me.rerere.rikkahub.data.gifts.HistoricalLetters("github/aire-memory", listOf(row)).toLetters().single()
    }

    @Test
    fun sameGitLetterHasOneTargetInEitherOrder() = runBlocking {
        val actor = java.util.UUID.randomUUID().toString()
        val history = HistoricalImportService(db, java.io.File(context.cacheDir, "fixture-$actor"))
        val first = historicalFixture("one")
        import("one", "one.md", sampleBody, LifeMigrationTargets.MAILBOX)
        val ref = life.routeImported("one").targetRef
        assertEquals(0, history.apply(actor, emptyList(), listOf(first)).inserted)
        assertEquals(letterRef("source-mailbox:one").stableKey, ref)
        assertEquals(null, db.mailboxLetterDao().getReferenceAvailability(first.id))
        assertTrue(runCatching { history.apply(actor, emptyList(), listOf(first.copy(body = "changed"))) }.isFailure)

        val second = historicalFixture("two")
        val receipt = history.apply(actor, emptyList(), listOf(second),
            life = NativeReceipt("fixture", 1, emptyList(), emptyMap(), emptyMap()))
        import("two", "two.md", sampleBody, LifeMigrationTargets.MAILBOX)
        assertEquals(letterRef(second.id).stableKey, life.routeImported("two").targetRef)
        assertEquals(null, db.mailboxLetterDao().getReferenceAvailability("source-mailbox:two"))
        val canonical = history.letterHand.operate(actor, "aire-memory", "krodon998/Aire-memory",
            second.id, "letter_preview")
        assertEquals(letterRef(second.id).stableKey, canonical.getValue("canonicalObjectRef").jsonPrimitive.content)
        assertFalse("letter_undo" in canonical.toString())
        assertTrue(runCatching { history.rollback(actor, receipt.operationId) }.isFailure)
        assertNotNull(db.mailboxLetterDao().getReferenceAvailability(second.id))

        import("two", "moved/two.md", sampleBody, LifeMigrationTargets.MAILBOX, allowRelocation = true)
        assertEquals(letterRef(second.id).stableKey, life.routeImported("two").targetRef)
        assertEquals(null, db.mailboxLetterDao().getReferenceAvailability("source-mailbox:two"))
        import("one", "moved/one.md", sampleBody, LifeMigrationTargets.MAILBOX, allowRelocation = true)
        assertEquals(0, history.apply(actor, emptyList(), listOf(first)).inserted)
        import("other", "one.md", sampleBody, LifeMigrationTargets.MAILBOX)
        assertTrue(runCatching { history.apply(actor, emptyList(), listOf(first)) }.isFailure)
    }

    @Test
    fun exactNewerLetterUndoIsScopedIdempotentAndRestorable() = runBlocking {
        val assistant = Assistant(name = "Fixture")
        val actor = assistant.id.toString()
        val history = HistoricalImportService(db, java.io.File(context.cacheDir, "fixture-$actor"))
        val source = db.sourceMigrationDao()
        val mail = db.mailboxLetterDao()
        val target = historicalFixture("old")
        val sibling = historicalFixture("sibling")
        import("old", "old.md", sampleBody, LifeMigrationTargets.MAILBOX)
        val original = life.routeImported("old")
        // Simulate the former two independent writers without changing a user's database.
        source.setTarget("old", LifeMigrationTargets.MAILBOX, null, 1L)
        val batch = history.apply(actor, emptyList(), listOf(target, sibling),
            life = NativeReceipt("fixture", 2, emptyList(), emptyMap(), emptyMap()))
        source.setTarget("old", LifeMigrationTargets.MAILBOX, original.targetRef, 1L)
        suspend fun call(action: String, version: String? = null, request: String? = null, by: String = actor) =
            history.letterHand.operate(by, "aire-memory", "krodon998/Aire-memory", target.id, action, version, request)
        fun kotlinx.serialization.json.JsonObject.value(key: String) = getValue(key).jsonPrimitive.content
        assertEquals("NOT_AVAILABLE", call("letter_preview", by = "other").value("status"))
        // Simulate an installation from before per-letter indexing and a tied cursor boundary.
        val audit = db.daddyHomeDao()
        val oldIndex = requireNotNull(audit.letterOperation(actor, "letter-index/" + handDigest(actor, target.id)))
        audit.upsertAuditEvent(oldIndex.copy(action = "legacy_fixture"))
        repeat(9) {
            val newer = history.apply(actor, emptyList(), emptyList(),
                life = NativeReceipt("empty-$it", 0, emptyList(), emptyMap(), emptyMap()))
            val event = requireNotNull(audit.historicalReceipt(newer.operationId, actor))
            audit.upsertAuditEvent(event.copy(occurredAt = Long.MAX_VALUE - 1))
        }
        val job = call("letter_preview").value("operationId")
        suspend fun resume(action: String) = HistoricalImportService(db, java.io.File(context.cacheDir, "fixture-$actor"))
            .letterHand.operate(actor, "aire-memory", "krodon998/Aire-memory", target.id, action, operationId = job)
        assertEquals("8", resume("letter_status").value("checkedBatches"))
        assertEquals("cancelled", resume("letter_cancel").value("status"))
        assertEquals("cancelled", resume("letter_resume").value("status"))
        assertEquals("searching", call("letter_preview").value("status"))
        val preview = resume("letter_resume")
        assertEquals("ready", resume("letter_status").value("status"))
        assertEquals("preview", preview.value("status"))
        assertFalse(preview.toString().contains("Synthetic only"))
        val token = preview.getValue("object").jsonObject.value("currentRevision")
        assertEquals("CONFLICT", call("letter_undo", "old", "stale").value("status"))
        val home = DaddyHomeRepository(db.daddyHomeDao())
        home.grant(DaddyCapability.TOOL_EXECUTE, executionSource = "TEST")
        home.grant(DaddyCapability.GITHUB_REPOSITORY_READ, "REPOSITORY", "krodon998/Aire-memory", "TEST")
        val access = LifeImportAccess(
            readableArchiveBindings = { listOf(GitHubRepositoryBindingEntity(
                id = "aire-memory", accountId = 1L, actorId = actor, owner = "krodon998",
                repository = "Aire-memory", createdAt = 1L, updatedAt = 1L
            )) },
            resolveRevision = { _, _ -> error("unnecessary revision lookup") },
            listSyncFiles = { _, _, _ -> error("unnecessary scan") },
            readFileBytes = { _, _, _ -> error("unexpected body fetch") },
        )
        val tool = boundLifeTool(assistant, db, access, home, history, ReadingRepository(context, db),
            RecoverySchedulerRepository(database = db, dao = db.recoveryScheduleDao(),
                dynamicPostDao = db.dynamicPostDao(), mailboxLetterDao = mail))
        val directory = toolDirectoryTool(listOf(tool), Model(modelId = "fixture", abilities = listOf(ModelAbility.TOOL)))
        var count = 0
        suspend fun invoke(action: String, revision: String? = null): kotlinx.serialization.json.JsonObject {
            val payload = buildJsonObject {
                put("action", "execute")
                put("tool_name", tool.name)
                put("arguments", buildJsonObject {
                    put("action", action)
                    put("bindingId", "aire-memory")
                    if (revision == null) put("path", "old.md") else {
                        put("objectId", target.id)
                        put("expectedRevision", revision)
                        put("requestId", "request")
                    }
                })
            }
            assertEquals(revision != null, directory.needsApproval(payload))
            count++
            val answer = (directory.execute(payload).single() as UIMessagePart.Text).text
            assertFalse(answer.contains("Synthetic only"))
            return Json.parseToJsonElement(answer).jsonObject
        }
        val located = invoke("letter_preview").getValue("object").jsonObject
        assertEquals(target.id, located.value("objectId"))
        val changed = invoke("letter_undo", located.value("currentRevision"))
        assertEquals(2, count)
        assertEquals("changed", changed.value("status"))
        assertEquals("no-op", call("letter_undo", token, "request").value("status"))
        assertEquals(null, mail.getReferenceAvailability(target.id))
        assertNotNull(mail.getReferenceAvailability("source-mailbox:old"))
        assertNotNull(mail.getReferenceAvailability(sibling.id))
        assertEquals("1", history.verifyLife(actor, batch.operationId).value("individuallyArchived"))
        assertEquals("CONFLICT", call("letter_restore", changed.value("after"), "request").value("status"))
        assertEquals("changed", call("letter_restore", changed.value("after"), "restore").value("status"))
        assertTrue(mail.matchesRawLetter(target.id, sampleBody.toByteArray()))
        assertEquals("0", history.verifyLife(actor, batch.operationId).value("individuallyArchived"))
        assertTrue(mail.markOpened(target.id, Long.MAX_VALUE, "user:self") == 1)
        assertEquals("CONFLICT", call("letter_preview").value("status"))
    }

    @Test
    fun interruptedScanResumesWithOneReceiptAndNoRepeatedDownloads() = runBlocking {
        val assistant = Assistant(name = "fixture")
        val actor = assistant.id.toString()
        val directory = java.io.File(context.cacheDir, "scan-$actor")
        val home = DaddyHomeRepository(db.daddyHomeDao())
        home.grant(DaddyCapability.TOOL_EXECUTE, executionSource = "TEST")
        home.grant(DaddyCapability.GITHUB_REPOSITORY_READ, "REPOSITORY", "fixture/repo", "TEST")
        val contents = (1..9).associate { "小纸条/$it.md" to "# 小纸条\n\nfixture-$it".toByteArray() }
        val tree = contents.mapValues { (_, bytes) ->
            val digest = java.security.MessageDigest.getInstance("SHA-1")
            digest.update("blob ${bytes.size}\u0000".toByteArray())
            digest.digest(bytes).joinToString("") { "%02x".format(it) }
        }
        var fail = true
        var revision = "a".repeat(40)
        var downloads = 0
        val access = LifeImportAccess(
            readableArchiveBindings = { listOf(GitHubRepositoryBindingEntity(
                id = "bound", accountId = 1L, actorId = actor, owner = "fixture",
                repository = "repo", createdAt = 1L, updatedAt = 1L
            )) },
            resolveRevision = { _, _ -> revision },
            listSyncFiles = { _, _, _ -> tree },
            readFileBytes = { _, path, _ ->
                if (fail && path.endsWith("9.md")) error("fixture offline")
                downloads++
                GitHubBinaryFile(path, tree.getValue(path), contents.getValue(path))
            },
        )
        suspend fun step(action: String, op: String? = null, hash: String? = null, key: String = "request"):
            kotlinx.serialization.json.JsonObject {
            val service = HistoricalImportService(db, directory)
            val tool = boundLifeTool(assistant, db, access, home, service, ReadingRepository(context, db),
                RecoverySchedulerRepository(database = db, dao = db.recoveryScheduleDao(),
                    dynamicPostDao = db.dynamicPostDao(), mailboxLetterDao = db.mailboxLetterDao()))
            val input = buildJsonObject {
                put("action", action)
                put("bindingId", "bound")
                put("requestId", key)
                if (op != null) put("operationId", op)
                if (action == "scan") put("paths", kotlinx.serialization.json.buildJsonArray {
                    contents.keys.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                })
                if (hash != null) {
                    put("revision", "a".repeat(40))
                    put("scanHash", hash)
                }
            }
            assertEquals(action == "import", tool.needsApproval(input))
            val response = (tool.execute(input).single() as UIMessagePart.Text).text
            assertFalse(response.contains("fixture-9"))
            return Json.parseToJsonElement(response).jsonObject
        }
        fun kotlinx.serialization.json.JsonObject.field(key: String) = getValue(key).jsonPrimitive.content
        val first = step("scan")
        val op = first.field("operationId")
        assertEquals("pending", first.field("status"))
        assertEquals("8", first.field("completed"))
        assertEquals("interrupted", step("resume", op).field("status"))
        assertEquals("8", step("status", op).field("completed"))
        assertEquals(8, downloads)
        assertTrue(db.sourceMigrationDao().allObjects().isEmpty())
        fail = false
        val hash = step("resume", op).field("scanHash")
        revision = "b".repeat(40)
        assertEquals("CONFLICT", step("import", op, hash).field("status"))
        revision = "a".repeat(40)
        assertEquals("CONFLICT", step("import", op, "wrong").field("status"))
        val receipt = step("import", op, hash)
        assertEquals("verified", receipt.field("status"))
        assertEquals(receipt.field("operationId"), step("import", op, hash).field("operationId"))
        assertEquals(9, downloads)
        assertEquals(9, db.sourceMigrationDao().allObjects().size)
        val other = step("scan", key = "cancel").field("operationId")
        assertEquals("cancelled", step("cancel", other, key = "cancel").field("status"))
        assertEquals("cancelled", step("resume", other, key = "cancel").field("status"))
        assertEquals(9, db.sourceMigrationDao().allObjects().size)
    }

    @Test
    fun pendingFutureLetterRemainsUnreadAfterMigration() = runBlocking {
        val raw = """
            # 给隐｜在家还漏着风的时候

            > 写于：2026-12-15 凌晨
            > 对象类型：信箱／未来信（待拆信语义）
            > 当前状态：正式归类仍为待拆信。

            这封信的正文曾在别处看过，迁入后仍然等待拆信。
        """.trimIndent()
        import("future-1", "旧生活/信箱/待拆信/2026-12-15.md", raw, LifeMigrationTargets.MAILBOX)
        val routed = life.routeImported("future-1")

        assertNotNull(routed.targetRef)
        val letter = MailboxRepository(db.mailboxLetterDao()).getLetter("source-mailbox:future-1")
        assertNotNull(letter)
        assertEquals(null, letter?.openedAt)
        assertTrue(requireNotNull(letter).unlockAt <= System.currentTimeMillis())
    }
}
