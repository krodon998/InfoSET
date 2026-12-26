package me.rerere.rikkahub.data.ai.tools

import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.GitHubBinaryFile
import me.rerere.rikkahub.data.repository.GitHubTextFile
import org.junit.Assert.*
import org.junit.Test

class MonthlyLetterGitHubTest {
    private val source = MonthlyManifestSource(
        "binding", "owner/repo", "main", "commit", "new/place/manifest.json", "manifest-hash", "prefix", 11,
    )

    private val manifest = buildJsonObject {
        put("schema_version", 1)
        put("source", "monthly_life_letters")
        put("kind", "MONTHLY_LIFE_LETTER")
        put("timezone", "Asia/Shanghai")
        put("import_root", "old/place/")
        put("entries", buildJsonArray {
            for (month in 1..12) add(buildJsonObject {
                put("path", "private-$month.md")
                put("unlock_date", "2028-${month.toString().padStart(2, '0')}-07")
            })
        })
    }.toString()

    private suspend fun load(
        location: MonthlyManifestSource = source,
        args: JsonObject = location.coordinates(),
        text: String = manifest,
        body: String = "# 隐藏标题\n\n封存正文",
        actor: String = "aire",
        head: suspend () -> String = { location.revision },
    ) = loadMonthlySelection(actor, location, args, text, { path, revision ->
        assertEquals(location.revision, revision)
        assertTrue(path.startsWith(location.path.substringBeforeLast('/') + "/"))
        GitHubBinaryFile(location.canonical(path), "blob", body.toByteArray())
    }, head)

    @Test
    fun manifestWithoutCollectionUsesCurrentDirectoryAndEmitsNoPrivateFields() = runBlocking {
        val scan = load()
        val result = monthlyScanResult(scan, 1)
        assertEquals(12, result.getValue("total").jsonPrimitive.int)
        assertEquals(11, result.getValue("wouldInsert").jsonPrimitive.int)
        assertEquals(12, result.getValue("unlockAt").jsonArray.size)
        assertTrue(scan.rows.all { it.openedAt == null })
        for (secret in listOf("private-", "隐藏标题", "封存正文", "title", "body", "summary", "sample")) {
            assertFalse(result.toString().contains(secret))
        }
        val replay = load(args = JsonObject(scan.pin + ("action" to JsonPrimitive("import"))))
        assertEquals(scan.pin, replay.pin)
        assertEquals(scan.rows.map { it.id }, load(source.copy(path = "moved/manifest.json")).rows.map { it.id })
    }

    @Test
    fun importMustEchoEveryCoordinateAndFingerprint() = runBlocking {
        val pin = JsonObject(load().pin + ("action" to JsonPrimitive("import")))
        for (field in pin.keys - "action") {
            for (wrong in listOf(JsonObject(pin - field), JsonObject(pin + (field to JsonPrimitive("different"))))) {
                val result = safeMonthlyRead { load(args = wrong).pin }
                assertEquals("rescan_required", result.getValue("status").jsonPrimitive.content)
            }
        }
        for (result in listOf(
            safeMonthlyRead { load(args = pin, body = "changed").pin },
            safeMonthlyRead { load(args = pin, actor = "someone-else").pin },
            safeMonthlyRead { load(source.copy(accountId = 12), args = pin).pin },
        )) assertEquals("rescan_required", result.getValue("status").jsonPrimitive.content)
    }

    @Test
    fun changedBranchDuringReadCannotProceedToImport() = runBlocking {
        var calls = 0
        val result = safeMonthlyRead {
            load(head = { if (calls++ == 0) source.revision else "new-commit" }).pin
        }
        assertEquals("rescan_required", result.getValue("status").jsonPrimitive.content)
        assertEquals(0, result.getValue("inserted").jsonPrimitive.int)
    }

    @Test
    fun invalidBatchAndReadErrorsCannotRevealSecretNamesOrPartialContent() = runBlocking {
        for (result in listOf(
            safeMonthlyRead { load(text = manifest.replace("private-3", "../secret")).pin },
            safeMonthlyRead { load(text = manifest.replace("Asia/Shanghai", "secret")).pin },
            safeMonthlyRead { error("secret filename and body") },
        )) {
            assertEquals("validation_failed", result.getValue("status").jsonPrimitive.content)
            assertEquals(12, result.getValue("failed").jsonPrimitive.int)
            assertFalse("secret" in result.toString())
        }
    }

    @Test(expected = CancellationException::class)
    fun cancellationNeverBecomesASuccessfulImport() {
        runBlocking { safeMonthlyRead { throw CancellationException() } }
    }

    @Test
    fun discoveryForwardsOriginalPinsToTheMailboxAdapter() = runBlocking {
        val github = Tool("historical_import_github", "fixture") {
            listOf(UIMessagePart.Text(buildJsonObject {
                put("revision", source.revision)
                put("branch", source.branch)
                put("repository", source.repository)
                put("candidates", buildJsonArray {
                    add(buildJsonObject { put("path", source.path); put("blob", source.blob) })
                })
            }.toString()))
        }
        val output = discoverHistorySources(listOf(github)).execute(buildJsonObject {
            put("source", "github")
            put("bindingId", source.bindingId)
            put("domain", "mailbox")
        }).single() as UIMessagePart.Text
        val args = Json.parseToJsonElement(output.text).jsonArray.single().jsonObject.getValue("candidates")
            .jsonArray.single().jsonObject.getValue("readArguments").jsonObject
        assertEquals("scan", args.getValue("action").jsonPrimitive.content)
        assertEquals(source.coordinates(), JsonObject(args - "action"))
    }

    @Test
    fun typedDiscoveryIgnoresOtherCollectionsAndReadsOnlyManifests() = runBlocking {
        val entries = buildMap {
            repeat(500) { put("$it/document.json", "unrelated") }
            put("elsewhere/manifest.json", "other")
            put(source.path, source.blob)
        }
        val inspected = mutableSetOf<String>()
        val found = discoverGithubHistory(
            buildJsonObject { put("source", "monthly_life_letters") },
            JsonObject(source.coordinates() - "path" - "blob"),
            entries,
        ) { path ->
            inspected += path
            GitHubTextFile(path, entries.getValue(path),
                if (path == source.path) manifest else """{"collection":"irrelevant"}""")
        }
        assertEquals(setOf("elsewhere/manifest.json", source.path), inspected)
        assertEquals("scan", found.result.getValue("nextAction").jsonPrimitive.content)
        assertEquals(source.coordinates(), JsonObject(found.result - "status" - "nextAction"))
        val scan = load(args = JsonObject(found.result + ("action" to JsonPrimitive("scan"))))
        assertEquals("import", monthlyScanResult(scan, 0).getValue("nextAction").jsonPrimitive.content)
        for (secret in listOf("irrelevant", "private-", "document.json", "elsewhere")) {
            assertFalse(secret in found.result.toString())
        }
    }

    @Test
    fun discoveryNeverAutoSelectsAmbiguousPartialOrUnreadableSources() = runBlocking {
        val input = buildJsonObject { put("source", "monthly_life_letters") }
        val entries = (1..60).associate { "$it/manifest.json" to "$it" }
        for ((size, unreadable) in listOf(2 to false, 2 to true, 60 to false)) {
            var reads = 0
            val result = discoverGithubHistory(input, buildJsonObject {}, entries.entries.take(size).associate {
                it.key to it.value
            }) { path ->
                reads++
                if (unreadable && path.startsWith("1/")) error("private-file")
                GitHubTextFile(path, entries.getValue(path), manifest)
            }
            assertTrue(reads <= 12)
            assertNull(result.file)
            assertFalse("private-file" in result.result.toString())
            assertEquals(size > 12, "next" in result.result)
            assertFalse("nextAction" in result.result)
        }
        val legacy = discoverGithubHistory(buildJsonObject {}, buildJsonObject {}, entries) {
            error("legacy discovery should not load files")
        }
        assertEquals(12, legacy.result.getValue("candidates").jsonArray.size)
        assertTrue("next" in legacy.result)
    }

    private fun blobId(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob ${bytes.size}\u0000".toByteArray())
        return digest.digest(bytes).toHexString()
    }

    @Test
    fun preflightOnlyReusesAnImmutableBatchOnceAndRechecksTheHead() = runBlocking {
        val pinned = source.copy(revision = "a".repeat(40), blob = blobId(manifest.toByteArray()))
        val buffer = MonthlyPreflight()
        val bytes = "# private\n\nsealed\r\n".toByteArray()
        var reads = 0
        var checks = 0
        suspend fun selection(args: JsonObject, head: String = pinned.revision) =
            loadMonthlySelection(
                "aire", pinned, args, manifest,
                read = { path, _ ->
                    reads++
                    GitHubBinaryFile(pinned.canonical(path), blobId(bytes), bytes)
                },
                currentRevision = { checks++; head },
                preflight = buffer,
                resolvedRevision = pinned.revision,
            )
        val scan = selection(pinned.coordinates())
        val importArgs = JsonObject(scan.pin + ("action" to JsonPrimitive("import")))
        assertNull(buffer.take("other-actor", pinned, scan.pin["scanHash"]))
        assertNull(buffer.take("aire", pinned.copy(accountId = 7), scan.pin["scanHash"]))
        assertNull(buffer.take("aire", pinned, JsonPrimitive("invented")))
        assertEquals(scan, selection(importArgs))
        assertEquals(12, reads)
        assertEquals(2, checks)
        selection(importArgs)
        assertEquals(24, reads)
        selection(pinned.coordinates())
        assertTrue(runCatching { selection(importArgs, "new-revision") }.exceptionOrNull() is MonthlyRescan)
        assertEquals(36, reads)
    }

    @Test
    fun expiredOrUnverifiablePreflightRevalidatesAllBodies() = runBlocking {
        val pinned = source.copy(revision = "b".repeat(40), blob = blobId(manifest.toByteArray()))
        for (expires in listOf(true, false)) {
            var reads = 0
            val buffer = MonthlyPreflight(if (expires) 0L else 120_000L)
            val bytes = "body".toByteArray()
            suspend fun selection(args: JsonObject) = loadMonthlySelection(
                "aire", pinned, args, manifest,
                read = { path, _ ->
                    reads++
                    GitHubBinaryFile(pinned.canonical(path), if (expires) blobId(bytes) else "missing", bytes)
                },
                currentRevision = { pinned.revision },
                preflight = buffer,
            )
            val scan = selection(pinned.coordinates())
            selection(JsonObject(scan.pin + ("action" to JsonPrimitive("import"))))
            assertEquals(24, reads)
        }
    }
}
