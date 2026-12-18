package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*

/** Identity is scoped to a binding, not to a title, date or coincidental content match. */
internal data class GitLetterKey(val binding: String, val repo: String, val path: String, val blob: String) {
    fun valid() = binding.isNotBlank() && !binding.startsWith("zip:") &&
        repo.split('/').let { it.size == 2 && it.all(String::isNotBlank) } &&
        path.split('/').none { it.isBlank() || it == "." || it == ".." } && '\\' !in path && blob.isNotBlank()

    companion object {
        fun parse(ref: String?): GitLetterKey? = runCatching {
            val meta = Json.parseToJsonElement(requireNotNull(ref)).jsonObject
            val loc = Json.parseToJsonElement(meta.getValue("location").jsonPrimitive.content).jsonObject
            fun field(key: String) = loc.getValue(key).jsonPrimitive.content
            GitLetterKey(field("bindingId"), field("repository"), field("path"), field("blob")).takeIf {
                it.valid() && meta.getValue("collection").jsonPrimitive.content == "github/${it.binding}"
            }
        }.getOrNull()
    }
}
