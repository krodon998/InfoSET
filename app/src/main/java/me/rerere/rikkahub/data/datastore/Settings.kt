package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.asr.ASRProviderSetting
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_OCR_PROMPT
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_SUGGESTION_PROMPT
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_TITLE_PROMPT
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_TRANSLATION_PROMPT
import me.rerere.rikkahub.data.memory.universe.analyzer.PreviousProposalSnapshot
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalyzerParams
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.QuickMessage
import me.rerere.rikkahub.data.model.StyleProfile
import me.rerere.rikkahub.data.model.Tag
import me.rerere.rikkahub.data.opening.OpeningDestination
import me.rerere.rikkahub.data.opening.OpeningPreferences
import me.rerere.rikkahub.data.sync.s3.S3Config
import me.rerere.rikkahub.ui.theme.CustomTheme
import me.rerere.rikkahub.ui.theme.PresetThemes
import me.rerere.search.SearchCommonOptions
import me.rerere.search.SearchServiceOptions
import me.rerere.tts.provider.TTSProviderSetting
import kotlin.uuid.Uuid

@Serializable
data class Settings(
    @Transient
    val init: Boolean = false,
    val dynamicColor: Boolean = true,
    val themeId: String = PresetThemes[0].id,
    val customThemes: List<CustomTheme> = emptyList(),
    val developerMode: Boolean = false,
    val displaySetting: DisplaySetting = DisplaySetting(),
    val networkSetting: NetworkSetting = NetworkSetting(),
    val favoriteModels: List<Uuid> = emptyList(),
    val chatModelId: Uuid = Uuid.random(),
    // Pin the explicit provider, model and endpoint. Never inherit the current chat selection.
    val vaultModelPin: String = "",
    /** Private-model reasoning is independent of ordinary Agent/task routing. */
    val vaultModelEffort: EffortRange? = null,
    val fastModelId: Uuid = Uuid.random(),
    val fastModelReasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
    // 记忆整理用的模型，没设置时用快速模型
    val memoryModelId: Uuid? = null,
    val memoryModelReasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
    /** Versioned allowed-model pools used by Runtime. Existing role model fields remain compatibility defaults. */
    val modelRoutingPolicy: ModelRoutingPolicy = ModelRoutingPolicy(),
    val imageGenerationModelId: Uuid = Uuid.random(),
    val enableAutoTitle: Boolean = true,
    val titlePrompt: String = DEFAULT_TITLE_PROMPT,
    val translateModeId: Uuid = Uuid.random(),
    val translatePrompt: String = DEFAULT_TRANSLATION_PROMPT,
    val translateThinkingBudget: Int = 0,
    // 翻译页的目标语言，存 BCP 47 语言标签
    val translateTargetLanguage: String = "zh-CN",
    val enableSuggestion: Boolean = true,
    val suggestionPrompt: String = DEFAULT_SUGGESTION_PROMPT,
    // 回复结束后上下文占用达到聊天模型上下文窗口的 autoCompressThreshold 时自动压缩历史
    val enableAutoCompress: Boolean = true,
    val autoCompressThreshold: Float = 0.8f,
    // 经济阈值：即使模型窗口很大，原始热历史达到此值也生成检查点
    val autoCompressTokenThreshold: Int = 70_000,
    // Speculative checkpointing has its own job and never claims the conversational slot.
    val enableProactiveCompress: Boolean = true,
    val autoCompressHeadroomTokens: Int = 8_000,
    val compressKeepRecentMessages: Int = 6,
    /** Output is a hard dispatch ceiling; the summary target is a soft content budget. */
    val compressionOutputTokens: Int = 8_192,
    val compressionSummaryTargetTokens: Int = 1_600,
    val ocrModelId: Uuid = Uuid.random(),
    val ocrPrompt: String = DEFAULT_OCR_PROMPT,
    val assistantId: Uuid = DEFAULT_ASSISTANT_ID,
    val providers: List<ProviderSetting> = DEFAULT_PROVIDERS,
    val assistants: List<Assistant> = DEFAULT_ASSISTANTS,
    val assistantTags: List<Tag> = emptyList(),
    val searchServices: List<SearchServiceOptions> = listOf(SearchServiceOptions.DEFAULT),
    val searchCommonOptions: SearchCommonOptions = SearchCommonOptions(),
    val searchServiceSelected: Int = 0,
    val mcpServers: List<McpServerConfig> = emptyList(),
    val webDavConfig: WebDavConfig = WebDavConfig(),
    val s3Config: S3Config = S3Config(),
    // RemoteFileStore 上传临时素材用的桶，和备份的 s3Config 互不影响；items 字段在这里不使用
    val uploadS3Config: S3Config = S3Config(),
    val mediaGenerationProviders: List<MediaGenerationProviderSetting> = emptyList(),
    val ttsProviders: List<TTSProviderSetting> = DEFAULT_TTS_PROVIDERS,
    val selectedTTSProviderId: Uuid = DEFAULT_SYSTEM_TTS_ID,
    val defaultTTSPlaybackSpeed: Float = 1.0f,
    val asrProviders: List<ASRProviderSetting> = emptyList(),
    val selectedASRProviderId: Uuid? = null,
    val modeInjections: List<PromptInjection.ModeInjection> = DEFAULT_MODE_INJECTIONS,
    val lorebooks: List<Lorebook> = emptyList(),
    val quickMessages: List<QuickMessage> = emptyList(),
    val webServerEnabled: Boolean = false,
    val webServerPort: Int = 8080,
    val webServerJwtEnabled: Boolean = false,
    val webServerAccessPassword: String = "",
    val webServerLocalhostOnly: Boolean = false,
    val backupReminderConfig: BackupReminderConfig = BackupReminderConfig(),
    val autonomousActivityPolicy: AutonomousActivityPolicy = AutonomousActivityPolicy(),
    val habitatSetting: HabitatSetting = HabitatSetting(),
    val infoOsSettings: InfoOsSettings = InfoOsSettings(),
    val styleProfile: StyleProfile = StyleProfile(),
    val memorySync: Map<String, MemorySyncPolicy> = emptyMap(),
    val memoryUniversePolicies: Map<String, MemoryUniversePolicy> = emptyMap(),
    val memoryUniverseAnalyzerObservations: Map<String, List<PreviousProposalSnapshot>> = emptyMap(),
    val memoryUniverseEventWatermarks: Map<String, Long> = emptyMap(),
    val memoryUniverseCalibrationSummaryReadAt: Map<String, Long> = emptyMap(),
    val memoryUniverseV2: Boolean = true,
    val memoryUniverseSafeView: Boolean = false,
    val contextConfiguration: ContextConfiguration = ContextConfiguration(),
    val assistantContexts: Map<String, ContextConfiguration> = emptyMap(),
    val sponsorAlertDismissedAt: Int = 0,
    val graphEdgeStyles: Map<String, Map<String, GraphEdgeStyle>> = emptyMap(),
    val windowOrder: Map<String, List<String>> = emptyMap(),
    val timelineHiddenWindows: Map<String, Set<String>> = emptyMap(),
) {
    companion object {
        // 构造一个用于初始化的settings, 但它不能用于保存，防止使用初始值存储
        fun dummy() = Settings(init = true)
    }
}

@Serializable(with = UniverseAutoModeSerializer::class)
enum class UniverseAutoMode {
    OFF,
    SUGGEST,
}

object UniverseAutoModeSerializer : KSerializer<UniverseAutoMode> {
    override val descriptor =
        PrimitiveSerialDescriptor("UniverseAutoMode", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: UniverseAutoMode) {
        encoder.encodeString(value.name)
    }

    override fun deserialize(decoder: Decoder): UniverseAutoMode {
        val raw = decoder.decodeString()
        return UniverseAutoMode.entries.firstOrNull { it.name == raw.uppercase() }
            ?: UniverseAutoMode.SUGGEST
    }
}

@Serializable
enum class AmbientMotion {
    AUTO,
    OFF,
}

@Serializable
data class MemoryUniversePolicy(
    val autoMode: UniverseAutoMode = UniverseAutoMode.SUGGEST,
    val calibrationUntil: Long? = null,
    val analyzer: UniverseAnalyzerParams = UniverseAnalyzerParams(),
    val manualHoldDays: Int = 30,
    val proposalTtlDays: Int = 21,
    val rejectionCooldownDays: Int = 60,
    val eventsEnabled: Boolean = true,
    val ambientMotion: AmbientMotion = AmbientMotion.AUTO,
)

@Serializable
enum class AutonomousActivityKind {
    PLAY,
    ORGANIZE,
    CREATE,
    MAINTAIN,
}

@Serializable
data class AutonomousActivityPolicy(
    /** Master switch. Runtime stays silent while disabled. */
    val enabled: Boolean = false,
    /** A persisted pause chosen by Aire or the user; it survives restarts. */
    val paused: Boolean = false,
    /** Heartbeat is only an internal opportunity to act, never an Android notification cadence. */
    val heartbeatIntervalMinutes: Int = 120,
    /** Local wall-clock active window; end <= start means the window crosses midnight. */
    val activeStartMinutes: Int = 8 * 60,
    val activeEndMinutes: Int = 23 * 60,
    /** Completed autonomous activities and a separate cap on model wake opportunities. Rest does not count as a completed action. */
    val maxActivitiesPerDay: Int = 4,
    val allowedKinds: Set<AutonomousActivityKind> = AutonomousActivityKind.entries.toSet(),
)

@Serializable
data class HabitatSetting(
    val compactObjectLabels: Boolean = false,
    val showObjectSourceStatus: Boolean = true,
    val journalShowSummaries: Boolean = true,
    val journalShowPeriodComparison: Boolean = true,
)

@Serializable
enum class InfoSetMode {
    OS,
    SOFTWARE,
    GAME,
}

@Serializable
data class InfoOsSettings(
    val decorativeAvatarUri: String = "",
    val automaticUpdates: AutomaticUpdates = AutomaticUpdates.WIFI_ONLY,
    val automaticAppearance: Boolean = false,
    val lightAppearanceMinutes: Int = 7 * 60,
    val darkAppearanceMinutes: Int = 22 * 60,
    val boldText: Boolean = false,
    /** Presentation modes available from the converter/opening. Old installs default to all three. */
    val enabledModes: Set<InfoSetMode> = InfoSetMode.entries.toSet(),
    val homeGrid: HomeGrid = HomeGrid.FOUR_BY_SEVEN,
    val armillaryExpanded: Boolean = false,
    val layoutLocked: Boolean = false,
    /**
     * The desktop is a persisted operating-system surface rather than a projection of the
     * current app registry. Empty means an older backup which still needs a one-time bootstrap.
     */
    val desktopPages: List<InfoOsDesktopPage> = emptyList(),
    val knownDesktopAppIds: List<String> = emptyList(),
    val desktopFolders: List<InfoOsDesktopFolder> = emptyList(),
    val minusOneItems: List<InfoOsDesktopItem> = emptyList(),
    val largeAppIcons: Boolean = false,
    val newAppPlacement: NewAppPlacement = NewAppPlacement.HOME_AND_DRAWER,
    val dockVisible: Boolean = false,
    val dockShowsAppDrawer: Boolean = true,
    val dockShowsSuggestions: Boolean = true,
    val dockScale: Float = 1f,
    val homeBadges: Boolean = true,
    val dockBadges: Boolean = true,
    val dockMaterial: DockMaterial = DockMaterial.LIQUID_GLASS,
    val dockTransparencyPercent: Int = 50,
    val dockEffectStrengthPercent: Int = 50,
    val wallpapers: List<InfoOsWallpaper> = emptyList(),
    val activeWallpaperId: String = "",
    val notifications: Map<String, InfoOsNotificationPreference> = defaultInfoOsNotifications(),
    val passcodeSalt: String = "",
    val passcodeHash: String = "",
    val fingerprintEnabled: Boolean = false,
    val requirePasscode: RequirePasscode = RequirePasscode.IMMEDIATELY,
    val requirePasscodeAfterMinutes: Int = 5,
    val lastLeftAtEpochMillis: Long = 0L,
    val dismissedUpdateVersion: String = "",
    /**
     * Per-actor, per-App search navigation state. Search results and business content are never
     * copied here; every App continues to query its own canonical repository or navigation catalog.
     */
    val appLocalSearchStates: List<AppLocalSearchState> = emptyList(),
    val opening: OpeningPreferences = OpeningPreferences(),
)

fun InfoOsSettings.effectiveModes(): Set<InfoSetMode> =
    enabledModes.ifEmpty { InfoSetMode.entries.toSet() }

fun OpeningDestination.infoSetMode(): InfoSetMode = when (this) {
    OpeningDestination.OS -> InfoSetMode.OS
    OpeningDestination.SOFTWARE -> InfoSetMode.SOFTWARE
    OpeningDestination.WORLD -> InfoSetMode.GAME
}

fun InfoSetMode.openingDestination(): OpeningDestination = when (this) {
    InfoSetMode.OS -> OpeningDestination.OS
    InfoSetMode.SOFTWARE -> OpeningDestination.SOFTWARE
    InfoSetMode.GAME -> OpeningDestination.WORLD
}

fun Set<InfoSetMode>.defaultOpeningDestination(): OpeningDestination = when {
    InfoSetMode.SOFTWARE in this -> OpeningDestination.SOFTWARE
    InfoSetMode.OS in this -> OpeningDestination.OS
    else -> OpeningDestination.WORLD
}

/**
 * Mode availability is one persisted fact shared by Home & Dock settings and the opening converter.
 * The final enabled mode cannot be removed.
 */
fun InfoOsSettings.withModeEnabled(mode: InfoSetMode, enabled: Boolean): InfoOsSettings {
    val current = effectiveModes()
    val next = if (enabled) current + mode else current - mode
    if (next.isEmpty() || next == current) return this
    val nextOpening = opening.directMode?.let { destination ->
        if (destination.infoSetMode() !in next) {
            opening.copy(directMode = next.defaultOpeningDestination())
        } else {
            opening
        }
    } ?: opening
    return copy(enabledModes = next, opening = nextOpening)
}

@Serializable
data class AppLocalSearchState(
    val actorId: String,
    val appId: String,
    val query: String = "",
    val mode: String = "",
    val anchorKey: String? = null,
    val updatedAt: Long = 0L,
)

@Serializable
enum class AutomaticUpdates { WIFI_ONLY, MANUAL }

@Serializable
enum class HomeGrid(val columns: Int, val dockRows: Int) {
    FOUR_BY_SIX(4, 6),
    FOUR_BY_SEVEN(4, 7),
    FIVE_BY_NINE(5, 9);

    fun homeRows(dockVisible: Boolean): Int = dockRows + if (dockVisible) 0 else 1
}

@Serializable
enum class NewAppPlacement { DRAWER_ONLY, HOME_AND_DRAWER }

@Serializable
enum class FolderCoverSize(val columns: Int, val rows: Int) {
    ONE_BY_ONE(1, 1),
    TWO_BY_TWO(2, 2),
}

@Serializable
enum class FolderGrid(val columns: Int, val rows: Int) {
    THREE_BY_THREE(3, 3),
    THREE_BY_FOUR(3, 4),
    FOUR_BY_FOUR(4, 4),
}

@Serializable
data class InfoOsDesktopFolder(
    val id: String,
    val name: String,
    val appIds: List<String> = emptyList(),
    val coverSize: FolderCoverSize = FolderCoverSize.ONE_BY_ONE,
    val expandedGrid: FolderGrid = FolderGrid.THREE_BY_THREE,
)

@Serializable
enum class InfoOsDesktopItemKind { APP, FOLDER, WIDGET }

@Serializable
data class InfoOsDesktopItem(
    val id: String,
    val kind: InfoOsDesktopItemKind,
    /** App id, folder id, or widget registry id according to [kind]. */
    val targetId: String,
    val spanColumns: Int = 1,
    val spanRows: Int = 1,
)

@Serializable
data class InfoOsDesktopPage(
    val id: String,
    val items: List<InfoOsDesktopItem> = emptyList(),
)

@Serializable
enum class DockMaterial { FROSTED_GLASS, LIQUID_GLASS }

@Serializable
enum class RequirePasscode { IMMEDIATELY, AFTER_MINUTES }

@Serializable
data class InfoOsWallpaper(
    val id: String,
    val lockUri: String = "",
    val homeUri: String = "",
    val lockScale: Float = 1f,
    val lockOffsetX: Float = 0f,
    val lockOffsetY: Float = 0f,
    val homeScale: Float = 1f,
    val homeOffsetX: Float = 0f,
    val homeOffsetY: Float = 0f,
)

@Serializable
data class InfoOsNotificationPreference(
    val enabled: Boolean = true,
    val lockScreen: Boolean = true,
    val floating: Boolean = true,
    val badge: Boolean = true,
    val showDetails: Boolean = true,
    /** App-internal categories. They never mutate Android NotificationChannel state. */
    val categories: Map<String, Boolean> = emptyMap(),
    /** Last explicit read time for the app-internal notification list. */
    val lastSeenAt: Long = 0L,
) {
    fun categoryEnabled(key: String): Boolean = categories[key] ?: true
}

private fun defaultInfoOsNotifications() = mapOf(
    "chat" to InfoOsNotificationPreference(),
    "memory" to InfoOsNotificationPreference(),
    "mailbox" to InfoOsNotificationPreference(),
    "now" to InfoOsNotificationPreference(),
    "habitat" to InfoOsNotificationPreference(),
    "settings" to InfoOsNotificationPreference(),
)

@Serializable
data class NetworkSetting(
    val userAgent: String = "",
    val proxyUrl: String = "",
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val enableAutoRetry: Boolean = true,
)

@Serializable
enum class ChatFontFamily {
    @SerialName("default")
    DEFAULT,

    @SerialName("serif")
    SERIF,

    @SerialName("monospace")
    MONOSPACE,

    @SerialName("custom")
    CUSTOM,
}

@Serializable
enum class BackgroundEffectType {
    @SerialName("blur")
    BLUR,

    @SerialName("glass")
    GLASS,
}

@Serializable
enum class ConversationSortOrder {
    @SerialName("update_time")
    UPDATE_TIME,

    @SerialName("create_time")
    CREATE_TIME,
}

/** Read old JSON booleans in both DataStore and imported settings. Only write the enum name. */
internal object AssistantMessageBreakModeSerializer : KSerializer<AssistantMessageBreakMode> {
    override val descriptor = PrimitiveSerialDescriptor("AssistantMessageBreakMode", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: AssistantMessageBreakMode) = encoder.encodeString(value.name)

    override fun deserialize(decoder: Decoder): AssistantMessageBreakMode {
        val value = if (decoder is JsonDecoder) {
            decoder.decodeJsonElement().jsonPrimitive.content
        } else {
            decoder.decodeString()
        }
        return when (value) {
            "false", "true" -> AssistantMessageBreakMode.fromLegacy(value == "true")
            else -> AssistantMessageBreakMode.entries.firstOrNull { it.name == value } ?: AssistantMessageBreakMode.OFF
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DisplaySetting(
    val userAvatar: Avatar = Avatar.Dummy,
    val userNickname: String = "",
    val showUserAvatar: Boolean = true,
    val showAssistantBubble: Boolean = true,
    val splitAssistantBubbleByParagraph: Boolean = false,
    @JsonNames("enableAssistantMessageBreaks")
    @Serializable(with = AssistantMessageBreakModeSerializer::class)
    val assistantMessageBreakMode: AssistantMessageBreakMode = AssistantMessageBreakMode.MODEL_AUTHORED,
    val messageBreakMaxSegments: Int = 3,
    val bubbleOpacity: Float = 1.0f,
    val showModelIcon: Boolean = true,
    val showModelName: Boolean = true,
    val showDateTimeInMessage: Boolean = false,
    val showTokenUsage: Boolean = true,
    val showThinkingContent: Boolean = true,
    val autoCloseThinking: Boolean = true,
    val updateCheckDisabledUntilEpochMillis: Long = 0L,
    val showMessageJumper: Boolean = true,
    val messageJumperOnLeft: Boolean = false,
    val fontSizeRatio: Float = 1.0f,
    val enableMessageGenerationHapticEffect: Boolean = false,
    val skipCropImage: Boolean = true,
    val enableNotificationOnMessageGeneration: Boolean = false,
    val enableLiveUpdateNotification: Boolean = false,
    val enableFloatingChatWindow: Boolean = false,
    val codeBlockAutoWrap: Boolean = false,
    // Earlier builds serialized the old code-only default even when untouched.
    @SerialName("collapseLongText")
    val codeBlockAutoCollapse: Boolean = true,
    val showLineNumbers: Boolean = false,
    val ttsOnlyReadQuoted: Boolean = false,
    val ttsOnlyReadOutsideBrackets: Boolean = false,
    val autoPlayTTSAfterGeneration: Boolean = false,
    val voiceModeListenWhileReplying: Boolean = true,
    val pasteLongTextAsFile: Boolean = false,
    val pasteLongTextThreshold: Int = 1000,
    val sendOnEnter: Boolean = false,
    val enableAutoScroll: Boolean = true,
    val enableLatexRendering: Boolean = true,
    val enableQuoteHighlight: Boolean = false,
    val enableBlurEffect: Boolean = false,
    val backgroundEffectType: BackgroundEffectType = BackgroundEffectType.BLUR,
    val chatFontFamily: ChatFontFamily = ChatFontFamily.DEFAULT,
    val chatCustomFontPath: String = "",
    val chatCustomFontName: String = "",
    val enableVolumeKeyScroll: Boolean = false,
    val volumeKeyScrollRatio: Float = 1.0f,
    val conversationSortOrder: ConversationSortOrder = ConversationSortOrder.UPDATE_TIME,
    // Existing installations that turned off thinking content start with the reasoning row hidden.
    val hideThinkingProcess: Boolean = !showThinkingContent,
    val liquidGlassBubbles: Boolean = true,
    val glassLab: GlassLab = GlassLab(),
    val skyParallax: Boolean = true,
)

@Serializable
data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val path: String = "rikkahub_backups",
    val items: List<BackupItem> = listOf(
        BackupItem.DATABASE,
        BackupItem.FILES
    ),
) {
    @Serializable
    enum class BackupItem {
        DATABASE,
        FILES,
    }
}

@Serializable
data class BackupReminderConfig(
    val enabled: Boolean = false,
    val intervalDays: Int = 7,
    val lastBackupTime: Long = 0L,
)
