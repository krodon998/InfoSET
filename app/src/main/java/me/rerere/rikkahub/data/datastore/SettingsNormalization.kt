package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.data.ai.mcp.normalizeOfficialGitHubName
import me.rerere.rikkahub.data.ai.normalized

/** 读盘后和每次修改后都要过一遍，保证内存里的设置始终是规整的。 */
internal fun Settings.normalized(): Settings =
    withBuiltInDefaults().normalizeOfficialGitHubName().withoutInvalidReferences().withValuesInRange()

// Missing preferences already get Settings.providers. A stored empty list is intentional.
internal fun Settings.withBuiltInDefaults(): Settings {
    val providers = this.providers.filterNot { it.isUnusedRetiredTemplate() }.map { provider ->
        val builtIn = DEFAULT_PROVIDERS.any { it.id == provider.id }
        if (builtIn == provider.builtIn) provider else provider.copyProvider(builtIn = builtIn)
    }
    // 内置助手可以删除，只在一个都不剩时补回，不按 id 逐个补齐
    val assistants = this.assistants.ifEmpty { DEFAULT_ASSISTANTS }
    val ttsProviders = this.ttsProviders.ifEmpty { DEFAULT_TTS_PROVIDERS }.toMutableList()
    DEFAULT_TTS_PROVIDERS.forEach { defaultTTSProvider ->
        if (ttsProviders.none { provider -> provider.id == defaultTTSProvider.id }) {
            ttsProviders.add(defaultTTSProvider.copyProvider())
        }
    }
    return copy(
        providers = providers,
        assistants = assistants,
        ttsProviders = ttsProviders,
    )
}

// 去重并清理无效引用
internal fun Settings.withoutInvalidReferences(): Settings {
    val settings = this
    val validMcpServerIds = settings.mcpServers.map { it.id }.toSet()
    val validModeInjectionIds = settings.modeInjections.map { it.id }.toSet()
    val validLorebookIds = settings.lorebooks.map { it.id }.toSet()
    val validQuickMessageIds = settings.quickMessages.map { it.id }.toSet()
    val validModelIds by lazy { settings.providers.flatMap { it.models }.mapTo(HashSet()) { it.id } }
    val validRoutingCandidates by lazy {
        settings.providers.flatMap { provider ->
            provider.models.map { model -> ModelCandidateRef(provider.id, model.id) }
        }.toSet()
    }
    val asrProviders = settings.asrProviders.distinctBy { it.id }
    val appLocalSearchStates = settings.infoOsSettings.appLocalSearchStates
        .asReversed()
        .filter { it.actorId.isNotBlank() && it.appId.isNotBlank() }
        .distinctBy { it.actorId to it.appId }
        .take(MAX_APP_LOCAL_SEARCH_STATES)
        .map { it.copy(query = it.query.take(MAX_APP_LOCAL_SEARCH_QUERY_CHARS)) }
        .sortedWith(compareBy(AppLocalSearchState::actorId, AppLocalSearchState::appId))
    return settings.copy(
        // 选中的助手被删除后改选第一个，避免直接读 assistantId 的地方拿到失效的 ID
        assistantId = settings.assistantId
            .takeIf { id -> settings.assistants.any { it.id == id } }
            ?: settings.assistants.firstOrNull()?.id
            ?: settings.assistantId,
        providers = settings.providers.distinctBy { it.id }.map { provider ->
            provider.copyProvider(models = provider.models.distinctBy { model -> model.id })
        },
        assistants = settings.assistants.distinctBy { it.id }.map { assistant ->
            assistant.copy(
                autonomousActivityOverride = assistant.autonomousActivityOverride?.inRange(),
                // 过滤掉不存在的 MCP 服务器 ID
                mcpServers = assistant.mcpServers.filter { serverId ->
                    serverId in validMcpServerIds
                }.toSet(),
                // 过滤掉不存在的模式注入 ID
                modeInjectionIds = assistant.modeInjectionIds.filter { id ->
                    id in validModeInjectionIds
                }.toSet(),
                // 过滤掉不存在的 Lorebook ID
                lorebookIds = assistant.lorebookIds.filter { id ->
                    id in validLorebookIds
                }.toSet(),
                // 过滤掉不存在的快捷消息 ID
                quickMessageIds = assistant.quickMessageIds.filter { id ->
                    id in validQuickMessageIds
                }.toSet(),
                contextTokenBudget = assistant.contextTokenBudget.coerceIn(8_000, 1_000_000),
                contextRecallTokenBudget = assistant.contextRecallTokenBudget.coerceIn(0, 50_000),
                contextMinimumRecentTurns = assistant.contextMinimumRecentTurns.coerceIn(1, 50),
            )
        },
        ttsProviders = settings.ttsProviders.distinctBy { it.id },
        asrProviders = asrProviders,
        selectedASRProviderId = settings.selectedASRProviderId
            ?.takeIf { id -> asrProviders.any { provider -> provider.id == id } }
            ?: asrProviders.firstOrNull()?.id,
        favoriteModels = settings.favoriteModels.filter { it in validModelIds }.distinct(),
        modelRoutingPolicy = settings.modelRoutingPolicy.copy(
            pools = settings.modelRoutingPolicy.pools
                .distinctBy { it.operation }
                .map { pool ->
                    pool.copy(
                        allowedCandidates = pool.allowedCandidates
                            .filter { it in validRoutingCandidates }
                            .distinct()
                    )
                }
        ),
        modeInjections = settings.modeInjections.distinctBy { it.id },
        lorebooks = settings.lorebooks.distinctBy { it.id },
        quickMessages = settings.quickMessages.distinctBy { it.id },
        infoOsSettings = settings.infoOsSettings.copy(appLocalSearchStates = appLocalSearchStates),
        contextConfiguration = settings.contextConfiguration.normalized(),
    )
}

// 把取值收回合法范围，比如删掉搜索服务后选中的下标可能越界
private fun Settings.withValuesInRange(): Settings = copy(
    searchServiceSelected = searchServiceSelected.coerceIn(0, (searchServices.size - 1).coerceAtLeast(0)),
    defaultTTSPlaybackSpeed = defaultTTSPlaybackSpeed.coerceIn(0.5f, 2.0f),
    autoCompressThreshold = autoCompressThreshold.coerceIn(AUTO_COMPRESS_THRESHOLD_RANGE),
    autoCompressTokenThreshold = autoCompressTokenThreshold.coerceIn(8_000, 1_000_000),
    autoCompressHeadroomTokens = autoCompressHeadroomTokens.coerceIn(1_000, 128_000),
    compressKeepRecentMessages = compressKeepRecentMessages.coerceIn(2, 1_000),
    compressionOutputTokens = compressionOutputTokens.coerceIn(512, 131_072),
    compressionSummaryTargetTokens = compressionSummaryTargetTokens.coerceIn(256, 3_072),
    autonomousActivityPolicy = autonomousActivityPolicy.inRange(),
)

private fun AutonomousActivityPolicy.inRange() = copy(
    heartbeatIntervalMinutes = heartbeatIntervalMinutes.coerceIn(30, 720),
    activeStartMinutes = activeStartMinutes.coerceIn(0, 23 * 60 + 59),
    activeEndMinutes = activeEndMinutes.coerceIn(0, 23 * 60 + 59),
    maxActivitiesPerDay = maxActivitiesPerDay.coerceIn(1, 12),
    allowedKinds = allowedKinds.intersect(AutonomousActivityKind.entries.toSet()),
)

/** 自动压缩触发比例的可选范围，设置页的滑块也用它 */
val AUTO_COMPRESS_THRESHOLD_RANGE = 0.5f..0.95f

private const val MAX_APP_LOCAL_SEARCH_STATES = 128
private const val MAX_APP_LOCAL_SEARCH_QUERY_CHARS = 256
