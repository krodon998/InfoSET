package com.infoset.home

import com.infoset.home.core.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID

/**
 * Actual native service journey using wholly invented data. No old store, fixtures
 * from the owner, external source, or legacy converter is involved. Every local
 * instance has a different set of native encryption keys; recovery material is
 * separate from all three local instances. No keys leave process memory.
 */
internal object FoundationJourney {
    fun run(root: File, progress: (String) -> Unit) {
        val crypto = JcaHomeCrypto
        val realms = listOf("mail-aire", "shared", "user-private", "aire-private")
        val allocatedKeys = mutableListOf<ByteArray>()
        val allocatedSecrets = mutableListOf<HomeSecrets>()
        fun key() = crypto.randomKey().also { allocatedKeys += it }
        fun secrets() = HomeSecrets(key(), realms.associateWith { key() }).also { allocatedSecrets += it }
        fun data(vararg pairs: Pair<String, String?>) = JsonObject(
            pairs.associate { (k, v) -> k to (v?.let(::JsonPrimitive) ?: JsonNull) }
        )
        fun record(realm: String, domain: String, key: HomeKey, revision: String, seq: Long,
                   op: HomeOp, fields: JsonObject) = HomeRecord(
            realm = realm, domain = domain, type = key.kind, key = key,
            revision = revision, seq = seq, op = op, data = fields
        )
        val home = UUID.randomUUID().toString()
        val lineage = UUID.randomUUID().toString()
        val letter = HomeKey("house", "Letter", "letter-one")
        val document = HomeKey("house", "Document", "reading-one")
        val mark = HomeKey("house", "Mark", "mark-one")
        val evidence = HomeKey("house", "Evidence", "removed-evidence")
        val privateEvidence = HomeKey("house", "Evidence", "private-evidence")
        val model1 = HomeKey("provider-one", "ProviderCatalog", "same-id")
        val model2 = HomeKey("provider-two", "ProviderCatalog", "same-id")
        val unknown = HomeKey("house", "UsageFact", "charge-unknown")
        val zero = HomeKey("house", "UsageFact", "charge-zero")
        val task = HomeKey("house", "FrozenHistory", "old-task")
        val grant = HomeKey("house", "GrantDecision", "grant-one")
        val grantFields = data("owner" to "user", "viewer" to "aire", "targetScope" to document.scope,
            "targetKind" to document.kind, "targetId" to document.id, "expiresAtMs" to null)
        val initial = HomeSnapshot(
            homeId = home, lineage = lineage, generation = 1, parent = null, authorityEpoch = 1,
            sequence = 12, utcMs = 1000, zone = "UTC", records = listOf(
                record("mail-aire", "MAIL", letter, "letter-r1", 1, HomeOp.LIVE,
                    data("sender" to "user", "recipient" to "aire", "unlockAtMs" to "2000", "openedAtMs" to null,
                        "body" to "合成密信")),
                record("shared", "DOC", document, "book-r1", 2, HomeOp.HISTORY,
                    data("owner" to "user", "parentRevision" to null, "body" to "第一修订\r\n组合 e\u0301")),
                record("shared", "DOC", document, "book-r2", 3, HomeOp.LIVE,
                    data("owner" to "user", "parentRevision" to "book-r1", "body" to "第二修订")),
                record("shared", "READ", mark, "mark-r1", 4, HomeOp.LIVE,
                    data("owner" to "user", "documentScope" to document.scope, "documentId" to document.id,
                        "documentRevision" to "book-r1", "unit" to "utf16", "start" to "0", "end" to "4", "anchor" to "第一修订")),
                record("user-private", "MEM", evidence, "evidence-r1", 5, HomeOp.LIVE,
                    data("owner" to "user", "body" to "待删除的模拟证据")),
                record("aire-private", "MEM", privateEvidence, "private-r1", 6, HomeOp.LIVE,
                    data("owner" to "aire", "body" to "独立主体的模拟证据")),
                record("user-private", "MODEL", model1, "model1-r1", 7, HomeOp.LIVE,
                    data("owner" to "user", "providerId" to model1.scope, "modelId" to model1.id, "name" to "同名模型")),
                record("user-private", "MODEL", model2, "model2-r1", 8, HomeOp.LIVE,
                    data("owner" to "user", "providerId" to model2.scope, "modelId" to model2.id, "name" to "同名模型")),
                record("user-private", "COST", unknown, "unknown-r1", 9, HomeOp.LIVE,
                    data("owner" to "user", "amount" to null, "currency" to "CNY")),
                record("user-private", "COST", zero, "zero-r1", 10, HomeOp.LIVE,
                    data("owner" to "user", "amount" to "0", "currency" to "CNY")),
                record("user-private", "RUN", task, "task-r1", 11, HomeOp.HISTORY,
                    JsonObject(data("owner" to "user", "state" to "INTERRUPTED") + ("historyOnly" to JsonPrimitive(true)))),
                record("shared", "IAM", grant, "grant-r1", 12, HomeOp.LIVE, grantFields)
            )
        )
        try {
            val recovery = secrets()
            val a = NativeHomeStore(File(root, "A"), crypto, secrets())
            val b = NativeHomeStore(File(root, "B"), crypto, secrets())
            val c = NativeHomeStore(File(root, "C"), crypto, secrets())
            check(a.readSnapshot() == null && b.readSnapshot() == null && c.readSnapshot() == null)
            progress("空白 A：原生写入与密信权限核对")
            val rootA = a.commit(initial, null)
            check(a.readRecord("aire", letter, null, 1000) == null)
            check(a.openLetter("aire", letter, 1999, rootA) == null)
            check(a.readRecord("secretary", letter, null, 3000) == null)
            check(a.readRecord("aire", document, "book-r1", 1000)?.data?.get("body") == JsonPrimitive("第一修订\r\n组合 e\u0301"))
            check(a.readRecord("user", privateEvidence, null, 1000) == null)
            check(a.readRecord("aire", privateEvidence, null, 1000) != null)
            progress("A：原生 FULL 备份、校验和恢复至 B")
            val archiveA = File(root, "first.zip")
            progress("A：发布已核对的原生 FULL 文件")
            val firstReceipt = HomeArchive.write(checkNotNull(a.readSnapshot()), HomeProfile.FULL, recovery, archiveA, crypto)
            progress("A：验证重复目标拒绝覆盖")
            check(runCatching { HomeArchive.write(checkNotNull(a.readSnapshot()), HomeProfile.FULL, recovery, archiveA, crypto) }.isFailure)
            check(HomeArchive.read(archiveA, recovery, crypto).receipt == firstReceipt)
            progress("A：验证错误恢复密钥")
            val wrongRecovery = secrets()
            check(runCatching { HomeArchive.read(archiveA, wrongRecovery, crypto) }.isFailure)
            check(b.readSnapshot() == null)
            progress("B：读取并验证第一份原生包")
            val readA = HomeArchive.read(archiveA, recovery, crypto).snapshot
            progress("B：发布已验证活动代")
            check(b.restore(readA, null) == rootA)
            check(HomeCodec.logicalRoot(checkNotNull(b.readSnapshot())) == rootA)
            check(b.readRecord("aire", letter, null, 3000) == null)
            check(b.openLetter("aire", letter, 3000, rootA)?.data?.get("body") == JsonPrimitive("合成密信"))
            val opened = checkNotNull(b.readSnapshot())
            val openedRoot = HomeCodec.logicalRoot(opened)
            progress("B：第三修订、撤权和删除证据")
            val next = opened.copy(
                generation = opened.generation + 1, parent = openedRoot, authorityEpoch = opened.authorityEpoch + 1,
                sequence = opened.sequence + 3, utcMs = 3001,
                records = opened.records.filter { it.key != evidence }.map {
                    if ((it.key == document && it.revision == "book-r2") || it.key == grant) it.copy(op = HomeOp.HISTORY) else it
                } + listOf(
                    record("shared", "DOC", document, "book-r3", opened.sequence + 1, HomeOp.LIVE,
                        data("owner" to "user", "parentRevision" to "book-r2", "body" to "第三修订")),
                    record("user-private", "MEM", evidence, "evidence-purged", opened.sequence + 2,
                        HomeOp.PURGED, data("reason" to "synthetic purge")),
                    record("shared", "IAM", grant, "grant-revoked", opened.sequence + 3, HomeOp.REVOKED, grantFields)
                )
            )
            val rootB = b.commit(next, openedRoot)
            progress("B：再次原生 FULL 备份，恢复至干净 C")
            val archiveB = File(root, "second.zip")
            progress("B：发布第二份原生 FULL 文件")
            HomeArchive.write(checkNotNull(b.readSnapshot()), HomeProfile.FULL, recovery, archiveB, crypto)
            progress("C：读取并验证第二份原生包")
            val readB = HomeArchive.read(archiveB, recovery, crypto).snapshot
            progress("C：发布已验证活动代")
            check(c.restore(readB, null) == rootB)
            check(HomeCodec.logicalRoot(checkNotNull(c.readSnapshot())) == rootB)
            check(c.readRecord("user", document, "book-r1", 3001)?.data?.get("body") == JsonPrimitive("第一修订\r\n组合 e\u0301"))
            check(c.readRecord("user", mark, null, 3001)?.data?.get("documentRevision") == JsonPrimitive("book-r1"))
            check(c.readRecord("user", document, null, 3001)?.data?.get("body") == JsonPrimitive("第三修订"))
            check(c.readRecord("aire", document, null, 3001) == null)
            check(c.readRecord("user", evidence, null, 3001) == null)
            check(checkNotNull(c.readSnapshot()).records.single { it.key == evidence }.op == HomeOp.PURGED)
            check(c.readRecord("aire", letter, null, 3001)?.data?.get("body") == JsonPrimitive("合成密信"))
            check(c.readRecord("secretary", letter, null, 3001) == null)
            check(c.readRecord("user", privateEvidence, null, 3001) == null)
            check(c.readRecord("user", model1, null, 3001)?.data?.get("name") == JsonPrimitive("同名模型"))
            check(c.readRecord("user", model2, null, 3001)?.data?.get("providerId") == JsonPrimitive("provider-two"))
            check(c.readRecord("user", unknown, null, 3001)?.data?.get("amount") == JsonNull)
            check(c.readRecord("user", zero, null, 3001)?.data?.get("amount") == JsonPrimitive("0"))
            check(c.readRecord("user", task, null, 3001)?.data?.get("historyOnly") == JsonPrimitive(true))
            progress("全部断言完成")
        } finally {
            allocatedSecrets.forEach(HomeSecrets::close)
            allocatedKeys.forEach { it.fill(0) }
        }
    }
}
