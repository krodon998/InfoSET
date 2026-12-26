package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable

/** Project state is scoped to one conversation and never promoted into long-term memory. */
@Serializable
data class ProjectContext(
    val projectId: String = "",
    val instructions: String = "",
    val activeDocumentRefs: List<String> = emptyList(),
    val currentState: String = "",
    val currentTask: String = "",
    val retrievalScope: String = "",
    val styleOverride: StyleProfileOverride? = null,
    val taskStyleOverride: StyleProfileOverride? = null,
    val adultFiction: Boolean = false,
)
