package me.rerere.rikkahub.data.ai.tools

import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

internal data class ZipDestination(val path: String, val target: String, val detail: String, val warning: String? = null)

internal class LifeZipPlan(
    val files: List<NativeFile>,
    val tree: Map<String, String>,
    val fingerprint: String,
    warnings: Map<String, String>,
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
        }, warnings[item.file.path])
    }
}

/** Local user import. No GitHub access, inference, embeddings or tool execution. */
internal fun planLifeZip(
    index: LifeZipIndex, data: Map<String, ByteArray>, assistant: Assistant, overrides: Map<String, String>,
    previous: List<me.rerere.rikkahub.data.db.entity.SourceObjectEntity> = emptyList(),
    overlap: ZipOverlap? = null,
    manifests: Map<String, ByteArray> = emptyMap(),
): LifeZipPlan {
    require(data.isNotEmpty() && index.sizes.keys.containsAll(data.keys))
    val warnings = mutableMapOf<String, String>()
    val byHash = previous.groupBy { it.contentSha256 }
    val byPath = previous.groupBy { it.currentPath }
    val files = data.toSortedMap().map { (path, bytes) ->
        val hash = sourceSha256(bytes)
        val atPath = byPath[path].orEmpty()
        val exact = atPath.singleOrNull { it.contentSha256 == hash }
            ?: byHash[hash]?.singleOrNull()?.takeIf { old ->
                old.currentPath !in index.sizes && atPath.none { it.sourceBindingId == old.sourceBindingId }
            }
        val changed = atPath.isNotEmpty() && exact == null
        val matches = overlap?.matches(path).orEmpty()
        val warning = when {
            changed -> "同路径内容已变，保留旧版并另存"
            exact != null && exact.currentPath != path -> "原文一致，更新来源位置"
            exact != null -> "原文已存在"
            matches.isNotEmpty() -> "正文有重叠，按新文件保留"
            overlap?.limited == true -> "部分内容超出比对范围"
            else -> null
        }
        if (warning != null) warnings[path] = listOf(warning, matches.take(3).joinToString("、"))
            .filter { it.isNotEmpty() }.joinToString(" · ")
        val binding = exact?.sourceBindingId ?: if (changed) "${index.binding}:copy:$hash" else index.binding
        val source = SourceInspection(binding, "local/${index.binding}", index.revision, path,
            hash, hash, bytes.size.toLong(), sourceKindForPath(path), parseSourceFrontmatter(bytes), bytes)
        try {
            // A confirmed class can follow an exact byte match. Similarities are warnings only.
            val previousTarget = exact?.targetKind?.takeIf {
                it in LifeMigrationTargets.random || it == LifeMigrationTargets.READING
            }
            nativeFile(source, assistant, overrides[path] ?: previousTarget, letterManifest(path)?.let(manifests::get))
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
            append('\u0000').append(item.description.target).append('\u0000').append(item.file.bindingId)
        }
    }
    return LifeZipPlan(files, tree, sourceSha256(signature.toByteArray()), warnings)
}
