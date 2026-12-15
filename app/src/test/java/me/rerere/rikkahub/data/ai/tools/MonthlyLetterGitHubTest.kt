package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.GitHubBinaryFile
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
}
