package me.rerere.rikkahub.data.ai.tools

import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

internal data class ZipDestination(val path: String, val target: String, val detail: String)

internal class LifeZipPlan(
    val files: List<NativeFile>,
    val tree: Map<String, String>,
    val fingerprint: String,
) {
    val destinations = files.map { item ->
        val desc = item.description
        ZipDestination(item.file.path, desc.target, when (desc.target) {
            UNCLASSIFIED -> "请核对格式、作者和日期，或改选类型"
            HISTORY_JSON -> item.history?.let { "信 ${it.letters.size} · 动态 ${it.posts.size} · 评论 ${it.comments.size}" }.orEmpty()
            DELAYED, LifeMigrationTargets.MAILBOX -> item.history?.letters?.singleOrNull()?.let {
                val date = java.time.Instant.ofEpochMilli(it.unlockAt).atZone(java.time.ZoneId.of("Asia/Shanghai"))
                "开启 " + date.toLocalDate() + " " + date.toLocalTime()
            }.orEmpty()
            else -> listOfNotNull(desc.series, desc.order?.let { "第 ${it} 章" }, desc.author).joinToString(" · ")
        })
    }
}

/** Local user import. No GitHub access, inference, embeddings or tool execution. */
internal fun planLifeZip(
    index: LifeZipIndex, data: Map<String, ByteArray>, assistant: Assistant, overrides: Map<String, String>,
): LifeZipPlan {
    require(data.isNotEmpty() && index.sizes.keys.containsAll(data.keys))
    val files = data.toSortedMap().map { (path, bytes) ->
        val hash = sourceSha256(bytes)
        val source = SourceInspection(index.binding, "local/${index.binding}", index.revision, path,
            hash, hash, bytes.size.toLong(), sourceKindForPath(path), parseSourceFrontmatter(bytes), bytes)
        try {
            nativeFile(source, assistant, overrides[path])
        } catch (_: Exception) {
            NativeFile(source, LifeDescription(UNCLASSIFIED))
        }
    }
    // An unselected path is still present. It must not be treated as a move or deletion.
    val tree = index.sizes.keys.associateWith { "" }.toMutableMap()
    val signature = buildString {
        append(index.revision).append('\u0000').append(assistant.id)
        for (item in files) {
            tree[item.file.path] = item.file.blobSha
            append('\u0000').append(item.file.path).append('\u0000').append(item.file.contentSha256)
            append('\u0000').append(item.description.target)
        }
    }
    return LifeZipPlan(files, tree, sourceSha256(signature.toByteArray()))
}
