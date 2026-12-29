package me.rerere.rikkahub.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

class MigrationPreparationProtocolTest {
    @Test fun partReceiptsExactlyDescribeStreamedBytes() {
        val source = ByteArray(257_399) { (it % 253).toByte() }
        val output = ByteArrayOutputStream()
        val generation = UUID.randomUUID().toString()
        MigrationPartWriter(output).use { writer ->
            assertTrue(runCatching { writer.part("../escape", source.inputStream()) }.isFailure)
            writer.part("journals/actor-0", source.inputStream(), true)
            writer.finish { receipts ->
                Json.encodeToString(MigrationPreparationManifest(generation = generation,
                    capturedAt = 1, databaseSchema = 64, inventory = emptyList(),
                    parts = receipts, blockers = listOf("NO_NATIVE_RESTORE"))).toByteArray()
            }
        }
        ZipInputStream(output.toByteArray().inputStream()).use { zip ->
            assertEquals("parts/000000.bin", zip.nextEntry.name)
            val read = zip.readBytes()
            assertArrayEquals(source, read)
            assertEquals(MigrationPreparationManifest.ENTRY, zip.nextEntry.name)
            val manifest = Json.decodeFromString<MigrationPreparationManifest>(zip.readBytes().decodeToString())
            assertEquals(generation, manifest.generation)
            assertFalse(manifest.migrationReady)
            assertEquals(source.size.toLong(), manifest.parts.single().bytes)
            assertTrue(manifest.parts.single().opaque)
            assertEquals(MessageDigest.getInstance("SHA-256").digest(source).joinToString("") { "%02x".format(it) },
                manifest.parts.single().sha256)
            assertNull(zip.nextEntry)
            assertTrue(runCatching { manifest.copy(migrationReady = true) }.isFailure)
            assertTrue(runCatching { manifest.copy(blockers = emptyList()) }.isFailure)
            assertTrue(runCatching { manifest.copy(parts = listOf(manifest.parts.single().copy(entry = "../bad"))) }.isFailure)
        }
    }

    @Test fun historicalPreferencesDoNotGrantAuthorityAndPreserveTrash() {
        val (trash, failures) = MigrationPreferenceFacts.project("mail_local_trash",
            mapOf("ids" to setOf("old-letter"), "purged" to setOf("old-purged"), "unexpected" to "secret"))
        assertEquals(1, failures)
        assertTrue(trash.toString().contains("old-letter"))
        assertTrue(trash.toString().contains("old-purged"))
        assertFalse(trash.toString().contains("secret"))
        val denied = UUID.randomUUID().toString()
        val granted = UUID.randomUUID().toString()
        val (grants, invalid) = MigrationPreferenceFacts.project("paired-tool-access-v1",
            mapOf(denied to false, granted to true, "initialPartner" to granted, "unclassified-secret" to true))
        assertEquals(1, invalid)
        assertEquals("\"DENIED\"", grants[denied].toString())
        assertEquals("\"REAUTHORISE\"", grants[granted].toString())
        assertTrue(grants["initialPartner"].toString().contains("HISTORICAL_ONLY_NO_DEFAULT_GRANT"))
        val (facts, rejected) = MigrationPreferenceFacts.project("unknown", mapOf("token" to "dont-export"))
        assertTrue(facts.isEmpty())
        assertEquals(1, rejected)
    }

    @Test fun preferenceSchemaPreservesTypedHistoricalFactsWithoutImplicitGrants() {
        val actor = UUID.randomUUID().toString()
        val rotated = UUID.randomUUID().toString()
        val (intent, rejectedIntent) = MigrationPreferenceFacts.project("intent-model-v1", mapOf(
            actor to "$rotated:never-export-pin", "not-a-model-actor" to "off"))
        assertEquals(1, rejectedIntent)
        assertEquals("\"REAUTHORISE\"", intent[actor].toString())
        assertFalse(intent.toString().contains("never-export-pin"))
        val (dream, rejectedDream) = MigrationPreferenceFacts.project("memory-dream-choices", mapOf(
            actor to true, "op/$actor/merge" to true, "until/$actor/merge" to Long.MAX_VALUE,
            "op/$actor/retire" to false, "op/$actor/not-an-operation" to true))
        assertEquals(1, rejectedDream)
        assertTrue(dream[actor].toString().contains("DENIED"))
        assertTrue(dream["op/$actor/merge"].toString().contains("REAUTHORISE"))
        assertTrue(dream["op/$actor/retire"].toString().contains("DENIED"))
        assertTrue(dream["until/$actor/merge"].toString().contains(Long.MAX_VALUE.toString()))
        val (schedule, rejectedSchedule) = MigrationPreferenceFacts.project("night-dream-schedule-v1", mapOf(
            "$actor/start-minute" to 1310, "$actor/end-minute" to 360, "$actor/finished" to "2026-12-27",
            "$actor/invalid" to "arbitrary-secret"))
        assertEquals(1, rejectedSchedule)
        assertEquals(3, schedule.size)
        val (wake, rejectedWake) = MigrationPreferenceFacts.project("autonomous-wake-opportunities-v1", mapOf(
            "$actor/day" to "2026-12-28", "$actor/count" to 2,
            "$actor/count/2026-12-27" to 1, "$actor/night/2026-12-27" to "SHARED",
            "$actor/night/2026-12-28" to "arbitrary-secret"))
        assertEquals(1, rejectedWake)
        assertEquals(4, wake.size)
        val (scope, rejectedScope) = MigrationPreferenceFacts.project("rikkahub.preferences", mapOf(
            "infoset.primaryConversationIdV2.$actor" to UUID.randomUUID().toString(),
            "reading.effect.book-reference" to "11", "reading.unclassified" to "arbitrary-secret"))
        assertEquals(1, rejectedScope)
        assertEquals(2, scope.size)
    }

    @Test fun providerAndLockAuthorityAreNotPortable() {
        val fixture = Json.parseToJsonElement("""{"providers":[{"apiKey":"marker-api-key","name":"demo"}],"vaultModelPin":"marker-pin","webServerAccessPassword":"marker-web","infoOsSettings":{"passcodeSalt":"marker-salt","passcodeHash":"marker-hash","fingerprintEnabled":true}}""").jsonObject
        val result = MigrationPreparationCollector.migrationSettings(fixture).toString()
        for (marker in listOf("marker-api-key", "marker-pin", "marker-web", "marker-salt", "marker-hash", "fingerprintEnabled")) {
            assertFalse(result, result.contains(marker))
        }
        assertTrue(result.contains("demo"))
    }
}
