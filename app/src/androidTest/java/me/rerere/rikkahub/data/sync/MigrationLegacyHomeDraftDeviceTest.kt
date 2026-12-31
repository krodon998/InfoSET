package me.rerere.rikkahub.data.sync

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.db.entity.MessageNodeEntity
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.repository.encodeMessageNodePayload
import me.rerere.rikkahub.data.runtime.*
import me.rerere.rikkahub.data.vault.*
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class MigrationLegacyHomeDraftDeviceTest {
    private data class Packet(val wrapped: ByteArray, val iv: ByteArray, val bytes: ByteArray)
    private data class Envelope(val header: ByteArray, val packets: List<Packet>, val signature: ByteArray, val signed: ByteArray)

    @Test(timeout = 480_000) fun oneGenerationOldDraftEncryptedReceiverFixtureRejectsWrongAuthorityAndStagedRace() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(base.cacheDir.toPath(), "home-draft-device-fixture-").toFile()
        val context = object : ContextWrapper(base) {
            private fun dir(name: String) = File(root, name).apply { mkdirs() }
            override fun getDataDir() = root
            override fun getCacheDir() = dir("cache")
            override fun getCodeCacheDir() = dir("code")
            override fun getFilesDir() = dir("files")
            override fun getNoBackupFilesDir() = dir("no-backup")
            override fun getDatabasePath(name: String): File = if (File(name).isAbsolute) File(name) else File(dir("db"), name)
            override fun getExternalFilesDirs(type: String?): Array<File> = emptyArray()
            override fun getExternalMediaDirs(): Array<File> = emptyArray()
            override fun getApplicationContext(): Context = this
        }
        BackupRecoveryKeyStore(context).save(BackupRecoveryCode.generate())
        val appScope = AppScope()
        val dataStore = PreferenceDataStoreFactory.create(scope = appScope) {
            File(context.filesDir, "synthetic-settings.preferences_pb")
        }
        val settings = SettingsStore(dataStore, appScope)
        val room = AppDatabaseFactory.create(context)
        try {
            room.openHelper.writableDatabase
            val first = settings.awaitLoaded().assistants.first()
            val second = first.copy(id = Uuid.random(), name = "synthetic-actor-two")
            settings.update { it.copy(assistants = listOf(first, second)) }
            val actors = listOf(first.id, second.id)
            val privateMarkers = listOf("PRIVATE-ACTOR-ONE-FIXTURE-181", "PRIVATE-ACTOR-TWO-FIXTURE-733")
            actors.zip(privateMarkers).forEach { (actor, marker) ->
                DeviceJournal.open(context, VaultBrainBinding(actor, Uuid.random(), "local", "device"))
                    .append(UUID.randomUUID(), "JRN", marker)
            }
            val attachment = File(context.filesDir, "upload/synthetic-attachment.txt")
            attachment.parentFile!!.mkdirs(); attachment.writeText("old-attachment-marker-51")
            val workspace = File(context.filesDir, "workspaces/synthetic-root/files/nested/fixture.txt")
            workspace.parentFile!!.mkdirs(); workspace.writeText("old-workspace-marker-32")
            val workspaceId = Uuid.random().toString()
            room.workspaceDao().upsert(WorkspaceEntity(id = workspaceId, name = "synthetic workspace",
                root = "synthetic-root", createdAt = 1, updatedAt = 2))
            room.workspaceDao().upsert(WorkspaceEntity(id = Uuid.random().toString(), name = "synthetic ssh",
                root = "synthetic-ssh-root", createdAt = 1, updatedAt = 2, type = "SSH",
                sshConfig = """{"host":"fixture.remote.host","username":"fixture-user","remoteDir":"/fixture","encryptedPassword":"OLD_DEVICE_PASSWORD_CIPHERTEXT_DO_NOT_MOVE","encryptedPrivateKey":"OLD_DEVICE_KEY_CIPHERTEXT_DO_NOT_MOVE","jumpHost":{"host":"fixture.jump.host","username":"fixture-jump","encryptedPassphrase":"OLD_JUMP_SECRET_CIPHERTEXT_DO_NOT_MOVE"}}"""))
            val existingOutput = UUID.randomUUID().toString() + ".txt"
            val absentOutput = UUID.randomUUID().toString() + ".txt"
            val fullTool = "synthetic-tool-output-marker-127-" + "x".repeat(33_000)
            val outputFile = File(context.filesDir, "tool_outputs/$existingOutput")
            outputFile.parentFile!!.mkdirs(); outputFile.writeText(fullTool)
            fun toolMarker(name: String) = buildString {
                appendLine("[Tool output truncated: ${fullTool.length} characters total]")
                appendLine("Full output saved to: /tool_outputs/$name")
                appendLine("Use shell to read: `cat /tool_outputs/$name`")
                appendLine("Use shell to search: `grep \"pattern\" /tool_outputs/$name`")
                appendLine()
                append(fullTool.take(4096))
            }
            val conv = Uuid.random().toString()
            room.conversationDao().insert(ConversationEntity(conv, first.id.toString(), "synthetic", "[]",
                1, 2, "[]", false))
            val msg = UIMessage.assistant("synthetic-tool-fixture").copy(parts = listOf(
                UIMessagePart.Tool("fixture-old-call-1", "terminal", "{}",
                    listOf(UIMessagePart.Text(toolMarker(existingOutput)))),
                UIMessagePart.Tool("fixture-old-call-2", "terminal", "{}",
                    listOf(UIMessagePart.Text(toolMarker(absentOutput)))),
            ))
            room.messageNodeDao().insert(MessageNodeEntity(Uuid.random().toString(), conv, 0,
                encodeMessageNodePayload(listOf(msg), emptyList()), 0))
            EncryptedSnapshotStore(File(context.noBackupFilesDir, "vault-source-links"),
                PrivateSourceRefs.serializer()).write(UUID.randomUUID(), PrivateSourceRefs(setOf("synthetic-source-ref")))
            val runtime = File(context.noBackupFilesDir, "runtime/runtime-state.json")
            runtime.parentFile!!.mkdirs()
            val oldTask = RuntimeTaskExecution("old-interrupted-task", ModelOperation.CHAT, "fixture-step",
                RuntimeExecutionStatus.RUNNING, ModelRoutingSnapshot(ModelOperation.CHAT, 1, 1, emptyList(), 1),
                resumeClaimId = "ACTIVE-CLAIM-DO-NOT-REPLAY", activeToolLease = "ACTIVE-LEASE-DO-NOT-REPLAY",
                createdAt = 1, updatedAt = 2, toolAutoRetryAllowed = true)
            runtime.writeText(JsonInstant.encodeToString(RuntimePersistedState(tasks = listOf(oldTask))))
            val selected = actors.map { it.toString() }.toSet()

            // The production old-only path has no actual actor consent yet:
            // never open or stage even one journal packet.
            afterSyntheticStartupIdle { MigrationLegacyHomeDraft.capture(context, room, settings, JsonInstant) }.use { unpaired ->
                assertEquals(0, unpaired.report.journalActors)
                assertEquals(2, unpaired.report.unresolvedJournalActors)
                assertFalse(unpaired.report.migrationReady)
                assertTrue(runCatching { unpaired.useDraftGroups { error("Must not emit without actor consent") } }.isFailure)
            }

            // Modify a private staged fixture after the capture proof. Source
            // files remain untouched; no receiver output may be emitted.
            afterSyntheticStartupIdle { MigrationLegacyHomeDraft.captureSyntheticForTest(context, room, settings, JsonInstant, selected) }.use { raced ->
                val stage = context.cacheDir.listFiles()!!.single { it.name.startsWith("old-home-draft-") }
                File(stage, "attachments/file-0.bin").appendText("raced")
                var emitted = false
                assertTrue(runCatching { raced.useDraftGroups { emitted = true } }.isFailure)
                assertFalse(emitted)
                assertEquals("old-attachment-marker-51", attachment.readText())
            }

            // Real source extraction + real crypto envelope, paired with a
            // synthetic receiver key (never a production package or user key).
            afterSyntheticStartupIdle { MigrationLegacyHomeDraft.captureSyntheticForTest(context, room, settings, JsonInstant, selected) }.use { captured ->
                val report = captured.report
                assertFalse(report.migrationReady)
                assertEquals(2, report.journalActors)
                assertEquals(0, report.unresolvedJournalActors)
                assertTrue(report.attachments >= 1)
                assertTrue(report.historicalRecords >= 2)
                assertTrue(report.workspaceEntries >= 2)
                assertEquals(2, report.workspaceReferences)
                assertTrue(report.blockers.any { it.startsWith("WORKSPACE/") })
                val receiver = KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair()
                val wrongReceiver = KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair()
                val signer = KeyPairGenerator.getInstance("EC").apply {
                    initialize(ECGenParameterSpec("secp256r1"))
                }.generateKeyPair()
                val binding = MigrationMailSealCodec.Binding("fixture.old", "fixture.new", ByteArray(32) { 9 },
                    MigrationMailSealCodec.digest(receiver.public.encoded), MigrationMailSealCodec.digest(signer.public.encoded))
                val out = File(context.cacheDir, "synthetic-home-receiver.sealed")
                val receipt = captured.useDraftGroups { groups ->
                    MigrationMailSealCodec.write(out, binding, receiver.public, signer, groups)
                }
                assertTrue(out.isFile)
                val encrypted = out.readBytes()
                val text = encrypted.toString(Charsets.ISO_8859_1)
                for (marker in privateMarkers + listOf("old-attachment-marker-51", "old-workspace-marker-32",
                    "synthetic-source-ref", "old-interrupted-task", "ACTIVE-LEASE-DO-NOT-REPLAY")) {
                    assertFalse(text.contains(marker))
                }
                val envelope = parse(encrypted, receipt.groups)
                assertArrayEquals(MigrationMailSealCodec.header(binding, receipt.groups), envelope.header)
                assertTrue(Signature.getInstance("SHA256withECDSA").run {
                    initVerify(signer.public); update(envelope.signed); verify(envelope.signature)
                })
                assertTrue(runCatching { decrypt(envelope, 0, wrongReceiver) }.isFailure)
                val actorKeys = mutableMapOf<String, CharArray>()
                val journalBytes = mutableMapOf<String, ByteArrayOutputStream>()
                val formats = mutableSetOf<String>()
                val actualAttachmentBytes = mutableListOf<String>()
                var runtimeVerified = false
                var sshReauthVerified = false
                for (i in envelope.packets.indices) {
                    val clear = decrypt(envelope, i, receiver)
                    try {
                        val input = DataInputStream(clear.inputStream())
                        val format = input.readUTF(); formats += format
                        when (format) {
                            MigrationLegacyHomeDraft.FORMAT -> {
                                assertEquals("NOT_ACTIVATABLE", input.readUTF()); assertEquals(report.generation, input.readUTF())
                                val body = Json.parseToJsonElement(ByteArray(input.readInt()).also(input::readFully).decodeToString()).jsonObject
                                assertFalse(body.getValue("migrationReady").jsonPrimitive.boolean)
                                assertEquals(70, body.getValue("roomRows").jsonObject.size)
                                assertEquals(receipt.groups, body.getValue("groups").jsonPrimitive.int)
                            }
                            MigrationLegacyHomeDraft.JOURNAL_KEY_FORMAT -> {
                                assertEquals("HOLD_KEY_UNTIL_ACTOR_AUTHORISED", input.readUTF())
                                assertEquals(report.generation, input.readUTF())
                                val actorId = input.readUTF()
                                actorKeys[actorId] = CharArray(input.readInt()) { input.readUnsignedByte().toChar() }
                            }
                            MigrationLegacyHomeDraft.JOURNAL_FORMAT -> {
                                assertEquals("NOT_ACTIVATABLE", input.readUTF()); assertEquals(report.generation, input.readUTF())
                                val actorId = input.readUTF(); assertEquals(1, input.readInt()); input.readUTF()
                                val total = input.readLong(); val offset = input.readLong(); val size = input.readLong()
                                val actorOut = journalBytes.getOrPut(actorId) { ByteArrayOutputStream() }
                                assertEquals(actorOut.size().toLong(), offset)
                                actorOut.write(ByteArray(size.toInt()).also(input::readFully)); assertTrue(actorOut.size() <= total)
                            }
                            MigrationHistoricalSnapshotDraft.FORMAT -> {
                                assertEquals("NOT_ACTIVATABLE", input.readUTF()); assertEquals(report.generation, input.readUTF())
                                val domain = input.readUTF(); input.readUTF(); input.readUTF(); input.readUTF()
                                val facts = ByteArray(input.readInt()).also(input::readFully).decodeToString()
                                if (domain == "M318.runtime-facts") {
                                    assertTrue(facts.contains("old-interrupted-task"))
                                    assertTrue(facts.contains("NO_REPLAY"))
                                    assertFalse(facts.contains("ACTIVE-CLAIM-DO-NOT-REPLAY"))
                                    assertFalse(facts.contains("ACTIVE-LEASE-DO-NOT-REPLAY"))
                                    runtimeVerified = true
                                }
                            }
                            MigrationLegacyHomeDraft.METADATA_FORMAT -> {
                                assertEquals("NOT_ACTIVATABLE", input.readUTF()); assertEquals(report.generation, input.readUTF())
                            }
                            MigrationLegacyRowDraft.FORMAT -> {
                                assertEquals(report.generation, input.readUTF())
                                input.readInt()
                                val table = input.readUTF()
                                assertTrue(input.readUTF() in setOf("HISTORICAL_NO_REPLAY", "SOURCE_FACT_NOT_ACTIVATABLE"))
                                if (table == "workspaces") {
                                    val stored = clear.decodeToString()
                                    assertTrue(stored.contains("fixture.remote.host"))
                                    assertTrue(stored.contains("fixture.jump.host"))
                                    assertTrue(stored.contains("REAUTH_REQUIRED"))
                                    assertFalse(stored.contains("OLD_DEVICE_PASSWORD_CIPHERTEXT_DO_NOT_MOVE"))
                                    assertFalse(stored.contains("OLD_DEVICE_KEY_CIPHERTEXT_DO_NOT_MOVE"))
                                    assertFalse(stored.contains("OLD_JUMP_SECRET_CIPHERTEXT_DO_NOT_MOVE"))
                                    sshReauthVerified = true
                                }
                            }
                            MigrationWorkspaceDraft.FORMAT -> assertEquals(report.generation, input.readUTF())
                            MigrationLegacyFileDraft.FORMAT -> {
                                assertEquals(report.generation, input.readUTF())
                                input.readUTF(); input.skipBytes(input.readInt()); input.readUTF()
                                input.readLong(); input.readLong(); val size = input.readLong()
                                actualAttachmentBytes += ByteArray(size.toInt()).also(input::readFully).decodeToString()
                            }
                            else -> error("Unexpected draft group")
                        }
                    } finally { clear.fill(0) }
                }
                assertTrue(runtimeVerified)
                assertTrue(sshReauthVerified)
                assertTrue(formats.containsAll(setOf(MigrationLegacyHomeDraft.FORMAT, MigrationLegacyHomeDraft.JOURNAL_FORMAT,
                    MigrationLegacyHomeDraft.JOURNAL_KEY_FORMAT, MigrationLegacyHomeDraft.METADATA_FORMAT,
                    MigrationHistoricalSnapshotDraft.FORMAT, MigrationLegacyFileDraft.FORMAT,
                    MigrationWorkspaceDraft.FORMAT, MigrationLegacyRowDraft.FORMAT)))
                assertTrue(actualAttachmentBytes.any { it == "old-attachment-marker-51" })
                assertTrue(actualAttachmentBytes.any { it == "old-workspace-marker-32" })
                assertTrue(actualAttachmentBytes.any { it == fullTool })
                assertEquals(selected, actorKeys.keys)
                assertFalse(actorKeys.getValue(first.id.toString()).contentEquals(actorKeys.getValue(second.id.toString())))
                val target = LocalJournal(File(root, "receiver-journal"),
                    KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
                val id = first.id.toString()
                val packet = journalBytes.getValue(id).toByteArray()
                val key = actorKeys.getValue(id)
                assertTrue(runCatching { JournalPack.restore(target, key, packet.inputStream(),
                    expectedActor = second.id.toString(), expectedGeneration = report.generation, requireBound = true) }.isFailure)
                assertTrue(runCatching { JournalPack.restore(target, key, packet.inputStream(),
                    expectedActor = id, expectedGeneration = UUID.randomUUID().toString(), requireBound = true) }.isFailure)
                assertTrue(runCatching { JournalPack.restore(target, actorKeys.getValue(second.id.toString()), packet.inputStream(),
                    expectedActor = id, expectedGeneration = report.generation, requireBound = true) }.isFailure)
                assertTrue(target.ids(10).isEmpty())
                assertEquals(1, JournalPack.restore(target, key, packet.inputStream(), expectedActor = id,
                    expectedGeneration = report.generation, requireBound = true))
                assertTrue(target.load(target.ids(1).single()).toString().contains(privateMarkers[0]))
                actorKeys.values.forEach { it.fill('\u0000') }
                out.delete()
            }
            assertTrue(runtime.readText().contains("ACTIVE-LEASE-DO-NOT-REPLAY")) // Old state was not mutated or resumed.
            assertTrue(outputFile.isFile)
        } finally { appScope.cancel(); room.close(); root.deleteRecursively() }
    }

    private fun parse(bytes: ByteArray, count: Int): Envelope {
        val backing = ByteArrayInputStream(bytes)
        return DataInputStream(backing).use { input ->
            val header = ByteArray(input.readInt().also { require(it in 1..1024) }).also(input::readFully)
            val packets = List(count) {
                val wrapped = ByteArray(input.readInt().also { require(it in 384..512) }).also(input::readFully)
                val iv = ByteArray(12).also(input::readFully)
                val length = input.readLong().also { require(it in 16..2 * 1024 * 1024L) }
                Packet(wrapped, iv, ByteArray(length.toInt()).also(input::readFully))
            }
            val signed = bytes.copyOfRange(0, bytes.size - backing.available())
            val signature = ByteArray(input.readInt().also { require(it in 1..256) }).also(input::readFully)
            require(input.read() == -1)
            Envelope(header, packets, signature, signed)
        }
    }

    private fun decrypt(env: Envelope, index: Int, recipient: KeyPair): ByteArray {
        val packet = env.packets[index]
        val wrap = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").apply {
            init(Cipher.DECRYPT_MODE, recipient.private, MigrationMailSealCodec.oaep)
        }
        val key = wrap.doFinal(packet.wrapped)
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, packet.iv))
                updateAAD(MigrationMailSealCodec.groupAad(env.header, index, packet.wrapped, packet.iv))
                doFinal(packet.bytes)
            }
        } finally { key.fill(0) }
    }
}
