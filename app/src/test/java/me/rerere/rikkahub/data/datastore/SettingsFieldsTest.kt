package me.rerere.rikkahub.data.datastore

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.asr.ASRProviderSetting
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.ContextPreset
import me.rerere.rikkahub.data.ai.ContextPresetSlotState
import me.rerere.rikkahub.data.ai.ContextSlotEnvironment
import me.rerere.rikkahub.data.ai.applySlotEdits
import me.rerere.rikkahub.data.ai.previewSlots
import me.rerere.rikkahub.data.ai.resolvedSlots
import me.rerere.rikkahub.data.ai.ContextSlot
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.memory.universe.analyzer.PreviousProposalSnapshot
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseProposalKind
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.QuickMessage
import me.rerere.rikkahub.data.model.StyleProfile
import me.rerere.rikkahub.data.model.Tag
import me.rerere.rikkahub.data.sync.s3.S3Config
import me.rerere.rikkahub.ui.theme.CustomTheme
import me.rerere.search.SearchCommonOptions
import me.rerere.search.SearchServiceOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.uuid.Uuid

class SettingsFieldsTest {
    @Test fun compressionSettingsPersistIndependentOfFastModelAndLegacyAutomaticMode() {
        val baseline = emptyPreferences().toSettings()
        val changed = baseline.copy(enableAutoCompress = false, enableProactiveCompress = false,
            autoCompressHeadroomTokens = 12_000, compressKeepRecentMessages = 17,
            compressionOutputTokens = 24_000, compressionSummaryTargetTokens = 1_024)
        val restored = mutablePreferencesOf().apply { putSettings(changed) }.toSettings()
        assertEquals(false, restored.enableAutoCompress)
        assertEquals(false, restored.enableProactiveCompress)
        assertEquals(12_000, restored.autoCompressHeadroomTokens)
        assertEquals(17, restored.compressKeepRecentMessages)
        assertEquals(24_000, restored.compressionOutputTokens)
        assertEquals(1_024, restored.compressionSummaryTargetTokens)
        assertEquals(baseline.fastModelReasoningLevel, restored.fastModelReasoningLevel)
    }

    @Test fun zeroCompressionRetentionSurvivesNormalizationAndPersistence() {
        val baseline = emptyPreferences().toSettings()
        val changed = baseline.copy(compressKeepRecentMessages = 0).normalized()
        assertEquals(0, changed.compressKeepRecentMessages)
        val restored = mutablePreferencesOf().apply { putSettings(changed) }.toSettings().normalized()
        assertEquals(0, restored.compressKeepRecentMessages)
        assertEquals(0, baseline.copy(compressKeepRecentMessages = -1).normalized().compressKeepRecentMessages)
        assertEquals(6, baseline.compressKeepRecentMessages)
    }

    @Test fun legacyPreferencesAndPartialWritesMaintainNewIndependentSettings() {
        val preferences = mutablePreferencesOf().apply { putSettings(SAMPLE) }
        val newKeys = setOf("vault_model_effort", "enable_proactive_compress", "auto_compress_headroom_tokens",
            "compress_keep_recent_messages", "compression_output_tokens", "compression_summary_target_tokens")
        SETTINGS_FIELDS.filter { it.key.name in newKeys }.forEach { preferences.remove(it.key) }
        val legacy = preferences.toSettings()
        val default = emptyPreferences().toSettings()
        assertEquals(SAMPLE.copy(vaultModelEffort = default.vaultModelEffort,
            enableProactiveCompress = default.enableProactiveCompress,
            autoCompressHeadroomTokens = default.autoCompressHeadroomTokens,
            compressKeepRecentMessages = default.compressKeepRecentMessages,
            compressionOutputTokens = default.compressionOutputTokens,
            compressionSummaryTargetTokens = default.compressionSummaryTargetTokens), legacy)
        preferences.putSettings(SAMPLE, persisted = legacy)
        assertEquals(SAMPLE, preferences.toSettings())
        val next = SAMPLE.copy(compressionOutputTokens = 32_000)
        preferences.putSettings(next, persisted = SAMPLE)
        assertEquals(next, preferences.toSettings())
    }

    @Test
    fun selectedTaskPromptPresetIdentitySurvivesPreferences() {
        val originalBook = me.rerere.rikkahub.data.model.PromptBook().edit("TITLE", "old title")
            .edit("COMPRESSION", "archive").save("A").applyPreset("A", setOf("TITLE")).edit("TITLE", "new title")
        val original = SAMPLE.copy(assistants = listOf(Assistant(id = id(20), promptBook = originalBook)))
        val restored = mutablePreferencesOf().apply { putSettings(original) }.toSettings()
        assertEquals(original, restored)
        val book = restored.assistants.single().promptBook
        assertEquals(true, book.isApplied("A", setOf("TITLE")))
        assertEquals("new title", book.presets.getValue("A")["TITLE"])
        assertEquals("archive", book.values["COMPRESSION"])
    }

    @Test
    fun bubbleMaterialSurvivesReloadIndependentlyOfReplyModeAndInputBackground() {
        val old = mutablePreferencesOf(SettingsStore.DISPLAY_SETTING to """{"bubbleOpacity":0.5}""").toSettings()
        assertEquals(true, old.displaySetting.liquidGlassBubbles)
        for (mode in AssistantMessageBreakMode.entries) {
            for (glass in listOf(false, true)) {
                val display = old.displaySetting.copy(
                    assistantMessageBreakMode = mode,
                    liquidGlassBubbles = glass,
                    enableBlurEffect = !glass,
                    backgroundEffectType = BackgroundEffectType.GLASS,
                )
                val prefs = mutablePreferencesOf().apply { putSettings(old.copy(displaySetting = display)) }
                assertEquals(display, prefs.toSettings().displaySetting)
            }
        }
    }

    @Test
    fun `legacy assistant bubble booleans migrate once and all modes survive a reload`() {
        val key = SettingsStore.DISPLAY_SETTING
        val authored = AssistantMessageBreakMode.MODEL_AUTHORED
        assertEquals(authored, emptyPreferences().toSettings().displaySetting.assistantMessageBreakMode)
        for ((old, expected) in listOf(false to AssistantMessageBreakMode.OFF, true to authored)) {
            val raw = """{"enableAssistantMessageBreaks":$old,"messageBreakMaxSegments":5,"userNickname":"旧值"}"""
            val loaded = mutablePreferencesOf(key to raw).toSettings()
            assertEquals(expected, loaded.displaySetting.assistantMessageBreakMode)
            for (mode in AssistantMessageBreakMode.entries) {
                val changed = loaded.copy(displaySetting = loaded.displaySetting.copy(assistantMessageBreakMode = mode))
                val prefs = mutablePreferencesOf().apply { putSettings(changed) }
                val restored = prefs.toSettings().displaySetting
                assertEquals(mode, restored.assistantMessageBreakMode)
                assertEquals(5, restored.messageBreakMaxSegments)
                assertEquals("旧值", restored.userNickname)
                assertFalse(prefs[key].orEmpty().contains("enableAssistantMessageBreaks"))
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `every settings property has exactly one field`() {
        val properties = Settings.serializer().descriptor.elementNames.sorted()

        assertEquals(properties, SETTINGS_FIELDS.map { it.property.name }.sorted())
    }

    @Test
    fun `settings survive a round trip through preferences`() {
        // 样本里和默认值相同的字段测不出读写是否对得上
        val defaults = emptyPreferences().toSettings()
        assertEquals(
            emptyList<String>(),
            SETTINGS_FIELDS.filterNot { it.changed(defaults, SAMPLE) }.map { it.property.name },
        )

        val preferences = mutablePreferencesOf().apply { putSettings(SAMPLE) }

        assertEquals(SAMPLE, preferences.toSettings())
    }

    @Test
    fun `editing another assistant's activity policy preserves the current one after reload`() {
        val first = Assistant(id = id(20))
        val second = Assistant(id = id(21))
        val inherited = AutonomousActivityPolicy(maxActivitiesPerDay = 3)
        val original =
            Settings(assistantId = first.id, assistants = listOf(first, second), autonomousActivityPolicy = inherited)
        assertEquals(inherited, original.activityPolicyFor(second.id))

        val edited = original.updateActivityPolicy(second.id) { it.copy(maxActivitiesPerDay = 8) }
        val restored = mutablePreferencesOf().apply { putSettings(edited) }.toSettings()

        assertEquals(inherited, restored.activityPolicyFor())
        assertEquals(
            inherited.copy(maxActivitiesPerDay = 8),
            restored.copy(assistantId = second.id).activityPolicyFor()
        )
        assertEquals(inherited, restored.autonomousActivityPolicy)
    }

    @Test
    fun assistantContextEditsPersistIndependentlyAndLegacySettingsStillInherit() {
        val first = Assistant(id = id(20))
        val second = Assistant(id = id(21))
        val shared = ContextConfiguration(slots = listOf(ContextSlot(id = "shared", content = "shared")))
        val firstLayout = shared.copy(slots = listOf(ContextSlot(id = "first", content = "first only")))
        val secondLayout = shared.copy(slots = listOf(ContextSlot(id = "second", content = "second only")))
        val old = Settings(assistantId = first.id, assistants = listOf(first, second), contextConfiguration = shared)
        val prefs = mutablePreferencesOf().apply { putSettings(old) }
        // Existing installations have no scoped setting; keep following the original global layout.
        prefs.remove(SettingsStore.ASSISTANT_CONTEXTS)
        val inherited = prefs.toSettings()
        assertEquals(shared, inherited.contextFor(first.id))
        assertEquals(shared, inherited.contextFor(second.id))

        val firstEdit = inherited.saveContextFor(first.id, firstLayout)
        prefs.putSettings(firstEdit, persisted = inherited)
        val restored = prefs.toSettings()
        assertEquals(shared, restored.contextConfiguration)
        assertEquals(firstLayout, restored.contextFor(first.id))
        assertEquals(shared, restored.contextFor(second.id))

        val secondEdit = restored.saveContextFor(second.id, secondLayout)
        prefs.putSettings(secondEdit, persisted = restored)
        val reopened = prefs.toSettings()
        assertEquals(shared, reopened.contextConfiguration)
        assertEquals(firstLayout, reopened.contextFor(first.id))
        assertEquals(secondLayout, reopened.contextFor(second.id))
        assertEquals(secondEdit, reopened)
    }

    @Test
    fun activePresetRoundTripsAndMatchesRequestWithoutOverwritingBaseControls() {
        val base = ContextSlot(id = "preset-test", order = 50, enabled = false, tokenBudget = 60)
        val preset = ContextPreset(name = "命名预设", slots = listOf(
            ContextPresetSlotState(base.id, enabled = true, order = 10, tokenBudget = 800),
        ))
        val draft = ContextConfiguration(slots = listOf(base), presets = listOf(preset), activePresetId = preset.id)
        val edit = draft.previewSlots().single().copy(order = 20, maxTokens = 300)
        val saved = SAMPLE.copy(contextConfiguration = draft.applySlotEdits(listOf(edit)))
        val restored = mutablePreferencesOf().apply { putSettings(saved) }.toSettings().contextConfiguration
        assertEquals(preset.id, restored.activePresetId)
        assertEquals("命名预设", restored.presets.single().name)
        assertEquals(base, restored.slots.single { it.id == base.id })
        val environment = ContextSlotEnvironment("a", "c", null, emptySet(), "p", "m", emptySet(), false)
        assertEquals(edit, restored.resolvedSlots(environment).single { it.id == base.id })
    }

    // 这里的 key 名和取值就是用户盘上的格式，改动它们等于丢掉已有的设置
    @Test fun selectedVaultProviderAndModelSurvivePreferences() {
        val model = me.rerere.ai.provider.Model(modelId = "local-fixture")
        val host = ProviderSetting.OpenAI(baseUrl = "http://localhost:1234/v1", models = listOf(model))
        val pin = checkNotNull(me.rerere.rikkahub.data.vault.vaultChoice(host, model).pin)
        val original = SAMPLE.copy(providers = listOf(host), vaultModelPin = pin)
        val restored = mutablePreferencesOf().apply { putSettings(original) }.toSettings()
        assertEquals(pin, restored.vaultModelPin)
        val provider = restored.providers.single { it.id == host.id }
        assertEquals(pin, me.rerere.rikkahub.data.vault.vaultChoice(provider, provider.models.single()).pin)
    }

    @Test
    fun legacyChatSelectionDoesNotAuthorizePrivateGeneration() {
        val preferences = mutablePreferencesOf().apply { putSettings(SAMPLE) }
        val key = androidx.datastore.preferences.core.stringPreferencesKey("vault_model_pin")
        preferences.remove(key)
        val restored = preferences.toSettings()
        assertEquals("", restored.vaultModelPin)
        assertEquals(SAMPLE.chatModelId, restored.chatModelId)
        assertEquals(SAMPLE.copy(vaultModelPin = ""), restored)
    }

    @Test
    fun `stored format stays compatible with existing data`() {
        val stored = mutablePreferencesOf().apply { putSettings(SAMPLE) }.asMap().mapKeys { it.key.name }

        assertEquals(STORED_KEYS, stored.keys)
        assertEquals("private-model-fixture", stored["vault_model_pin"])
        assertEquals("""{"min":"low","max":"high"}""", stored["vault_model_effort"])
        assertEquals(false, stored["enable_proactive_compress"])
        assertEquals(12_000, stored["auto_compress_headroom_tokens"])
        assertEquals(17, stored["compress_keep_recent_messages"])
        assertEquals(24_000, stored["compression_output_tokens"])
        assertEquals(1_024, stored["compression_summary_target_tokens"])
        assertEquals(false, stored["dynamic_color"])
        assertEquals(9090, stored["web_server_port"])
        assertEquals(1.5f, stored["default_tts_playback_speed"])
        assertEquals(0.9f, stored["auto_compress_threshold"])
        assertEquals(75_000, stored["auto_compress_token_threshold"])
        assertEquals("title", stored["title_prompt"])
        assertEquals("00000000-0000-0000-0000-000000000001", stored["chat_model"])
        assertEquals("LOW", stored["fast_model_reasoning_level"])
        assertEquals(false, stored["memory_universe_v2"])
        assertEquals(true, stored["memory_universe_safe_view"])
        assertEquals("""[{"id":"00000000-0000-0000-0000-000000000007","name":"tag"}]""", stored["assistant_tags"])
        assertEquals("""{"resultSize":3}""", stored["search_common"])
    }

    @Test
    fun `missing keys read as first launch values`() {
        val settings = emptyPreferences().toSettings()

        assertEquals("", settings.vaultModelPin)
        assertEquals(DEFAULT_AUTO_MODEL_ID, settings.chatModelId)
        assertEquals(DEFAULT_AUTO_MODEL_ID, settings.fastModelId)
        assertEquals(DEFAULT_AUTO_MODEL_ID, settings.translateModeId)
        assertEquals(DEFAULT_MODE_INJECTIONS, settings.modeInjections)
        assertEquals(DEFAULT_ASSISTANT_ID, settings.assistantId)
        assertEquals(DEFAULT_SYSTEM_TTS_ID, settings.selectedTTSProviderId)
        assertEquals(null, settings.selectedASRProviderId)
        assertEquals(emptyMap<String, Set<String>>(), settings.timelineHiddenWindows)
        assertEquals(emptyMap<String, List<String>>(), settings.windowOrder)
        assertEquals(emptyMap<String, MemorySyncPolicy>(), settings.memorySync)
        assertEquals(emptyMap<String, MemoryUniversePolicy>(), settings.memoryUniversePolicies)
        assertEquals(emptyMap<String, List<PreviousProposalSnapshot>>(), settings.memoryUniverseAnalyzerObservations)
        assertEquals(emptyMap<String, Long>(), settings.memoryUniverseEventWatermarks)
        assertEquals(emptyMap<String, Long>(), settings.memoryUniverseCalibrationSummaryReadAt)
        assertEquals(true, settings.memoryUniverseV2)
        assertEquals(false, settings.memoryUniverseSafeView)
        assertEquals(emptyMap<String, ContextConfiguration>(), settings.assistantContexts)
        assertEquals(null, settings.memoryModelId)
        assertEquals(true, settings.dynamicColor)
        assertEquals(8080, settings.webServerPort)
    }

    @Test
    fun `memory universe v2 defaults on while explicit legacy choice survives preferences`() {
        assertEquals(true, Settings().memoryUniverseV2)
        val legacy = Settings(memoryUniverseV2 = false)
        val restored = mutablePreferencesOf().apply { putSettings(legacy) }.toSettings()
        assertEquals(false, restored.memoryUniverseV2)
    }

    @Test
    fun `unknown universe auto mode reads as suggest and calibration read does not change mode`() {
        assertEquals(UniverseAutoMode.SUGGEST, Json.decodeFromString<UniverseAutoMode>("\"FUTURE_MODE\""))
        val original = Settings(
            memoryUniversePolicies = mapOf(
                "memory" to MemoryUniversePolicy(autoMode = UniverseAutoMode.OFF, calibrationUntil = 1L)
            )
        )
        val markedRead = original.copy(memoryUniverseCalibrationSummaryReadAt = mapOf("memory" to 2L))
        assertEquals(UniverseAutoMode.OFF, markedRead.memoryUniversePolicies.getValue("memory").autoMode)
    }

    @Test
    fun `unknown reasoning level reads as auto`() {
        val preferences = mutablePreferencesOf(SettingsStore.FAST_MODEL_REASONING_LEVEL to "REMOVED_LEVEL")

        assertEquals(ReasoningLevel.AUTO, preferences.toSettings().fastModelReasoningLevel)
    }

    @Test
    fun `clearing the asr provider removes its key`() {
        val preferences = mutablePreferencesOf().apply { putSettings(SAMPLE) }

        preferences.putSettings(SAMPLE.copy(selectedASRProviderId = null), persisted = SAMPLE)

        assertFalse(SettingsStore.SELECTED_ASR_PROVIDER in preferences)
        assertEquals(null, preferences.toSettings().selectedASRProviderId)
    }

    @Test
    fun `only changed fields are written`() {
        val preferences = mutablePreferencesOf().apply { putSettings(SAMPLE) }
        // 盘上的值故意和已落盘的那份不一致：没变的字段如果也被重写，它就会变回去
        preferences[SettingsStore.TITLE_PROMPT] = "on disk"

        preferences.putSettings(SAMPLE.copy(themeId = "changed"), persisted = SAMPLE)

        assertEquals("changed", preferences[SettingsStore.THEME_ID])
        assertEquals("on disk", preferences[SettingsStore.TITLE_PROMPT])
    }
}

private fun id(n: Int) = Uuid.parse("00000000-0000-0000-0000-%012d".format(n))

// 每个字段都取了和默认值不同的值
private val SAMPLE = Settings(
    graphEdgeStyles = mapOf("fixture" to mapOf(graphEdgeKey("A", "B") to GraphEdgeStyle(0.75f, true))),
    windowOrder = mapOf("fixture-assistant" to listOf("window-b", "window-a")),
    timelineHiddenWindows = mapOf("fixture-assistant" to setOf("window-a", "window-b")),
    dynamicColor = false,
    themeId = "custom",
    customThemes = listOf(CustomTheme(id = "theme", name = "Theme")),
    developerMode = true,
    infoOsSettings = InfoOsSettings(boldText = true),
    modelRoutingPolicy = ModelRoutingPolicy(version = 3),
    memorySync = mapOf("sample" to MemorySyncPolicy(true, listOf(MemorySyncCategory.LEDGER), 23, 6)),
    memoryUniversePolicies = mapOf("sample" to MemoryUniversePolicy(autoMode = UniverseAutoMode.OFF)),
    memoryUniverseAnalyzerObservations =
    mapOf(
        "sample" to
            listOf(
                PreviousProposalSnapshot(
                    kind = UniverseProposalKind.BIRTH,
                    fingerprint = "fixture",
                    status = "OBSERVING",
                    memberIds = setOf("a", "b"),
                    runsObserved = 2,
                    firstSeenAt = 100L,
                    lastSeenAt = 200L,
                )
            )
    ),
    memoryUniverseEventWatermarks = mapOf("sample" to 123456789L),
    memoryUniverseCalibrationSummaryReadAt = mapOf("sample" to 987654321L),
    memoryUniverseV2 = false,
    memoryUniverseSafeView = true,
    habitatSetting = HabitatSetting(compactObjectLabels = true),
    styleProfile = StyleProfile(warmth = 0.2f, relationshipTone = "close"),
    contextConfiguration = ContextConfiguration(slots = listOf(ContextSlot(id = "sample", content = "sample"))),
    assistantContexts = mapOf(id(20).toString() to ContextConfiguration(
        slots = listOf(ContextSlot(id = "scoped", content = "assistant-specific fixture")),
    )),
    displaySetting = DisplaySetting(userNickname = "me"),
    networkSetting = NetworkSetting(userAgent = "agent"),
    favoriteModels = listOf(id(30)),
    chatModelId = id(1),
    vaultModelPin = "private-model-fixture",
    vaultModelEffort = EffortRange(ReasoningLevel.LOW, ReasoningLevel.HIGH),
    fastModelId = id(2),
    fastModelReasoningLevel = ReasoningLevel.LOW,
    memoryModelId = id(6),
    memoryModelReasoningLevel = ReasoningLevel.HIGH,
    imageGenerationModelId = id(3),
    enableAutoTitle = false,
    titlePrompt = "title",
    translateModeId = id(4),
    translatePrompt = "translate",
    translateThinkingBudget = 1024,
    translateTargetLanguage = "ja",
    enableSuggestion = false,
    suggestionPrompt = "suggestion",
    ocrModelId = id(5),
    ocrPrompt = "ocr",
    enableAutoCompress = false,
    autoCompressThreshold = 0.9f,
    autoCompressTokenThreshold = 75_000,
    enableProactiveCompress = false,
    autoCompressHeadroomTokens = 12_000,
    compressKeepRecentMessages = 17,
    compressionOutputTokens = 24_000,
    compressionSummaryTargetTokens = 1_024,
    assistantId = id(20),
    providers = listOf(ProviderSetting.OpenAI(id = id(31), name = "Provider")),
    assistants = listOf(Assistant(id = id(20), name = "Assistant")),
    assistantTags = listOf(Tag(id = id(7), name = "tag")),
    searchServices = listOf(
        SearchServiceOptions.BingLocalOptions(id = id(21)),
        SearchServiceOptions.BingLocalOptions(id = id(22)),
    ),
    searchCommonOptions = SearchCommonOptions(resultSize = 3),
    searchServiceSelected = 1,
    mcpServers = listOf(McpServerConfig.SseTransportServer(id = id(8), url = "https://example.com/sse")),
    webDavConfig = WebDavConfig(url = "https://dav.example.com"),
    s3Config = S3Config(bucket = "backup"),
    uploadS3Config = S3Config(bucket = "upload"),
    mediaGenerationProviders = listOf(MediaGenerationProviderSetting.OpenAI(id = id(9))),
    ttsProviders = DEFAULT_TTS_PROVIDERS.take(1),
    selectedTTSProviderId = id(10),
    defaultTTSPlaybackSpeed = 1.5f,
    asrProviders = listOf(ASRProviderSetting.OpenAIRealtime(id = id(11))),
    selectedASRProviderId = id(11),
    modeInjections = listOf(PromptInjection.ModeInjection(id = id(14), name = "mode")),
    lorebooks = listOf(Lorebook(id = id(12), name = "lorebook")),
    quickMessages = listOf(QuickMessage(id = id(13), title = "hi")),
    webServerEnabled = true,
    webServerPort = 9090,
    webServerJwtEnabled = true,
    webServerAccessPassword = "secret",
    webServerLocalhostOnly = true,
    backupReminderConfig = BackupReminderConfig(enabled = true),
    autonomousActivityPolicy = AutonomousActivityPolicy(
        enabled = true,
        paused = true,
        heartbeatIntervalMinutes = 90,
        activeStartMinutes = 9 * 60,
        activeEndMinutes = 1 * 60,
        maxActivitiesPerDay = 6,
        allowedKinds = setOf(AutonomousActivityKind.ORGANIZE, AutonomousActivityKind.MAINTAIN),
    ),
    sponsorAlertDismissedAt = 7,
)

private val STORED_KEYS = setOf(
    "dynamic_color",
    "theme_id",
    "custom_themes",
    "display_setting",
    "network_setting",
    "developer_mode",
    "info_os_settings",
    "model_routing_policy",
    "memory_sync",
    "memory_universe_policies",
    "memory_universe_analyzer_observations",
    "memory_universe_event_watermarks",
    "memory_universe_calibration_summary_read_at",
    "memory_universe_v2",
    "memory_universe_safe_view",
    "window_order",
    "timeline_hidden_windows",
    "graph_edge_styles",
    "habitat_setting",
    "favorite_models",
    "chat_model",
    "vault_model_pin",
    "vault_model_effort",
    "fast_model",
    "fast_model_reasoning_level",
    "memory_model",
    "memory_model_reasoning_level",
    "translate_model",
    "enable_suggestion",
    "enable_auto_title",
    "image_generation_model",
    "title_prompt",
    "translation_prompt",
    "translate_thinking_budget",
    "translate_target_language",
    "suggestion_prompt",
    "ocr_model",
    "ocr_prompt",
    "enable_auto_compress",
    "auto_compress_threshold",
    "auto_compress_token_threshold",
    "enable_proactive_compress",
    "auto_compress_headroom_tokens",
    "compress_keep_recent_messages",
    "compression_output_tokens",
    "compression_summary_target_tokens",
    "providers",
    "select_assistant",
    "assistants",
    "assistant_tags",
    "search_services",
    "search_common",
    "search_selected",
    "mcp_servers",
    "webdav_config",
    "s3_config",
    "upload_s3_config",
    "media_generation_providers",
    "tts_providers",
    "selected_tts_provider",
    "default_tts_playback_speed",
    "asr_providers",
    "selected_asr_provider",
    "web_server_enabled",
    "web_server_port",
    "web_server_jwt_enabled",
    "web_server_access_password",
    "web_server_localhost_only",
    "mode_injections",
    "lorebooks",
    "quick_messages",
    "backup_reminder_config",
    "autonomous_activity_policy",
    "style_profile",
    "context_configuration",
    "assistant_contexts",
    "sponsor_alert_dismissed_at",
)
