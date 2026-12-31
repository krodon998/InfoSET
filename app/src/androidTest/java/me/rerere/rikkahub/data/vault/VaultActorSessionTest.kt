package me.rerere.rikkahub.data.vault

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.core.protectVaultToolProtocol
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.vaultActorTools
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.*
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class VaultActorSessionTest {
    private lateinit var db: AppDatabase
    private lateinit var home: DaddyHomeRepository
    private val binding = VaultBrainBinding(Uuid.random(), Uuid.random(), "fixture", "https://fixture.invalid/model")
    private val draft = "Synthetic private journal"
    private val ref = PrivateVaultRef(java.util.UUID.randomUUID())
    private val append = DaddyCapability.PRIVATE_VAULT_APPEND
    private val args = buildJsonObject { put("kind", "journal") }

    private suspend fun Tool.receiptInChat(input: JsonObject): String {
        val part = UIMessagePart.Tool("diary-call", name, input.toString(), execute(input))
        val visible = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(part)).forOrdinaryChat()
        return (visible.parts.single() as UIMessagePart.Text).text
    }

    @Before fun prepare() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        home = DaddyHomeRepository(db.daddyHomeDao())
    }

    @After fun close() {
        VaultActorSession.writing.value = null
        VaultActorSession.reading.value = null
        VaultOrganizer.current.value =
            null
        db.close()
    }

    private fun brain(
        id: VaultBrainBinding = binding,
        respond: suspend () -> String = {
            draft
        }
    ) = object : VaultBrain {
        override val binding = id
        override suspend fun run(instruction: String, input: String) = respond()
    }
    private suspend fun grant(store: suspend (String) -> Unit) {
        home.grant(append)
        home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
        VaultActorSession.writing.value = VaultActorLease(
            binding,
            Long.MAX_VALUE,
            append,
            checkNotNull(activeVaultGrants(home, append)),
            append = { _, _, text, allowed ->
                check(allowed())
                store(text)
                ref
            }
        )
    }

    @Test fun journalConsentIsActorScopedAndIndependentlyRevocable() = runBlocking {
        home.grant(append, JOURNAL_SCOPE, binding.actor.toString())
        assertNotNull(home.journalGrant(binding.actor))
        assertNull(home.journalGrant(Uuid.random()))
        assertFalse(home.hasCapability(append))
        assertFalse(home.hasCapability(DaddyCapability.PRIVATE_VAULT_READ))
        assertFalse(home.hasCapability(DaddyCapability.PRIVATE_VAULT_DELETE))
        home.revoke(append, JOURNAL_SCOPE, binding.actor.toString())
        assertNull(home.journalGrant(binding.actor))
    }

    @Test fun toolWritesOnlyInPrivateSessionAndReturnsSafeStatus() = runBlocking {
        var stored: String? = null
        var linked: PrivateVaultRef? = null
        grant { stored = it }
        val tool = vaultActorTools(home, brain(), { "synthetic context" }, { linked = it }).single {
            it.name ==
                "infoset_vault_append"
        }
        assertEquals("已写入", tool.receiptInChat(args))
        assertEquals(draft, stored)
        assertEquals(ref, linked)
        val audit = home.observeRecentAudit().first()
        assertTrue(audit.any { it.action == append.name && it.result == "SUCCEEDED" })
        assertFalse(audit.toString().contains(draft))
        assertFalse(audit.toString().contains(ref.id.toString()))
        for (other in listOf(
            binding.copy(actor = Uuid.random()),
            binding.copy(chat = Uuid.random()),
            binding.copy(endpoint = "https://other.invalid")
        )) {
            val toolForOther = vaultActorTools(home, brain(other), { error("unauthorized") }, {})
                .single { it.name == "infoset_vault_append" }
            assertEquals(
                me.rerere.ai.core.VaultWriteError.APPROVAL_REQUIRED.json(),
                (toolForOther.execute(args).single() as UIMessagePart.Text).text
            )
        }
    }

    @Test fun revocationDuringGenerationAndRegrantCannotWrite() = runBlocking {
        var writes = 0
        grant { writes++ }
        val tool = vaultActorTools(home, brain {
            home.revoke(append)
            home.grant(append)
            draft
        }, { "fixture" }, {}).single {
            it.name ==
                "infoset_vault_append"
        }
        assertEquals(
            me.rerere.ai.core.VaultWriteError.CAPABILITY_MISSING.json(),
            (tool.execute(args).single() as UIMessagePart.Text).text
        )
        assertEquals(0, writes)
        VaultActorSession.writing.value = null
        assertEquals(
            me.rerere.ai.core.VaultWriteError.APPROVAL_REQUIRED.json(),
            (tool.execute(args).single() as UIMessagePart.Text).text
        )
    }

    @Test fun askingForDiaryWithNoGrantOrPrivateModelReturnsAnHonestReceipt() = runBlocking {
        listOf(brain(), null).forEach { model ->
            val tools = vaultActorTools(home, model, { error("no context access") }, { error("no write") })
            val read = tools.single { it.name == "infoset_vault_read" }
            assertTrue("私密日记" in read.description)
            assertEquals("私密操作暂不可用", read.receiptInChat(JsonObject(emptyMap())))
        }
    }

    @Test fun executedOpaqueRefRecallIsSanitizedFromPersistedToolState() {
        val privateRef = java.util.UUID.randomUUID().toString()
        val raw = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool(
                    toolCallId = "vault-recall",
                    toolName = "infoset_vault_recall",
                    input = buildJsonObject { put("ref", privateRef) }.toString(),
                    output = listOf(UIMessagePart.Text("已阅读")),
                )
            ),
        )
        val protected = raw.protectVaultToolProtocol()
        val tool = protected.parts.single() as UIMessagePart.Tool
        assertEquals("{}", tool.input)
        assertEquals("已阅读", (tool.output.single() as UIMessagePart.Text).text)
        assertFalse(tool.toString().contains(privateRef))
    }

    @Test fun directoryWrappedVaultRecallIsAlsoSanitized() {
        val privateRef = java.util.UUID.randomUUID().toString()
        val raw = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool(
                    toolCallId = "directory-vault-recall",
                    toolName = "infoset_tool_directory",
                    input = buildJsonObject {
                        put("action", "execute")
                        put("tool_name", "infoset_vault_recall")
                        put("arguments", buildJsonObject { put("ref", privateRef) })
                    }.toString(),
                    output = listOf(UIMessagePart.Text("已阅读")),
                )
            ),
        )
        val protected = raw.protectVaultToolProtocol()
        val tool = protected.parts.single() as UIMessagePart.Tool
        assertEquals(
            "infoset_vault_recall",
            Json.parseToJsonElement(tool.input).jsonObject.getValue("tool_name").jsonPrimitive.content
        )
        assertEquals("已阅读", (tool.output.single() as UIMessagePart.Text).text)
        assertFalse(tool.toString().contains(privateRef))
        assertEquals(protected, protected.protectVaultToolProtocol())
        assertEquals("已阅读", (protected.forOrdinaryExport().parts.single() as UIMessagePart.Text).text)
    }

    @Test fun privateModelCanReadAndUseOnlySeparatelyAuthorizedRecord() = runBlocking {
        var stored: String? = null
        grant { stored = it }
        val privateInput = "synthetic protected source"
        val grant = object : VaultReadingGrant {
            override val ref = this@VaultActorSessionTest.ref
            override val expiresAt = Long.MAX_VALUE
            override suspend fun read(ref: PrivateVaultRef) = PrivateVaultEntry(ref, "v1", privateInput)
        }
        val privateBrain = object : VaultBrain {
            override val binding = this@VaultActorSessionTest.binding
            override suspend fun run(instruction: String, input: String): String {
                check(privateInput in input)
                return draft
            }
        }
        val options = buildJsonObject {
            put("kind", "intent")
            put("use_authorized_record", true)
        }
        val write = vaultActorTools(home, privateBrain, { "fixture" }, {}).single { it.name == "infoset_vault_append" }
        assertEquals(
            me.rerere.ai.core.VaultWriteError.SOURCE_NOT_AUTHORIZED.json(),
            (write.execute(options).single() as UIMessagePart.Text).text
        )
        home.grant(DaddyCapability.PRIVATE_VAULT_READ)
        VaultActorSession.reading.value = VaultActorLease(
            binding,
            Long.MAX_VALUE,
            DaddyCapability.PRIVATE_VAULT_READ,
            checkNotNull(activeVaultGrants(home, DaddyCapability.PRIVATE_VAULT_READ)),
            read = grant,
            readIsCurrent = { true }
        )
        val read = vaultActorTools(home, privateBrain, { "fixture" }, {}).first { it.name.endsWith("_read") }
        assertEquals("已阅读", read.receiptInChat(JsonObject(emptyMap())))
        assertEquals("已写入", write.receiptInChat(options))
        assertEquals(draft, stored)
    }
    private val organizeCap = DaddyCapability.PRIVATE_VAULT_ORGANIZE
    private suspend fun metadataSession(
        apply: (String, JsonObject) -> Unit,
        onRollback: (String) -> Unit = {},
    ) {
        home.grant(organizeCap)
        home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
        val grant = object : VaultMetadataGrant {
            override val ref = this@VaultActorSessionTest.ref
            override val expiresAt = Long.MAX_VALUE
            override suspend fun inspect() = buildJsonObject {
                put("version", "fixture-v1")
                put("category", "journal")
                put("title", JsonNull)
            }
            override suspend fun revise(version: String, patch: JsonObject) = apply(version, patch)
            override suspend fun rollback(version: String) = onRollback(version)
        }
        VaultOrganizer.current.value = VaultOrganization(VaultActorLease(
            binding,
            Long.MAX_VALUE,
            organizeCap,
            checkNotNull(activeVaultGrants(home, organizeCap))
        ), grant)
    }

    @Test fun organizingTouchesOnlyMetadataAndReturnsFixedStatus() = runBlocking {
        var calls = 0
        var rollbacks = 0
        metadataSession(
            apply = { version, patch ->
                assertEquals("fixture-v1", version)
                assertEquals(setOf("category"), patch.keys)
                assertEquals("fixture-category", patch.getValue("category").jsonPrimitive.content)
                calls++
            },
            onRollback = { version ->
                assertEquals("fixture-v1", version)
                rollbacks++
            },
        )
        val tool = vaultActorTools(
            home,
            brain { """{"category":"fixture-category"}""" },
            { error("ordinary context") },
            {}
        ).single {
            it.name ==
                "infoset_vault_organize"
        }
        val input = buildJsonObject { put("change", "category") }
        assertEquals("已整理", (tool.execute(input).single() as UIMessagePart.Text).text)
        assertEquals(
            "已整理",
            (tool.execute(buildJsonObject { put("change", "rollback") }).single() as UIMessagePart.Text).text,
        )
        assertEquals(1, rollbacks)
        assertEquals(
            "私密操作暂不可用",
            (tool.execute(
                JsonObject(input + ("title" to JsonPrimitive("fixture")))
            ).single() as UIMessagePart.Text).text
        )
        assertEquals(1, calls)
        val cache = ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir
        val relations = VaultSourceRelations(java.io.File(cache, "vault-fixture-${Uuid.random()}"))
        val source = "${Uuid.random()}#${Uuid.random()}"
        val links = me.rerere.rikkahub.data.ai.tools.vaultSourcesTool(
            home,
            brain { "MATCH" },
            relations,
            { "find the journal" },
            { it == source }
        )
        fun action(name: String, id: String? = null) = buildJsonObject {
            put("action", name)
            if (id != null) put("source", id)
        }
        assertEquals("已匹配获准的记录", links.receiptInChat(action("match")))
        home.grant(DaddyCapability.ARCHIVE_READ)
        assertEquals("私密操作暂不可用", links.receiptInChat(action("link", "unknown")))
        assertEquals("已关联来源", links.receiptInChat(action("link", source)))
        assertEquals("已关联来源", links.receiptInChat(action("check", source)))
        assertEquals("已解除关联", links.receiptInChat(action("unlink", source)))
        assertEquals("未关联来源", links.receiptInChat(action("sources")))
        home.revoke(organizeCap)
        assertEquals("私密操作暂不可用", links.receiptInChat(action("match")))
    }

    @Test fun organizationNeedsSeparateBodyGrantAndChecksRevocationBeforeCommit() = runBlocking {
        var calls = 0
        metadataSession(apply = { _, _ -> calls++ })
        val brain = brain {
            home.revoke(organizeCap)
            """{"title":"fixture"}"""
        }
        assertEquals("私密操作暂不可用", VaultOrganizer.organize(home, brain, VaultMetadataChange.TITLE, true))
        assertEquals("私密操作暂不可用", VaultOrganizer.organize(home, brain, VaultMetadataChange.TITLE, false))
        assertEquals(0, calls)
    }

    @Test fun androidEnvelopeDecryptsWithOaepSha256AndBoundAad() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val rsa = pair.public as RSAPublicKey
        val b64 = Base64.getUrlEncoder().withoutPadding()
        fun unsigned(n: BigInteger) = b64.encodeToString(n.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
        val key = buildJsonObject {
            put("key_version", 1)
            put("public_jwk", buildJsonObject {
                put("kty", "RSA")
                put("n", unsigned(rsa.modulus))
                put("e", unsigned(rsa.publicExponent))
            })
        }
        val env = sealVaultText("fixture", draft, key)
        fun bytes(name: String) = Base64.getUrlDecoder().decode(env.getValue(name).jsonPrimitive.content)
        val unwrap = Cipher.getInstance("RSA/ECB/OAEPPadding").apply {
            init(
                Cipher.DECRYPT_MODE,
                pair.private,
                OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)
            )
        }
        val aes = SecretKeySpec(unwrap.doFinal(bytes("encrypted_key")), "AES")
        val gcm = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, aes, GCMParameterSpec(128, bytes("iv")))
            updateAAD("fixture".toByteArray())
        }
        assertEquals(draft, gcm.doFinal(bytes("ciphertext")).decodeToString())
        assertFalse(env.toString().contains(draft))
    }

    @Test fun localJournalSurvivesReopenWithoutRemoteAndIsActorScoped() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        val other = binding.copy(actor = Uuid.random())
        try {
            for (kind in VaultRecordKind.entries) {
                val request = java.util.UUID.randomUUID()
                val target = DeviceJournal.append(app, binding, kind, request, draft) { true }
                assertEquals(target, DeviceJournal.append(app, binding, kind, request, "retry") { true })
                assertEquals(draft, DeviceJournal.reader(app, binding, target).read(target).plaintext)
                assertFalse(DeviceJournal.metadata(app, binding, target).inspect().toString().contains(draft))
                assertTrue(runCatching { DeviceJournal.reader(app, other, target).read(target) }.isFailure)
            }
            assertEquals(3, DeviceJournal.list(app, binding, 10).size)
            assertTrue(DeviceJournal.list(app, other, 10).isEmpty())
            assertTrue(runCatching {
                DeviceJournal.append(app, binding, VaultRecordKind.INTENT, java.util.UUID.randomUUID(), draft) { false }
            }.isFailure)
            assertEquals(3, DeviceJournal.list(app, binding, 10).size)
        } finally {
            java.io.File(app.noBackupFilesDir, "private-journal-v1/${binding.actor}").deleteRecursively()
        }
    }
}
