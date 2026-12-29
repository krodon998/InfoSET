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
        val (grants, _) = MigrationPreferenceFacts.project("paired-tool-access-v1",
            mapOf("safe" to false, "previousGrant" to true))
        assertEquals("\"DENIED\"", grants["safe"].toString())
        assertEquals("\"REAUTHORISE\"", grants["previousGrant"].toString())
        val (facts, rejected) = MigrationPreferenceFacts.project("unknown", mapOf("token" to "dont-export"))
        assertTrue(facts.isEmpty())
        assertEquals(1, rejected)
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
