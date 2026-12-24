package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import me.rerere.rikkahub.data.db.AppDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.db.dao.MemoryDAO
import me.rerere.rikkahub.data.db.entity.MemoryFileEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryFile

sealed interface MemoryWriteResult {
    /** [file] 为 null 表示文件已被删除 */
    data class Success(val file: MemoryFile?) : MemoryWriteResult

    /** 版本对不上；[current] 是最新内容，为 null 表示文件不存在 */
    data class Conflict(val current: MemoryFile?) : MemoryWriteResult

    data class Rejected(val reason: String) : MemoryWriteResult
}

/**
 * 记忆库：每个助手（或全局）一组 Markdown 文件。
 *
 * 写操作都带 ifVersion 做乐观锁：传 [NEW_FILE_VERSION] 表示新建，传版本号表示基于该版本修改，
 * 传 null 则不校验（用户在界面里直接编辑）。
 */
class MemoryRepository(
    private val memoryDAO: MemoryDAO,
    private val atomicMemoryRepository: AtomicMemoryRepository? = null,
) {
    companion object {
        const val GLOBAL_MEMORY_ID = "__global__"
        const val NEW_FILE_VERSION = "new"
    }

    // 读取、校验版本、写入必须一起完成，否则两个写入方会互相覆盖
    private val writeLock = Mutex()

    fun getFilesFlow(assistantId: String): Flow<List<MemoryFile>> =
        memoryDAO.getFilesOfAssistantFlow(assistantId).map { entities -> entities.map { it.toMemoryFile() } }

    internal fun observeLedger(library: String): Flow<MemoryFile?> =
        memoryDAO.observeFile(library, AIRE_LEDGER_LOCAL).map { it?.toMemoryFile() }

    suspend fun getFiles(assistantId: String): List<MemoryFile> =
        memoryDAO.getFilesOfAssistant(assistantId).map { it.toMemoryFile() }

    /** Automatic context excludes segments whose source or recorded version is stale. Preserve valid legacy links. */
    internal suspend fun getContextFiles(assistantId: String): List<MemoryFile> {
        val cache = mutableMapOf<String, SegmentSourceVersion?>()
        return getFiles(assistantId).filter { file ->
            if (!file.isMemorySegment) return@filter true
            val atoms = atomicMemoryRepository ?: return@filter false
            segmentVersionsMatch(me.rerere.rikkahub.data.skills.SkillFrontmatterParser.parse(file.content), allowLegacy = true) { id ->
                if (id in cache) cache[id] else atoms.segmentSourceVersion(assistantId, id).also { cache[id] = it }
            }
        }
    }

    internal suspend fun segmentPage(library: String, after: String, limit: Int) =
        memoryDAO.segmentPage(library, after, limit).map { it.toMemoryFile() }

    suspend fun getFile(assistantId: String, path: String): MemoryFile? {
        val normalized = MemoryFile.normalizePath(path) ?: return null
        return memoryDAO.getFile(assistantId, normalized)?.toMemoryFile()
    }

    /** 新建或整体覆盖 */
    suspend fun writeFile(
        assistantId: String,
        path: String,
        content: String,
        ifVersion: String? = null,
    ): MemoryWriteResult = update(assistantId, path, ifVersion, allowCreate = true) { Edit.Content(content) }

    /** 把唯一匹配的 [oldStr] 换成 [newStr]，[newStr] 为空即删除 */
    suspend fun replaceInFile(
        assistantId: String,
        path: String,
        oldStr: String,
        newStr: String,
        ifVersion: String?,
    ): MemoryWriteResult = update(assistantId, path, ifVersion) { current ->
        if (oldStr.isEmpty()) return@update Edit.Reject("old_str must not be empty.")
        val index = current.indexOf(oldStr)
        when {
            index < 0 -> Edit.Reject("old_str was not found in $path.")
            current.indexOf(oldStr, index + 1) >= 0 ->
                Edit.Reject(
                    "old_str matches more than one place in $path; include more surrounding text to make it unique."
                )

            else -> Edit.Content(current.replaceAt(index, oldStr.length, newStr))
        }
    }

    /** 在文件末尾追加一行 */
    suspend fun appendToFile(
        assistantId: String,
        path: String,
        line: String,
        ifVersion: String?,
    ): MemoryWriteResult = update(assistantId, path, ifVersion) { current ->
        val separator = if (current.isEmpty() || current.endsWith("\n")) "" else "\n"
        Edit.Content(current + separator + line.trimEnd('\n', '\r') + "\n")
    }

    suspend fun deleteFile(
        assistantId: String,
        path: String,
        ifVersion: String? = null,
    ): MemoryWriteResult = writeLock.withLock { deleteLocked(assistantId, path, ifVersion) }

    private suspend fun deleteLocked(assistantId: String, path: String, ifVersion: String?): MemoryWriteResult {
        val normalized = MemoryFile.normalizePath(path) ?: return invalidPath(path)
        val current = memoryDAO.getFile(assistantId, normalized)?.toMemoryFile()
        if (current == null || (ifVersion != null && ifVersion != current.version)) {
            return MemoryWriteResult.Conflict(current)
        }
        memoryDAO.deleteFile(assistantId, normalized)
        atomicMemoryRepository?.deleteMarkdownSource(assistantId, normalized)
        return MemoryWriteResult.Success(null)
    }

    suspend fun deleteFilesOfAssistant(assistantId: String) {
        memoryDAO.deleteFilesOfAssistant(assistantId)
        atomicMemoryRepository?.deleteAll(assistantId)
    }

    suspend fun copyFiles(fromAssistantId: String, toAssistantId: String) {
        val files = memoryDAO.getFilesOfAssistant(fromAssistantId)
        if (files.isNotEmpty()) {
            val copies = files.map { it.copy(assistantId = toAssistantId) }
            memoryDAO.upsertFiles(copies)
            copies.forEach { atomicMemoryRepository?.syncMarkdownFile(toAssistantId, it.toMemoryFile()) }
        }
        atomicMemoryRepository?.copyNonMarkdown(fromAssistantId, toAssistantId)
    }

    private sealed interface Edit {
        data class Content(val content: String) : Edit
        data class Reject(val reason: String) : Edit
    }

    private suspend fun update(
        assistantId: String,
        path: String,
        ifVersion: String?,
        allowCreate: Boolean = false,
        edit: (current: String) -> Edit,
    ): MemoryWriteResult = writeLock.withLock {
        if (MemoryFile.normalizePath(path) == AIRE_LEDGER_LOCAL) {
            return@withLock MemoryWriteResult.Rejected("长期记忆账本仅从已绑定的 GitHub 原件刷新")
        }
        updateLocked(assistantId, path, ifVersion, allowCreate, edit = edit)
    }

    /** Keep the file mutation, Markdown projection and maintenance receipt in the same transaction.
     * Acquire the repository writer lock before Room so a competing UI edit cannot invert the lock order. */
    internal suspend fun <T> editSegmentFile(
        database: AppDatabase, memoryId: String, path: String, ifVersion: String,
        content: suspend (MemoryFile?) -> String?,
        restoredTime: Long? = null,
        record: suspend (MemoryFile?, MemoryFile?) -> T,
    ): T = editSegmentFiles(database, memoryId, mapOf(path to ifVersion),
        restoredTimes = mapOf(path to restoredTime),
        content = { old -> mapOf(path to content(old[path])) },
        record = { old, next -> record(old[path], next[path]) },
    )

    internal suspend fun <T> editSegmentFiles(
        database: AppDatabase, memoryId: String, versions: Map<String, String>,
        restoredTimes: Map<String, Long?> = emptyMap(),
        content: suspend (Map<String, MemoryFile?>) -> Map<String, String?>,
        record: suspend (Map<String, MemoryFile?>, Map<String, MemoryFile?>) -> T,
    ): T = writeLock.withLock {
        database.withTransaction {
            val old = versions.keys.associateWith { getFile(memoryId, it) }
            for ((path, expected) in versions) {
                check((old[path]?.version ?: NEW_FILE_VERSION) == expected) { "Segment version conflict: $path" }
            }
            val changes = content(old)
            check(changes.keys == versions.keys)
            val next = changes.mapValues { (path, body) ->
                val version = versions.getValue(path)
                val result = if (body == null) deleteLocked(memoryId, path, version)
                    else updateLocked(memoryId, path, version, true, restoredTimes[path]) { Edit.Content(body) }
                check(result is MemoryWriteResult.Success) { (result as? MemoryWriteResult.Rejected)?.reason ?: "Segment version conflict" }
                result.file
            }
            record(old, next)
        }
    }

    private suspend fun updateLocked(
        assistantId: String, path: String, ifVersion: String?, allowCreate: Boolean,
        restoredTime: Long? = null,
        edit: (current: String) -> Edit,
    ): MemoryWriteResult {
        val normalized = MemoryFile.normalizePath(path) ?: return invalidPath(path)
        val current = memoryDAO.getFile(assistantId, normalized)?.toMemoryFile()
        val versionMatches = when (ifVersion) {
            null -> current != null || allowCreate
            NEW_FILE_VERSION -> current == null && allowCreate
            else -> current?.version == ifVersion
        }
        if (!versionMatches) return MemoryWriteResult.Conflict(current)

        val content = when (val result = edit(current?.content.orEmpty())) {
            is Edit.Reject -> return MemoryWriteResult.Rejected(result.reason)
            is Edit.Content -> result.content
        }
        // 只拦会让文件变大的超限写入：迁移来的旧记忆可能本来就超限，得允许一点点删小
        val size = content.toByteArray().size
        if (size > MemoryFile.MAX_BYTES && size > current?.content?.toByteArray()?.size ?: 0) {
            return MemoryWriteResult.Rejected(
                "$normalized would exceed the ${MemoryFile.MAX_BYTES / 1024}KB limit. " +
                    "Merge duplicates and drop outdated details instead of adding more."
            )
        }
        val entity = MemoryFileEntity(
            assistantId = assistantId,
            path = normalized,
            content = content,
            updatedAt = restoredTime ?: System.currentTimeMillis(),
        )
        memoryDAO.upsertFile(entity)
        atomicMemoryRepository?.syncMarkdownFile(assistantId, entity.toMemoryFile())
        return MemoryWriteResult.Success(entity.toMemoryFile())
    }

    private fun invalidPath(path: String) = MemoryWriteResult.Rejected(
        "Invalid path \"$path\". Use an absolute path ending in .md, e.g. /topics/food.md."
    )
}

/** 助手读写的记忆库：开启全局记忆后所有助手共用一份 */
val Assistant.memoryId: String
    get() = if (useGlobalMemory) MemoryRepository.GLOBAL_MEMORY_ID else id.toString()

private fun MemoryFileEntity.toMemoryFile() = MemoryFile(path = path, content = content, updatedAt = updatedAt)

// 删掉的是完整一行时连换行一起去掉，不留空行
private fun String.replaceAt(index: Int, length: Int, replacement: String): String {
    var start = index
    var end = index + length
    if (replacement.isEmpty()) {
        val atLineStart = start == 0 || this[start - 1] == '\n'
        val atLineEnd = end == this.length || this[end] == '\n'
        if (atLineStart && atLineEnd) {
            if (end < this.length) {
                end++
            } else if (start > 0) {
                start--
            }
        }
    }
    return substring(0, start) + replacement + substring(end)
}
