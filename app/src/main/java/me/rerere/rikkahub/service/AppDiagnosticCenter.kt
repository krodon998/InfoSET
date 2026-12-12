package me.rerere.rikkahub.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.uuid.Uuid

data class ChatError(
    val id: Uuid = Uuid.random(),
    val title: String? = null,
    val error: Throwable,
    val conversationId: Uuid? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val solution: ChatErrorSolution? = null,
    val runtimeTaskId: String? = null,
    val activeModel: ActiveChatRequestModel? = null,
    val runtimeDiagnostic: String? = null,
)

enum class ChatErrorSolution {
    CheckFastModelSettings,
}

/**
 * One app-wide diagnostic surface.
 *
 * Business layers report structured failures here; the root UI renders them regardless of which
 * page is open. Entries stay until the user dismisses them so failures remain copyable.
 */
class AppDiagnosticCenter {
    private val _errors = MutableStateFlow<List<ChatError>>(emptyList())
    val errors: StateFlow<List<ChatError>> = _errors.asStateFlow()

    fun report(
        error: Throwable,
        conversationId: Uuid? = null,
        title: String? = null,
        solution: ChatErrorSolution? = null,
        runtimeTaskId: String? = null,
        activeModel: ActiveChatRequestModel? = null,
        runtimeDiagnostic: String? = null,
    ) {
        if (error is CancellationException) return
        val entry = ChatError(
            title = title,
            error = error,
            conversationId = conversationId,
            solution = solution,
            runtimeTaskId = runtimeTaskId,
            activeModel = activeModel,
            runtimeDiagnostic = runtimeDiagnostic,
        )
        _errors.update { (it + entry).takeLast(MAX_ENTRIES) }
    }

    fun dismiss(id: Uuid) {
        _errors.update { list -> list.filter { it.id != id } }
    }

    fun clearAll() {
        _errors.value = emptyList()
    }

    private companion object {
        const val MAX_ENTRIES = 24
    }
}
