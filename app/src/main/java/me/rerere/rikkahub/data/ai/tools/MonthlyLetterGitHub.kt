package me.rerere.rikkahub.data.ai.tools

import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.gifts.MonthlyLifeLettersArchiveParser
import me.rerere.rikkahub.data.repository.GitHubBinaryFile

/** Public coordinates of the manifest. Body paths and private letter fields never enter tool output. */
internal data class MonthlyManifestSource(
    val bindingId: String,
    val repository: String,
    val branch: String,
    val revision: String,
    val path: String,
    val blob: String,
    val prefix: String?,
    val accountId: Long,
) {
    fun coordinates() = buildJsonObject {
        put("bindingId", bindingId)
        put("repository", repository)
        put("branch", branch)
        put("revision", revision)
        put("path", path)
        put("blob", blob)
    }

    fun canonical(relative: String) = listOfNotNull(prefix?.trim('/')?.takeIf { it.isNotEmpty() }, relative)
        .joinToString("/")

    fun matches(args: JsonObject, importing: Boolean): Boolean = coordinates().all { (key, value) ->
        if (key in args) args[key] == value else !importing
    }
}

internal data class MonthlySelection(val rows: List<MailboxLetterEntity>, val pin: JsonObject)

internal class MonthlyRescan : IllegalStateException("来源版本或内容已变化，请重新扫描信件清单")

/** The digest covers the actor, controlled repository root, all coordinates and all twelve bodies.
 * The source remains immutable during each read. Check the live branch again before committing. */
internal suspend fun loadMonthlySelection(
    actor: String,
    source: MonthlyManifestSource,
    args: JsonObject,
    manifestText: String,
    read: suspend (path: String, revision: String) -> GitHubBinaryFile,
    currentRevision: suspend () -> String,
): MonthlySelection {
    val importing = args["action"] == JsonPrimitive("import")
    if (!source.matches(args, importing) || currentRevision() != source.revision) throw MonthlyRescan()
    val rows = MonthlyLifeLettersArchiveParser.parseManifest(source.path, manifestText) { path ->
        val file = read(path, source.revision)
        if (file.path != source.canonical(path)) throw MonthlyRescan()
        file.bytes
    }
    require(rows.size == 12 && rows.all { it.openedAt == null && it.source == "monthly_life_letters" })
    val digest = MessageDigest.getInstance("SHA-256")
    fun include(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update("${bytes.size}:".toByteArray(Charsets.US_ASCII))
        digest.update(bytes)
    }
    include(actor)
    include(source.accountId.toString())
    include(source.prefix.orEmpty())
    include(source.coordinates().toString())
    include(manifestText)
    for (row in rows) {
        include(row.id)
        include(row.unlockAt.toString())
        include(row.body)
    }
    val hash = digest.digest().joinToString("") { "%02x".format(it) }
    if ((importing || "scanHash" in args) && args["scanHash"] != JsonPrimitive(hash)) throw MonthlyRescan()
    if (currentRevision() != source.revision) throw MonthlyRescan()
    return MonthlySelection(rows, JsonObject(source.coordinates() + ("scanHash" to JsonPrimitive(hash))))
}

internal fun monthlyScanResult(selection: MonthlySelection, existing: Int): JsonObject = buildJsonObject {
    selection.pin.forEach { (key, value) -> put(key, value) }
    put("status", "validated")
    put("total", selection.rows.size)
    put("wouldInsert", selection.rows.size - existing)
    put("existing", existing)
    put("failed", 0)
    put("operationId", JsonNull)
    put("rollbackAvailable", false)
    put("unlockAt", JsonArray(selection.rows.map { JsonPrimitive(it.unlockAt) }))
}

/** Never propagate a JSON decode excerpt, a letter filename, or a raw exception to the model. */
internal suspend fun safeMonthlyRead(block: suspend () -> JsonObject): JsonObject = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    monthlyFailure(failure)
}

internal fun monthlyFailure(failure: Exception) = buildJsonObject {
    put("status", if (failure is MonthlyRescan) "rescan_required" else "validation_failed")
    put("error", if (failure is MonthlyRescan) "来源指纹已变化或不完整，请重新扫描信件清单" else "整批校验未通过，请检查清单、来源文件和读取权限后重新扫描")
    put("total", 12)
    put("inserted", 0)
    put("failed", 12)
    put("operationId", JsonNull)
    put("rollbackAvailable", false)
}
