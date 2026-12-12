package me.rerere.rikkahub.data.memory.universe.analyzer

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Process-local cache of the latest normal analyzer nebula result for each memory library. */
object LatestNebulaState {
    private val mutable = MutableStateFlow<Map<String, List<AnalyzerNebula>>>(emptyMap())

    val byMemoryId: StateFlow<Map<String, List<AnalyzerNebula>>> = mutable

    fun observe(memoryId: String): Flow<List<AnalyzerNebula>> =
        mutable.map { values -> values[memoryId].orEmpty() }.distinctUntilChanged()

    fun latest(memoryId: String): List<AnalyzerNebula> = mutable.value[memoryId].orEmpty()

    internal fun update(memoryId: String, nebulae: List<AnalyzerNebula>) {
        mutable.update { current -> current + (memoryId to nebulae.toList()) }
    }

    internal fun clear(memoryId: String) {
        mutable.update { current -> current - memoryId }
    }
}
