package me.rerere.rikkahub.ui.pages.assistant.detail

import android.util.Log
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.room.withTransaction
import me.rerere.rikkahub.data.ai.isMemoryProjection
import me.rerere.rikkahub.data.db.AppDatabase
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.ai.MemoryConsolidationStatus
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.memory.MemoryAtomEditDraft
import me.rerere.rikkahub.data.memory.MemoryAtomEditResult
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.Tag
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.service.AppDiagnosticCenter
import kotlin.uuid.Uuid

private const val TAG = "AssistantDetailVM"

class AssistantDetailVM internal constructor(
    private val id: String,
    private val settingsStore: SettingsStore,
    private val memoryRepository: MemoryRepository,
    private val atomicMemoryRepository: AtomicMemoryRepository,
    private val memoryAtomEditService: MemoryAtomEditService,
    private val memoryConsolidationScheduler: MemoryConsolidationScheduler,
    private val filesManager: FilesManager,
    private val skillManager: SkillManager,
    private val workspaceRepository: WorkspaceRepository,
    private val diagnosticCenter: AppDiagnosticCenter,
) : ViewModel() {
    private val assistantId = Uuid.parse(id)

    private val _skills = MutableStateFlow<List<SkillMetadata>>(emptyList())
    val skills = _skills.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _skills.value = skillManager.listSkills()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                diagnosticCenter.report(error, title = "助手技能读取失败")
            }
        }
    }

    val settings: StateFlow<Settings> =
        settingsStore.settingsFlow.stateIn(viewModelScope, SharingStarted.Eagerly, Settings.dummy())

    val mcpServerConfigs = settingsStore
        .settingsFlow.map { settings ->
            settings.mcpServers
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val assistant: StateFlow<Assistant> = settingsStore
        .settingsFlow
        .map { settings ->
            settings.assistants.find { it.id == assistantId } ?: Assistant()
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue =
            settingsStore.settingsFlow.value.assistants.firstOrNull { it.id == assistantId } ?: Assistant()
        )

    private val libraries = assistant.map { memoryIdOf(it) }.distinctUntilChanged()

    // Current writes maintain their own projections. Reconcile old imports once per entry,
    // loading only one source body at a time, never re-importing on each ledger update.
    internal suspend fun reconcileLegacyFiles(database: AppDatabase, library: String) = withContext(Dispatchers.IO) {
        try {
            val files = database.memoryDao()
            for (path in files.syncFilePaths(library)) {
                if (isMemoryProjection(path)) continue
                database.withTransaction {
                    // A file may have been edited or removed since the path scan.
                    val row = files.getFile(library, path) ?: return@withTransaction
                    atomicMemoryRepository.syncMarkdownFile(library, MemoryFile(row.path, row.content, row.updatedAt))
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            diagnosticCenter.report(error, title = "记忆原子导入失败")
        }
    }

    val memoryAtoms = libraries.flatMapLatest { library ->
        atomicMemoryRepository.observeVisibleAtoms(library)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), emptyList())

    val memoryConsolidation: StateFlow<MemoryConsolidationStatus> = assistant
        .flatMapLatest { currentAssistant ->
            memoryConsolidationScheduler.statusOf(memoryIdOf(currentAssistant))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = MemoryConsolidationStatus()
        )

    val providers = settingsStore
        .settingsFlow
        .map { settings ->
            settings.providers
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val tags = settingsStore
        .settingsFlow
        .map { settings ->
            settings.assistantTags
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val workspaces: StateFlow<List<WorkspaceEntity>> = workspaceRepository
        .listFlow()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList(),
        )

    fun updateTags(tagIds: List<Uuid>, tags: List<Tag>) {
        viewModelScope.launch {
            settingsStore.update { it.copy(assistantTags = tags) }
            update(
                assistant.value.copy(
                    tags = tagIds.toList()
                )
            )
            Log.d(TAG, "updateTags: ${tagIds.joinToString(",")}")
            cleanupUnusedTags()
        }
    }

    fun cleanupUnusedTags() {
        viewModelScope.launch {
            settingsStore.update { settings ->
                val validTagIds = settings.assistantTags.map { it.id }.toSet()

                // 清理 assistant 中的无效 tag id
                val cleanedAssistants = settings.assistants.map { assistant ->
                    val validTags = assistant.tags.filter { tagId ->
                        validTagIds.contains(tagId)
                    }
                    if (validTags.size != assistant.tags.size) {
                        assistant.copy(tags = validTags)
                    } else {
                        assistant
                    }
                }

                // 获取清理后的 assistant 中使用的 tag id
                val usedTagIds = cleanedAssistants.flatMap { it.tags }.toSet()

                // 清理未使用的 tags
                val cleanedTags = settings.assistantTags.filter { tag ->
                    usedTagIds.contains(tag.id)
                }

                // 检查是否需要更新
                val needUpdateAssistants = cleanedAssistants != settings.assistants
                val needUpdateTags = cleanedTags.size != settings.assistantTags.size

                if (needUpdateAssistants || needUpdateTags) {
                    settings.copy(
                        assistants = cleanedAssistants,
                        assistantTags = cleanedTags
                    )
                } else {
                    settings
                }
            }
        }
    }

    fun updateSettings(transform: (Settings) -> Settings) {
        viewModelScope.launch {
            try {
                settingsStore.update(transform)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                diagnosticCenter.report(error, title = "助手设置保存失败")
            }
        }
    }

    /** Continuous text edits must not rewrite model/effort changed in the same page. */
    internal fun editPromptText(systemPrompt: String? = null, sharedState: String? = null) {
        updateSettings { settings ->
            settings.copy(assistants = settings.assistants.map { current ->
                if (current.id != assistantId) current else current.copy(
                    systemPrompt = systemPrompt ?: current.systemPrompt,
                    currentSharedState = sharedState ?: current.currentSharedState,
                )
            })
        }
    }

    fun update(assistant: Assistant) {
        viewModelScope.launch {
            try {
                var replaced: Assistant? = null
                settingsStore.update { settings ->
                    settings.copy(assistants = settings.assistants.map {
                        if (it.id == assistant.id) {
                            replaced = it
                            assistant.copy(recallPolicy = it.recallPolicy, promptBook = it.promptBook, taskRouting = it.taskRouting)
                        } else {
                            it
                        }
                    })
                }
                replaced?.let { old ->
                    checkAvatarDelete(old = old, new = assistant)
                    checkBackgroundDelete(old = old, new = assistant)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                diagnosticCenter.report(error, title = "助手保存失败")
            }
        }
    }

    // 助手还没加载出来时 assistant 是个占位对象，记忆库要按页面拿到的 assistantId 来定位
    private fun memoryIdOf(assistant: Assistant) = if (assistant.useGlobalMemory) {
        MemoryRepository.GLOBAL_MEMORY_ID
    } else {
        assistantId.toString()
    }

    /** 当前助手读写的记忆库 */
    val memoryId: String get() = memoryIdOf(assistant.value)

    /** 整理所有待整理的对话，并把整个记忆库清理一遍 */
    fun organizeSelected(ids: Set<String>) {
        if (ids.isNotEmpty()) memoryConsolidationScheduler.organize(memoryId, driftOnly = true, selectedAtoms = ids, requestedBy = assistantId)
    }

    fun organizeDrifters() {
        runCatching { memoryConsolidationScheduler.organize(memoryId, driftOnly = true, requestedBy = assistantId) }
            .onFailure { diagnosticCenter.report(it, title = "漂流星整理启动失败") }
    }

    internal data class StepState(val library: String, val running: Boolean, val message: String,
        val confirmLedgerRetry: (() -> Unit)? = null)
    private val _step = MutableStateFlow<StepState?>(null)
    internal val step = _step.asStateFlow()

    internal fun updateLedger(galaxyId: String?) = runMemoryStep("星系账本") { library ->
        memoryConsolidationScheduler.refreshLedger(library, assistantId, galaxyId)
    }

    internal fun decideMemory() = runMemoryStep("记忆决策") { library ->
        memoryConsolidationScheduler.decideMemory(library, assistantId)
    }

    internal fun consumeStep(state: StepState) {
        if (!state.running) _step.compareAndSet(state, null)
    }

    private fun runMemoryStep(label: String, task: suspend (String) -> Int) {
        if (_step.value?.running == true || memoryConsolidation.value.running || !assistant.value.enableMemory) return
        val library = memoryId
        _step.value = StepState(library, true, "正在更新$label")
        viewModelScope.launch {
            try {
                val observation = me.rerere.rikkahub.data.ai.MemoryStepObservation()
                val count = kotlinx.coroutines.withContext(Dispatchers.IO + observation) { task(library) }
                _step.value = StepState(library, false, observation.completedLabel(label, count))
            } catch (e: CancellationException) {
                _step.value = null
                throw e
            } catch (e: me.rerere.rikkahub.data.ai.LedgerDispatchUnconfirmed) {
                // A separate explicit confirmation is necessary. Dismissing the
                // dialog keeps the encrypted hold and must not resend the page.
                _step.value = StepState(library, false, e.message.orEmpty(), confirmLedgerRetry = {
                    if (memoryId == library && _step.value?.running != true && assistant.value.enableMemory) {
                        _step.value = StepState(library, true, "正在核对待重试账本")
                        viewModelScope.launch {
                            try {
                                kotlinx.coroutines.withContext(Dispatchers.IO) {
                                    memoryConsolidationScheduler.reconcileLedgerDispatch(library, e)
                                }
                                _step.value = null
                                if (memoryId == library) runMemoryStep(label, task)
                            } catch (cancel: CancellationException) {
                                _step.value = null
                                throw cancel
                            } catch (failure: Exception) {
                                _step.value = StepState(library, false, "账本重试未启动，请重新检查")
                            }
                        }
                    }
                })
            } catch (e: Exception) {
                diagnosticCenter.report(e, title = "$label 更新失败")
                _step.value = StepState(library, false, "$label 更新失败，请检查模型与授权后重试")
            }
        }
    }

    fun organizeMemory() {
        runCatching { memoryConsolidationScheduler.organize(memoryId, requestedBy = assistantId) }
            .onFailure { diagnosticCenter.report(it, title = "记忆整理启动失败") }
    }

    fun deleteMemory(memory: MemoryFile) {
        viewModelScope.launch {
            try {
                memoryRepository.deleteFile(memoryIdOf(assistant.value), memory.path)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                diagnosticCenter.report(error, title = "记忆文件删除失败")
            }
        }
    }

    fun deleteMemoryAtom(atom: MemoryAtom) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val currentMemoryId = memoryIdOf(assistant.value)
                if (atom.memoryId != currentMemoryId) return@launch
                if (atom.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE) return@launch
                when (
                    memoryAtomEditService.delete(
                        memoryId = currentMemoryId,
                        atomId = atom.id,
                        expectedUpdatedAt = atom.updatedAt,
                        owner = assistantId.toString(),
                    )
                ) {
                    is MemoryAtomEditResult.Success -> Unit
                    is MemoryAtomEditResult.Conflict ->
                        error("记忆原子已在其它位置修改，请重新打开后再删除")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                diagnosticCenter.report(error, title = "记忆原子删除失败")
            }
        }
    }

    fun updateMemoryAtom(atom: MemoryAtom) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val currentMemoryId = memoryIdOf(assistant.value)
                if (atom.memoryId != currentMemoryId) return@launch
                if (atom.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE) return@launch
                val statement = atom.statement.trim()
                if (statement.isEmpty()) return@launch
                when (
                    memoryAtomEditService.update(
                        memoryId = currentMemoryId,
                        atomId = atom.id,
                        expectedUpdatedAt = atom.updatedAt,
                        draft = MemoryAtomEditDraft.from(atom.copy(statement = statement)),
                    )
                ) {
                    is MemoryAtomEditResult.Success -> Unit
                    is MemoryAtomEditResult.Conflict ->
                        error("记忆原子已在其它位置修改，请重新打开后再保存")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                diagnosticCenter.report(error, title = "记忆原子保存失败")
            }
        }
    }

    fun checkAvatarDelete(old: Assistant, new: Assistant) {
        if (old.avatar is Avatar.Image && old.avatar != new.avatar) {
            filesManager.deleteChatFiles(listOf(old.avatar.url.toUri()))
        }
    }

    fun checkBackgroundDelete(old: Assistant, new: Assistant) {
        val oldBackground = old.background
        val newBackground = new.background

        if (oldBackground != null && oldBackground != newBackground) {
            try {
                val oldUri = oldBackground.toUri()
                if (oldUri.scheme == "content" || oldUri.scheme == "file") {
                    filesManager.deleteChatFiles(listOf(oldUri))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to delete background file: $oldBackground", e)
            }
        }
    }
}
