package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GitLetterKeyTest {
    @Test fun scopeAndRevisionCannotBeInferredFromTitle() {
        fun source(binding: String, path: String, blob: String) = buildJsonObject {
            put("collection", "github/$binding")
            put("location", buildJsonObject {
                put("repository", "fixture/repo")
                put("bindingId", binding)
                put("path", path)
                put("blob", blob)
            }.toString())
        }.toString()
        val key = requireNotNull(GitLetterKey.parse(source("a", "letters/a.md", "one")))
        assertNotEquals(key, GitLetterKey.parse(source("b", key.path, "one")))
        assertNotEquals(key, GitLetterKey.parse(source("a", key.path, "two")))
        assertNull(GitLetterKey.parse(source("a", "../a.md", "one")))
        assertNull(GitLetterKey.parse(source("zip:a", key.path, "one")))
        assertNull(GitLetterKey.parse("invalid"))
    }
}
