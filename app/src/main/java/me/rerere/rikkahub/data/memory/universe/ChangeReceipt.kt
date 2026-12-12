package me.rerere.rikkahub.data.memory.universe

import kotlinx.serialization.Serializable

@Serializable
data class ChangeReceipt(
    val changeId: String,
    val galaxyId: String? = null,
    val revision: Int? = null,
    val resolvedFrom: String? = null,
    val proposalId: String? = null,
    val summary: String? = null,
    val undoable: Boolean = true,
)
