package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.repository.ReadingSourceLocation

internal fun JsonObjectBuilder.readingOrigin(location: ReadingSourceLocation?) {
    location ?: return
    put("source_binding_id", location.bindingId)
    put("source_repository", location.repository)
    put("source_path", location.path)
}
