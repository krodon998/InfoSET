package me.rerere.rikkahub.ui.pages.setting

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.service.AppDiagnosticCenter

class SettingVM(
    private val settingsStore: SettingsStore,
    private val mcpManager: McpManager,
    private val diagnosticCenter: AppDiagnosticCenter,
) :
    ViewModel() {
    // 设置在应用启动时就读进了内存，初始值直接取当前值；
    // 用占位值的话，每次进设置页第一帧都是默认设置，随后才跳成真实数据
    val settings: StateFlow<Settings> = settingsStore.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Lazily,
            initialValue = settingsStore.settingsFlow.value.takeUnless { it.init }
                ?: Settings(init = true, providers = emptyList()),
        )

    // Survive rotations while the system document picker owns the screen, without saving a large bundle.
    internal var pendingPresetExport: me.rerere.rikkahub.data.ai.PresetDocument? = null

    val launchCount: StateFlow<Int> = settingsStore.launchCountFlow
        .stateIn(viewModelScope, SharingStarted.Lazily, 0)

    internal fun updateConfirmed(fn: (Settings) -> Settings, completed: (Boolean) -> Unit) {
        viewModelScope.launch {
            try {
                settingsStore.update(fn)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                completed(false)
                diagnosticCenter.report(error, title = "设置保存失败")
                return@launch
            }
            completed(true)
        }
    }

    fun updateSettings(fn: (Settings) -> Settings) {
        viewModelScope.launch {
            runCatching { settingsStore.update(fn) }
                .onFailure { diagnosticCenter.report(it, title = "设置保存失败") }
        }
    }
}
