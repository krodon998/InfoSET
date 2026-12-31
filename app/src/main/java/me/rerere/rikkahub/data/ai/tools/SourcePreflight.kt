package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.gifts.MonthlyLifeLettersArchiveParser
import me.rerere.rikkahub.data.repository.SourceInspection
import me.rerere.rikkahub.data.repository.SourceTreePage

/** A read-only plan. Never inspect the contents of an arbitrary first match. */
internal suspend fun documentPreflight(
    binding: String,
    query: String,
    search: suspend (String) -> SourceTreePage,
    inspect: suspend (path: String, revision: String, blob: String) -> SourceInspection,
): JsonObject {
    require(query.isNotBlank())
    val page = search(query)
    val match =
        page.entries.singleOrNull()?.takeIf { page.next == null }
            ?: return buildJsonObject {
                put("status", if (page.entries.isEmpty()) "not_found" else "narrow_query")
                put("revision", page.revision)
                put("matches", JsonArray(page.entries.take(4).map { JsonPrimitive(it.path) }))
                put("hasMore", page.next != null || page.entries.size > 4)
            }
    val file = inspect(match.path, page.revision, match.blobSha)
    check(
        file.bindingId == binding &&
            file.revision == page.revision &&
            file.blobSha == match.blobSha &&
            file.path == match.path
    )
    if (file.path.substringAfterLast('/') == "manifest.json" &&
        MonthlyLifeLettersArchiveParser.isMonthlyManifest(file.bytes.decodeToString(throwOnInvalidSequence = true))
    ) {
        return buildJsonObject {
            put("status", "scan_required")
            put("tool_name", "historical_import_github")
            put("arguments", buildJsonObject {
                put("action", "scan")
                put("source", "monthly_life_letters")
                put("bindingId", binding)
                put("repository", file.sourceRepo)
                put("path", file.path)
                put("revision", file.revision)
                put("blob", file.blobSha)
            })
        }
    }
    return buildJsonObject {
        put("status", "ready")
        put("tool_name", "infoset_source_migration")
        put("source_repo", file.sourceRepo)
        put("source_kind", file.sourceKind)
        put("byte_count", file.byteCount)
        put(
            "arguments",
            buildJsonObject {
                put("action", "import_document")
                put("binding_id", binding)
                put("path", file.path)
                put("revision", file.revision)
                put("expected_blob", file.blobSha)
                put("expected_sha256", file.contentSha256)
            },
        )
    }
}
