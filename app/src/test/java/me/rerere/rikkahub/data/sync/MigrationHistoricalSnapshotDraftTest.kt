package me.rerere.rikkahub.data.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.UUID
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Pure synthetic validation; no device key, provider, live database or user files. */
class MigrationHistoricalSnapshotDraftTest {
    private val generation = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
    private val record = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
    private val actor = "cccccccc-cccc-cccc-cccc-cccccccccccc"
    private fun fixed(seed: String) = UUID.nameUUIDFromBytes(seed.toByteArray()).toString() + ".snapshot"

    private class Fixture(val base: File) {
        val source = File(base, "old").apply { mkdirs() }
        val stage = File(base, "stage").apply { mkdirs() }
        val declared = mutableListOf<String>()
        val copied = mutableListOf<String>()
        fun put(path: String, payload: String, encrypted: Boolean = true): File =
            File(source, path).apply { parentFile!!.mkdirs(); writeText(if (encrypted) "SYNTHETIC:" + Base64.getEncoder().encodeToString(payload.toByteArray()) else payload) }
    }
    private fun fixture(block: suspend (Fixture) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("historical-draft-test").toFile()
        try { block(Fixture(root)) } finally { root.deleteRecursively() }
    }
    private suspend fun capture(f: Fixture) = MigrationHistoricalSnapshotDraft.captureWith(
        generation, f.source, f.stage, {},
        { f.declared += it.relativeTo(f.source).invariantSeparatorsPath },
        { a, b -> a.copyTo(b); f.copied += a.relativeTo(f.source).invariantSeparatorsPath },
        { encoded ->
            require(encoded.startsWith("SYNTHETIC:"))
            Base64.getDecoder().decode(encoded.removePrefix("SYNTHETIC:"))
        },
    )
    private data class Decoded(val domain: String, val id: String, val form: String, val facts: JsonObject)
    private fun unpack(writer: (DataOutputStream) -> Unit): Decoded {
        val bytes = ByteArrayOutputStream().also { writer(DataOutputStream(it)) }.toByteArray()
        val input = DataInputStream(ByteArrayInputStream(bytes))
        assertEquals("OLD-HISTORY-DRAFT-1", input.readUTF())
        assertEquals("NOT_ACTIVATABLE", input.readUTF())
        assertEquals(generation, input.readUTF())
        val domain = input.readUTF()
        val id = input.readUTF()
        val form = input.readUTF()
        assertTrue(input.readUTF().matches(Regex("[a-f0-9]{64}")))
        val payload = ByteArray(input.readInt()).also { input.readFully(it) }
        assertEquals(-1, input.read())
        return Decoded(domain, id, form, Json.parseToJsonElement(payload.decodeToString()).jsonObject)
    }
    private fun gzip(text: String): String = "gzip1:" + Base64.getEncoder().encodeToString(
        ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(text.toByteArray()) } }.toByteArray(),
    )

    @Test fun preservesFactsAndExactReceiptIdButNeverActiveApproval() = fixture { f ->
        val unknown = "dddddddd-dddd-dddd-dddd-dddddddddddd"
        f.put("local-vault-write-receipts-v1/$record", "$record|journal/false|$actor|1234")
        f.put("local-vault-write-receipts-v1/$unknown", "$unknown|handoff/true||0")
        f.put("vault-source-links/$record.snapshot.bak", """{"refs":["book/source","letter/source"]}""")
        f.put("grants/" + fixed("tool-grants-v1"),
            """{"keys":[{"actor":"a","project":null,"library":"lib","target":{"tool":"write","action":"edit","scope":"SECRET_ACTIVE_PROOF"},"session":"grant-session"}],"audit":["DENIED x","LATE x"]}""")
        f.put("cache-keepalive-consent-v1/$record.snapshot",
            """{"taskId":"t","window":"w","providerId":"p","model":"m","expectedAt":12345,"budgetMicros":90,"reservation":"LEASE_ACTIVE","binding":"BINDING_SECRET","enabled":true,"continuous":true,"reservedOrSpentMicros":50,"ledger":[{"at":12,"amount":50,"unknown":true}]}""")
        f.put("runtime/runtime-state.json", """{"tasks":[],"attempts":[],"tools":[]}""", false)
        f.put("galaxy-reviews/dispositions/$actor/$record.snapshot", gzip("""{"basis":"basis","retained":{"id":"user_kept"},"ledger":["id"]}"""))
        f.put("safe-settings-revisions/$actor/$record.snapshot", """{"actor":"$actor","before":{"assistant.name":"Old"},"after":{"assistant.name":"New"}}""")
        val bundle = capture(f)
        assertTrue(bundle.report.blockers.toString(), bundle.report.complete)
        assertEquals(8, bundle.report.verifiedCount)
        assertEquals(1, bundle.report.backupOnlyCount)
        assertEquals(f.declared.sorted(), f.copied.sorted())
        val records = bundle.groups(generation).map(::unpack)
        val receipts = records.filter { it.domain == "M313.device-write-receipt" }.associateBy { it.id }
        assertEquals("COMMITTED_HISTORICAL", receipts.getValue(record).facts["dispatchDisposition"]!!.jsonPrimitive.content)
        assertEquals("UNKNOWN_DO_NOT_REPLAY", receipts.getValue(unknown).facts["dispatchDisposition"]!!.jsonPrimitive.content)
        val grant = records.single { it.domain == "M320.grant-audit" }.facts
        assertFalse(grant.toString().contains("SECRET_ACTIVE_PROOF"))
        assertFalse(grant.toString().contains("grant-session"))
        assertEquals(1, grant["discardedActiveGrantCount"]!!.jsonPrimitive.int)
        assertEquals("DENIED x", grant["audit"]!!.jsonArray.first().jsonPrimitive.content)
        val warm = records.single { it.domain == "M319.cache-keepalive" }.facts
        assertFalse(warm.toString().contains("BINDING_SECRET"))
        assertFalse(warm.toString().contains("LEASE_ACTIVE"))
        assertTrue(warm["unresolvedReservation"]!!.jsonPrimitive.boolean)
        assertTrue(warm["ledger"]!!.jsonArray.first().jsonObject["unknown"]!!.jsonPrimitive.boolean)
        assertEquals("LEGACY_BAK_ONLY", records.single { it.domain == "M312.private-source-links" }.form)
        assertEquals("$actor/$record", records.single { it.domain == "M323.review-disposition" }.id)
        assertFalse(runCatching { bundle.groups(UUID.randomUUID().toString()) }.isSuccess)
    }

    @Test fun everyRegisteredHistoricalDomainHasARealOldSerializerFixture() = fixture { f ->
        val rr = "$record.snapshot"
        val review = """{"run":"run","source":"source","revision":1,"ids":[],"offset":0,"portion":16}"""
        val atom = """{"atom":{"id":"atom","memoryId":"memory","statement":"fixture","createdAt":1,"updatedAt":2},"sources":[]}"""
        val legacy = linkedMapOf(
            "vault-source-links/$rr" to """{"refs":["fixture"]}""",
            "removed-windows/$rr" to """{"conversation":{"id":"$record","assistantId":"$actor","messageNodes":[]},"favorites":[]}""",
            "removed-windows/attachments/$rr" to """{"key":"$record","owner":"$actor","window":"$record","digest":"fixture","urls":[]}""",
            "archive-rollback/$rr" to """{"owner":"$actor","conversationId":"$record","batchId":"batch","layout":[],"removed":[]}""",
            "chat-outbox-v1/$rr" to """{"window":"$record","pending":[],"receipts":[{"requestId":"request","event":"archived","at":1}]}""",
            "compression-leases-v1/$rr" to """{"id":"lease","sourceDigest":"digest","boundaryId":"boundary","runtimeTaskId":"task"}""",
            "cache-keepalive-consent-v1/$rr" to """{"taskId":"t","window":"w","providerId":"p","model":"m","expectedAt":12345,"budgetMicros":90}""",
            "grants/${fixed("tool-grants-v1")}" to """{"keys":[],"audit":["declined"]}""",
            "memory-meter/${fixed("memory-spending-v1")}" to """{"charges":[]}""",
            "atom-queue/$rr" to """{"receipts":["fact"],"confirmedResendBasis":"must-not-carry"}""",
            "galaxy-reviews/$rr" to review,
            "galaxy-reviews/origins/$rr" to """{"anchors":{"id":{"basis":"basis","original":"source"}}}""",
            "galaxy-reviews/completed/$rr" to """{"policy":"policy","stamps":{"id":"version"}}""",
            "galaxy-reviews/history-index/$rr" to """{"runs":["run"]}""",
            "galaxy-reviews/history/$actor/$rr" to review,
            "galaxy-reviews/dispositions/$actor/$rr" to """{"basis":"basis","retained":{"a":"user_kept"}}""",
            "memory-ledger-cursors/$rr" to """{"basis":"basis","through":0,"refs":["fact"]}""",
            "memory-ledger-cursors/dispatch/$rr" to """{"requestStamp":"stamp","selected":null,"attemptId":"attempt"}""",
            "official-reviews/${fixed("official-background-review-v1")}" to """{"rows":[{"id":"id","owner":"owner","task":"task","source":"src","provider":"provider","modelRecord":"mr","model":"m","configuration":"SECRET_CONFIG_HASH","access":"SECRET_ACCESS_HASH","window":"w","limit":1,"approvedUSD":1.0,"created":1,"state":"WAITING","reservedUSD":0.02}]}""",
            "fixed-local-actions/${fixed("fixed-local-actions-v1")}" to """{"plans":{}}""",
            "atom-revisions/$rr" to """{"before":$atom,"after":$atom}""",
            "galaxy-transfers/$rr" to """{"library":"l","actor":"a","source":"x","target":"y","before":[],"after":[]}""",
            "atom-merges/$rr" to """{"before":{},"after":{}}""",
            "segment-revisions/$rr" to """{"library":"l","path":"p","before":"old","afterVersion":"v"}""",
            "segment-revisions/groups/$rr" to """{"library":"l","changes":[]}""",
            "graph-edge-revisions/$rr" to """{"library":"l","actor":"a","key":"e","before":null,"after":null}""",
            "safe-settings-revisions/$actor/$rr" to """{"actor":"$actor","before":{},"after":{}}""",
            "github-binding-revisions/$actor/$rr" to """{"actor":"$actor","accountId":3,"before":[],"after":[]}""",
            "github-file-revisions/$rr" to """{"actor":"$actor","binding":"b","account":1,"repository":"r","prefix":"p","branch":"br","before":"old","after":"new"}""",
            "now-revisions/$actor/$rr" to gzip("""{"actor":"$actor","action":"edit","before":[],"after":[]}"""),
            "favorite-revisions/$actor/$rr" to """{"actor":"$actor","before":[],"after":[]}""",
            "task-revisions/$actor/$rr" to """{"actor":"$actor","action":"complete","before":[],"after":[]}""",
            "activity-policy-revisions/$actor/$rr" to """{"actor":"$actor","before":{"enabled":false},"after":{"enabled":true}}""",
            "project-revisions/$rr" to """{"actor":"$actor","conversation":"$record","before":null,"after":null}""",
            "project-revisions/batch/$rr" to """{"actor":"$actor","entries":[]}""",
            "routing-revisions/$rr" to """{"actor":"$actor","operation":"CHAT","before":null,"after":null}""",
            "workspace-text-batches/$actor/$rr" to """{"workspaceId":"$actor","before":[{"path":"file.txt","text":"old"}],"after":[]}""",
        )
        legacy.forEach { (p, value) -> f.put(p, value) }
        f.put("runtime/runtime-state.json", """{"tasks":[],"attempts":[],"tools":[]}""", false)
        f.put("local-vault-write-receipts-v1/$record", "$record|intent/false||0")
        val capture = capture(f)
        assertTrue(capture.report.toString(), capture.report.complete)
        val all = capture.groups(generation).map(::unpack)
        assertEquals(legacy.size + 2, all.size)
        assertEquals(all.size, all.map { it.domain }.distinct().size)
        assertTrue(capture.report.domainCounts.values.all { it == 1 })
        val official = all.single { it.domain == "M326.official-review" }.facts.toString()
        assertFalse(official.contains("SECRET_ACCESS_HASH"))
        assertFalse(official.contains("SECRET_CONFIG_HASH"))
        assertTrue(official.contains("0.02"))
        assertFalse(all.single { it.domain == "M322.atom-cursor-history" }.facts.toString().contains("must-not-carry"))
        assertEquals("NO_REPLAY", all.single { it.domain == "M323.review-progress" }.facts["activation"]!!.jsonPrimitive.content)
    }

    @Test fun refusesUnknownSchemaPartialAtomicFilesAndUnclassifiedStore() = fixture { f ->
        f.put("vault-source-links/$record.snapshot", """{"refs":[],"futureField":"unknown"}""")
        f.put("atom-queue/$record.snapshot.new", """{}""")
        f.put("segment-revisions/$record.snapshot", """{"library":"x","path":"p","before":null,"afterVersion":"1"}""")
        f.put("segment-revisions/$record.snapshot.bak", """{"library":"x","path":"p","before":null,"afterVersion":"0"}""")
        f.put("memory-meter/not-a-known-record.snapshot", """{}""")
        val bundle = capture(f)
        assertFalse(bundle.report.complete)
        val b = bundle.report.blockers
        assertEquals(1, b[MigrationHistoricalSnapshotDraft.Blocker.UNSUPPORTED_SCHEMA])
        assertEquals(1, b[MigrationHistoricalSnapshotDraft.Blocker.INTERRUPTED_ATOMIC_WRITE])
        assertEquals(1, b[MigrationHistoricalSnapshotDraft.Blocker.CONFLICTING_ATOMIC_FILES])
        assertEquals(1, b[MigrationHistoricalSnapshotDraft.Blocker.UNKNOWN_PATH])
        assertFalse(runCatching { bundle.groups(generation) }.isSuccess)
    }

    @Test fun refusesMalformedWrongIdTamperedStageAndOutOfScopeSettings() = fixture { f ->
        f.put("local-vault-write-receipts-v1/$record", "$actor|journal/false||0")
        f.put("safe-settings-revisions/$actor/$record.snapshot",
            """{"actor":"$actor","before":{"credential":"secret"},"after":{}}""")
        val bundle = capture(f)
        assertFalse(bundle.report.complete)
        assertEquals(2, bundle.report.blockers[MigrationHistoricalSnapshotDraft.Blocker.MALFORMED_SOURCE])
        f.source.deleteRecursively(); f.source.mkdirs()
        f.put("vault-source-links/$record.snapshot", """{"refs":["safe"]}""")
        val good = capture(f)
        assertTrue(good.report.complete)
        // Corrupt only the staged file of this capture; old source remains unchanged.
        val file = f.stage.listFiles()!!.single { it.readText().contains(Base64.getEncoder().encodeToString("""{"refs":["safe"]}""".toByteArray())) }
        file.appendText("!")
        assertFalse(runCatching { unpack(good.groups(generation).single()) }.isSuccess)
        assertTrue(f.source.resolve("vault-source-links/$record.snapshot").isFile)
    }
}
