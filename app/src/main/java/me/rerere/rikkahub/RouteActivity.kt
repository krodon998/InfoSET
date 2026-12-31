package me.rerere.rikkahub

import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import me.rerere.rikkahub.ui.components.ui.noticeLens
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import me.rerere.rikkahub.ui.pages.software.pageTravel
import me.rerere.rikkahub.ui.pages.software.setAxisTravelBack
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import me.rerere.rikkahub.ui.context.QuietInteractionHaptics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.datastore.InfoSetMode
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.defaultOpeningDestination
import me.rerere.rikkahub.data.datastore.effectiveModes
import me.rerere.rikkahub.data.datastore.infoSetMode
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker
import me.rerere.rikkahub.data.db.MigrationState
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.model.ApprovalAddress
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.model.narrationMain
import me.rerere.rikkahub.data.model.softwarePrimaryConversationId
import me.rerere.rikkahub.data.opening.OpeningDestination
import me.rerere.rikkahub.data.opening.OpeningDisplayFrequency
import me.rerere.rikkahub.data.opening.OpeningSceneResolver
import me.rerere.rikkahub.data.opening.shouldShowOpening
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.MediaCreationRepository
import me.rerere.rikkahub.data.repository.NavigationOriginRepository
import me.rerere.rikkahub.service.AppDiagnosticCenter
import me.rerere.rikkahub.service.MediaCreationForegroundService
import me.rerere.rikkahub.ui.activity.SafeModeActivity
import me.rerere.rikkahub.ui.components.message.LocalOpenChatMoment
import me.rerere.rikkahub.ui.components.message.LocalOpenChatLetter
import me.rerere.rikkahub.ui.components.message.LocalOpenChatObject
import me.rerere.ai.ui.UIMessageAnnotation.ChatObjectReference
import me.rerere.rikkahub.data.repository.sourceRefOrNull
import me.rerere.rikkahub.ui.components.ui.ErrorCardsDisplay
import me.rerere.rikkahub.ui.components.ui.TTSController
import me.rerere.rikkahub.ui.context.LocalASRState
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalSharedTransitionScope
import me.rerere.rikkahub.ui.context.LocalTTSState
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.context.isPresentationRoot
import me.rerere.rikkahub.ui.context.rebuiltCrossAppStack
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.ui.hooks.rememberCustomAsrState
import me.rerere.rikkahub.ui.hooks.rememberCustomTtsState
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import me.rerere.rikkahub.ui.pages.assistant.AssistantPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantBasicPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantDetailPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantExtensionsPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantLocalToolPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantMcpPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantMemoryPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantPromptPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantRequestPage
import me.rerere.rikkahub.ui.pages.backup.BackupPage
import me.rerere.rikkahub.ui.pages.chat.ChatBranchDrafts
import me.rerere.rikkahub.ui.pages.chat.ChatPage
import me.rerere.rikkahub.ui.floating.FloatingApproval
import me.rerere.rikkahub.ui.pages.chat.ChatSettingsPage
import me.rerere.rikkahub.ui.pages.debug.DebugPage
import me.rerere.rikkahub.ui.pages.desktop.InfoSetDesktopPage
import me.rerere.rikkahub.ui.pages.desktop.InfoSetLockScreenPage
import me.rerere.rikkahub.ui.pages.extensions.ExtensionsPage
import me.rerere.rikkahub.ui.pages.extensions.PromptPage
import me.rerere.rikkahub.ui.pages.extensions.QuickMessagesPage
import me.rerere.rikkahub.ui.pages.extensions.skills.SkillDetailPage
import me.rerere.rikkahub.ui.pages.extensions.skills.SkillsPage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceDetailPage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceFileEditorPage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspacePage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceSshEditorPage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceTerminalPage
import me.rerere.rikkahub.ui.pages.favorite.FavoritePage
import me.rerere.rikkahub.ui.pages.history.HistoryPage
import me.rerere.rikkahub.ui.pages.home.ActivityDetailPage
import me.rerere.rikkahub.ui.pages.home.ActivityJournalPage
import me.rerere.rikkahub.ui.pages.home.DaddyHomePage
import me.rerere.rikkahub.ui.pages.imggen.ImageGenPage
import me.rerere.rikkahub.ui.pages.log.LogPage
import me.rerere.rikkahub.ui.pages.mailbox.MailboxLetterPage
import me.rerere.rikkahub.ui.pages.mailbox.MailboxPage
import me.rerere.rikkahub.ui.pages.mailbox.MailboxSettingsPage
import me.rerere.rikkahub.ui.pages.mediacreation.MediaCreationPage
import me.rerere.rikkahub.ui.pages.mediacreation.MediaCreationSessionsPage
import me.rerere.rikkahub.ui.pages.memory.MemoryFilePage
import me.rerere.rikkahub.ui.pages.memory.MemoryRecallInspectorPage
import me.rerere.rikkahub.ui.pages.navigation.CrossAppRoutePage
import me.rerere.rikkahub.ui.pages.reading.ReadingBookPage
import me.rerere.rikkahub.ui.pages.reading.ReadingSettingsPage
import me.rerere.rikkahub.ui.pages.reading.ReadingShelfPage
import me.rerere.rikkahub.ui.pages.search.SearchPage
import me.rerere.rikkahub.ui.pages.setting.AutonomousActivitySettingsPage
import me.rerere.rikkahub.ui.pages.setting.ContextWorkbenchPage
import me.rerere.rikkahub.ui.pages.setting.CrossAppOperationPage
import me.rerere.rikkahub.ui.pages.setting.InfoOsSettingsPage
import me.rerere.rikkahub.ui.pages.setting.ObjectReferencePage
import me.rerere.rikkahub.ui.pages.setting.RecoverySchedulerPage
import me.rerere.rikkahub.ui.pages.setting.SettingAboutPage
import me.rerere.rikkahub.ui.pages.setting.SettingDonatePage
import me.rerere.rikkahub.ui.pages.setting.SettingFilesPage
import me.rerere.rikkahub.ui.pages.setting.SettingMcpDetailPage
import me.rerere.rikkahub.ui.pages.setting.SettingMcpPage
import me.rerere.rikkahub.ui.pages.setting.SettingMediaPage
import me.rerere.rikkahub.ui.pages.setting.SettingMediaProviderDetailPage
import me.rerere.rikkahub.ui.pages.setting.SettingModelPage
import me.rerere.rikkahub.ui.pages.setting.SettingModelRoutingPage
import me.rerere.rikkahub.ui.pages.setting.SettingPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesGeneralPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesNetworkPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesNotificationPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesThemePage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesUIPage
import me.rerere.rikkahub.ui.pages.setting.SettingProviderDetailPage
import me.rerere.rikkahub.ui.pages.setting.SettingProviderPage
import me.rerere.rikkahub.ui.pages.setting.SettingSearchDetailPage
import me.rerere.rikkahub.ui.pages.setting.SettingSearchPage
import me.rerere.rikkahub.ui.pages.setting.SettingSpeechPage
import me.rerere.rikkahub.ui.pages.setting.SettingThemePage
import me.rerere.rikkahub.ui.pages.setting.SettingWebPage
import me.rerere.rikkahub.ui.pages.setting.SourceMigrationPage
import me.rerere.rikkahub.ui.pages.share.handler.ShareHandlerPage
import me.rerere.rikkahub.ui.pages.software.ConverterOpening
import me.rerere.rikkahub.ui.pages.software.MomentDetailPage
import me.rerere.rikkahub.ui.pages.software.MomentPage
import me.rerere.rikkahub.ui.pages.software.NavObjectContinuity
import me.rerere.rikkahub.ui.pages.software.ObservationRoute
import me.rerere.rikkahub.ui.pages.software.SetAxis
import me.rerere.rikkahub.ui.pages.software.SetAxisFrame
import me.rerere.rikkahub.ui.pages.software.SetDirectoryPage
import me.rerere.rikkahub.ui.pages.software.SoftwareHomePage
import me.rerere.rikkahub.ui.pages.software.SoftwareRouteTheme
import me.rerere.rikkahub.ui.pages.software.selectedSetMemoryLibrary
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.LocalHabitatNight
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.pages.stats.RuntimeTaskCostPage
import me.rerere.rikkahub.ui.pages.stats.StatsPage
import me.rerere.rikkahub.ui.pages.translator.TranslatorPage
import me.rerere.rikkahub.ui.pages.webview.WebViewPage
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import me.rerere.rikkahub.ui.theme.RikkahubTheme
import me.rerere.rikkahub.utils.CrashHandler
import me.rerere.rikkahub.utils.openUsageAccessSettings
import me.rerere.ui.toast.Toaster
import me.rerere.ui.toast.rememberToasterState
import me.rerere.workspace.WorkspaceStorageArea
import okhttp3.OkHttpClient
import org.koin.android.ext.android.inject
import org.koin.compose.koinInject
import kotlin.uuid.Uuid
import android.graphics.Color as AndroidColor

private const val TAG = "RouteActivity"
private const val ACTION_FLOATING_CONVERSATION = "com.infoset.app.action.FLOATING_CONVERSATION"
private const val ACTION_TRANSLATE = "com.infoset.app.action.TRANSLATE"
private const val ACTION_MEDIA_CREATION = "com.infoset.app.action.MEDIA_CREATION"
private const val EXTRA_CONVERSATION_ID = "conversationId"
private const val EXTRA_REQUEST_NODE = "request.nodeId"
private const val EXTRA_REQUEST_MESSAGE = "request.messageId"
private const val EXTRA_REQUEST_PART = "request.partId"
private const val OPENING_LAST_SHOWN_DATE = "infoset.opening.lastShownDate"
private const val CHAT_SURFACE = "infoset.chatSurface"

/** 打开指定会话的聊天页 */
fun conversationIntent(context: Context, conversationId: String): Intent =
    Intent(context, RouteActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_CONVERSATION_ID, conversationId)
    }

internal fun floatingConversationIntent(
    context: Context,
    conversationId: String,
    request: FloatingApproval? = null,
): Intent = if (request == null) {
    conversationIntent(context, conversationId).setAction(ACTION_FLOATING_CONVERSATION)
} else {
    approvalIntent(context, ApprovalAddress(Uuid.parse(conversationId), request.nodeId, request.messageId, request.partId))
}

internal fun approvalIntent(context: Context, target: ApprovalAddress): Intent =
    conversationIntent(context, target.conversation.toString()).apply {
        action = ACTION_FLOATING_CONVERSATION
        // PendingIntent equality ignores extras. Prevent collisions between windows or siblings.
        data = android.net.Uri.Builder().scheme("infoset").authority("approval")
            .appendPath(target.conversation.toString()).appendPath(target.node.toString())
            .appendPath(target.message.toString()).appendPath(target.part.toString()).build()
        putExtra(EXTRA_REQUEST_NODE, target.node.toString())
        putExtra(EXTRA_REQUEST_MESSAGE, target.message.toString())
        putExtra(EXTRA_REQUEST_PART, target.part.toString())
    }

internal fun Intent.chatDestination(): Screen.Chat? {
    fun uuid(extra: String): String? = getStringExtra(extra)?.let { raw -> runCatching { Uuid.parse(raw).toString() }.getOrNull() }
    val chat = uuid(EXTRA_CONVERSATION_ID) ?: return null
    if (action != ACTION_FLOATING_CONVERSATION || !hasExtra(EXTRA_REQUEST_PART)) return Screen.Chat(chat)
    return Screen.Chat(
        id = chat,
        nodeId = uuid(EXTRA_REQUEST_NODE),
        messageId = uuid(EXTRA_REQUEST_MESSAGE),
        partId = uuid(EXTRA_REQUEST_PART),
        requestToken = Uuid.random().toString(),
    )
}

class RouteActivity : ComponentActivity() {
    private val okHttpClient by inject<OkHttpClient>()
    private val settingsStore by inject<SettingsStore>()
    private val mediaCreationRepository by inject<MediaCreationRepository>()
    private var navStack: MutableList<NavKey>? = null
    private val pendingIntents = ArrayDeque<Intent>()
    private var openSoftwareChat: ((Screen.Chat) -> Unit)? = null
    private var floatingEntryRequested by mutableStateOf(false)
    private var shellUnlocked = false

    // Volume key listener registry — last registered handler wins
    internal val volumeKeyListeners = mutableListOf<(isVolumeUp: Boolean) -> Boolean>()

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val isVolumeUp = when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> true
                KeyEvent.KEYCODE_VOLUME_DOWN -> false
                else -> return super.dispatchKeyEvent(event)
            }
            if (volumeKeyListeners.lastOrNull()?.invoke(isVolumeUp) == true) return true
        }
        return super.dispatchKeyEvent(event)
    }

    private var darkStatusBarIcons: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.auto(
            AndroidColor.TRANSPARENT,
            AndroidColor.TRANSPARENT
        ) { resources ->
            darkStatusBarIcons?.not()
                ?: ((resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES)
        })
        disableNavigationBarContrast()
        super.onCreate(savedInstanceState)
        if (CrashHandler.hasCrashed(this)) {
            startActivity(Intent(this, SafeModeActivity::class.java))
            finish()
            return
        }
        if (savedInstanceState == null) {
            handleIntent(intent)
        }
        setContent {
            RikkahubTheme {
                setSingletonImageLoaderFactory { context ->
                    ImageLoader.Builder(context)
                        .crossfade(true)
                        .components {
                            add(
                                OkHttpNetworkFetcherFactory(
                                    callFactory = { okHttpClient },
                                    cacheStrategy = { CacheControlCacheStrategy() },
                                )
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                add(AnimatedImageDecoder.Factory())
                            } else {
                                add(GifDecoder.Factory())
                            }
                            add(SvgDecoder.Factory(scaleToDensity = true))
                        }
                        .build()
                }
                val platformHaptics = LocalHapticFeedback.current
                // Confirmed survey G39: no tactile ticks on ordinary touch or navigation.
                // Retain the separate, explicitly enabled message-generation setting.
                val interactionHaptics = remember(platformHaptics) {
                    QuietInteractionHaptics(platformHaptics)
                }
                CompositionLocalProvider(LocalHapticFeedback provides interactionHaptics) {
                    Box(Modifier.fillMaxSize()) {
                        AppRoutes()
                        me.rerere.rikkahub.web.ProjectionBadge()
                    }
                }
            }
        }
    }

    private fun disableNavigationBarContrast() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onPause() {
        me.rerere.rikkahub.web.ForegroundProjection.stop()
        super.onPause()
    }

    override fun onStop() {
        if (shellUnlocked) {
            val leftAt = System.currentTimeMillis()
            lifecycleScope.launch {
                settingsStore.update { settings ->
                    settings.copy(
                        infoOsSettings = settings.infoOsSettings.copy(lastLeftAtEpochMillis = leftAt)
                    )
                }
            }
        }
        super.onStop()
    }

    private fun handleIntent(intent: Intent) {
        if (intent.data?.scheme == "infoset" && intent.data?.host == "vault-return") return
        if (!shellUnlocked) {
            if (intent.action == ACTION_FLOATING_CONVERSATION) floatingEntryRequested = true
            pendingIntents.addLast(intent)
            return
        }
        val backStack = navStack ?: run {
            // Compose 尚未创建导航栈，待就绪后处理。
            pendingIntents.addLast(intent)
            return
        }
        val destination = when (intent.action) {
            ACTION_TRANSLATE -> Screen.Translator
            ACTION_MEDIA_CREATION -> {
                openNewMediaCreation(backStack)
                null
            }
            Intent.ACTION_SEND -> Screen.ShareHandler(
                text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(),
                streamUri = intent.getStringExtra(Intent.EXTRA_STREAM),
            )
            Intent.ACTION_PROCESS_TEXT -> Screen.ShareHandler(
                text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty(),
            )
            else -> mediaCreationDestination(intent)
                ?: intent.chatDestination()
        }
        if (destination is Screen.Chat && intent.action == ACTION_FLOATING_CONVERSATION) {
            openSoftwareChat?.let { open ->
                open(destination)
                return
            }
        }
        if (destination != null && backStack.lastOrNull() != destination) {
            backStack.add(destination)
        }
    }

    private fun drainPendingIntents() {
        while (shellUnlocked && pendingIntents.isNotEmpty()) {
            handleIntent(pendingIntents.removeFirst())
        }
    }

    // 快捷方式没有指定会话，打开一个空会话
    private fun openNewMediaCreation(backStack: MutableList<NavKey>) {
        lifecycleScope.launch {
            val destination = Screen.MediaCreation(mediaCreationRepository.newSession().id.toString())
            if (backStack.lastOrNull() != destination) backStack.add(destination)
        }
    }

    // 媒体创作的通知带着会话 ID，点击后直接打开那个会话
    private fun mediaCreationDestination(intent: Intent): Screen? {
        val sessionId = intent.getStringExtra(MediaCreationForegroundService.EXTRA_MEDIA_SESSION_ID) ?: return null
        return runCatching { Uuid.parse(sessionId) }.getOrNull()?.let { Screen.MediaCreation(it.toString()) }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun AppRoutes() {
        val toastState = rememberToasterState()
        val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
        val tts = rememberCustomTtsState()
        val generatedSpeech = me.rerere.rikkahub.ui.components.message.rememberGeneratedSpeechPlayer(tts::stop)
        LaunchedEffect(tts, generatedSpeech) {
            tts.isSpeaking.collect { speaking -> if (speaking) generatedSpeech.close() }
        }
        val asr = rememberCustomAsrState()
        val eventBus = koinInject<AppEventBus>()
        val diagnosticCenter = koinInject<AppDiagnosticCenter>()
        val diagnostics by diagnosticCenter.errors.collectAsStateWithLifecycle()
        val navigationOriginRepository = koinInject<NavigationOriginRepository>()
        val migrationState by DatabaseMigrationTracker.state.collectAsStateWithLifecycle()

        val initialChatScreen = remember {
            val primaryChatId = readStringPreference("infoset.primaryConversationId")
                ?: readStringPreference("lastConversationId")
                ?: Uuid.random().toString()
            writeStringPreference("infoset.primaryConversationId", primaryChatId)
            Screen.Chat(id = primaryChatId)
        }

        val enabledModes = settings.infoOsSettings.effectiveModes()
        val shellStack = rememberNavBackStack(Screen.LockScreen)
        val inSet = shellStack.contains(Screen.SoftwareHome)
        var axis by rememberSaveable(inSet) { mutableStateOf(SetAxis.HOME) }
        var axisOrigin by rememberSaveable(inSet) { mutableStateOf<SetAxis?>(null) }
        var axisMotionOrigin by remember(inSet) { mutableStateOf<SetAxis?>(null) }
        fun travelToAxis(target: SetAxis, returnTo: SetAxis? = null) {
            if (target == axis) {
                axisOrigin = returnTo
                return
            }
            axisMotionOrigin = axis
            axisOrigin = returnTo
            axis = target
        }
        fun returnFromAxis() {
            travelToAxis(axisOrigin ?: SetAxis.HOME)
        }
        val selectedMemoryLibrary = settings.selectedSetMemoryLibrary()
        val stacks = buildMap {
            put(SetAxis.HOME, shellStack)
            if (inSet) {
                val chatStack = rememberNavBackStack(Screen.SoftwareHome, Screen.SetChatStart)
                val memoryRoot = Screen.AssistantMemory(settings.assistantId.toString())
                val memoryStack = rememberNavBackStack(Screen.SoftwareHome, memoryRoot)
                var owner by rememberSaveable { mutableStateOf(settings.assistantId.toString()) }
                val libraryKey = selectedMemoryLibrary
                var library by rememberSaveable { mutableStateOf(libraryKey) }
                LaunchedEffect(settings.assistantId, libraryKey) {
                    val changedOwner = owner != settings.assistantId.toString()
                    fun resetOwnedRoot(stack: MutableList<NavKey>, root: NavKey) {
                        val keepFrom = if (Screen.Assistant in stack) {
                            stack.indexOfFirst { it == Screen.Setting || it == Screen.Assistant }
                        } else {
                            -1
                        }
                        val managing = if (keepFrom < 0) emptyList() else stack.drop(keepFrom)
                        stack.clear()
                        stack.addAll(listOf(Screen.SoftwareHome, root) + managing)
                    }
                    if (changedOwner) resetOwnedRoot(chatStack, Screen.SetChatStart)
                    if (changedOwner || library != libraryKey) resetOwnedRoot(memoryStack, memoryRoot)
                    owner = settings.assistantId.toString()
                    library = libraryKey
                }
                put(SetAxis.CHAT, chatStack)
                put(SetAxis.MEMORY, memoryStack)
                val habitatStack = rememberNavBackStack(Screen.SoftwareHome, Screen.Habitat)
                LaunchedEffect(habitatStack) {
                    if (habitatStack.getOrNull(1) == Screen.DaddyHome) habitatStack[1] = Screen.Habitat
                }
                put(SetAxis.CORE, habitatStack)
                put(SetAxis.ARMILLARY, rememberNavBackStack(Screen.SoftwareHome, Screen.SetArmillary))
            }
        }
        val backStack = stacks.getValue(axis)
        // A dock can reopen a nested stack. Only its first destination belongs to the dock switch.
        val axisDestination = remember(axis, axisMotionOrigin) { backStack.lastOrNull() }
        val narrationDrafts = androidx.lifecycle.viewmodel.compose.viewModel<ChatBranchDrafts>(
            viewModelStoreOwner = this@RouteActivity,
        )
        var pendingMomentIds by remember(inSet, settings.assistantId) {
            mutableStateOf(emptyList<String>())
        }
        var pendingLetters by remember(inSet, settings.assistantId) {
            mutableStateOf(emptyMap<String, String>())
        }
        var pendingObjects by remember(inSet, settings.assistantId) {
            mutableStateOf(emptyList<ChatObjectReference>())
        }
        fun returnToNarration(
            postId: String? = null,
            letter: Pair<String, String>? = null,
            objectShare: ChatObjectReference? = null,
        ) {
            if (!inSet || backStack !== stacks[axis] ||
                settingsStore.settingsFlow.value.assistantId != settings.assistantId
            ) return
            val source = backStack.lastOrNull()
            if (postId != null) {
                if (source !is Screen.SoftwareMoment || source.postId != postId || postId.isBlank()) return
                if (postId !in pendingMomentIds) pendingMomentIds = pendingMomentIds + postId
            } else if (letter != null) {
                if (source !is Screen.MailboxLetter && source !is Screen.MailboxSettings) return
                pendingLetters = pendingLetters + letter
            } else if (objectShare != null) {
                if (objectShare.sourceRefOrNull() == null) return
                val correctSource = when (objectShare.kind) {
                    "reading_item" -> source is Screen.ReadingBook && !source.chatReference
                    "shared_diary" -> source == Screen.Diary
                    else -> false
                }
                if (!correctSource) return
                if (objectShare !in pendingObjects) pendingObjects = pendingObjects + objectShare
            } else if (source != Screen.SetMoments) return
            val chatStack = stacks.getValue(SetAxis.CHAT)
            val previous = chatStack.lastOrNull { it is Screen.Chat } as? Screen.Chat
            focusMomentChat(
                home = shellStack,
                origin = backStack,
                chat = chatStack,
                primaryId = readStringPreference("infoset.primaryConversationIdV2.${settings.assistantId}"),
            )
            if (previous != null && previous != chatStack.lastOrNull()) {
                narrationDrafts.keepDisplacedDraft(previous.id)
            }
            travelToAxis(SetAxis.CHAT)
        }
        fun selectSoftwareChat(chat: Screen.Chat) {
            val chatStack = stacks.getValue(SetAxis.CHAT)
            val previous = chatStack.lastOrNull { it is Screen.Chat } as? Screen.Chat
            if (previous != null && previous != chat) narrationDrafts.keepDisplacedDraft(previous.id)
            while (chatStack.size > 2) chatStack.removeLastOrNull()
            if (chatStack.size == 1) {
                chatStack.add(chat)
            } else if (chatStack[1] != chat) {
                chatStack[1] = chat
            }
            if (axis != SetAxis.CHAT) travelToAxis(SetAxis.CHAT, returnTo = axis)
        }
        fun returnFromAxisRoot(): Boolean {
            if (axis == SetAxis.HOME &&
                axisOrigin == null &&
                backStack.lastOrNull() == Screen.SoftwareHome
            ) {
                // Software root back exits the activity. It must never expose the OS lock screen
                // beneath the software shell as an accidental mode switch.
                this@RouteActivity.finish()
                return true
            }
            val atRoot = if (axis == SetAxis.HOME) {
                axisOrigin != null && backStack.lastOrNull() == Screen.SoftwareHome
            } else {
                backStack.size == 2
            }
            if (atRoot) returnFromAxis()
            return atRoot
        }
        val onAxisDestination = backStack.lastOrNull() == axisDestination ||
            (axisDestination == Screen.SetChatStart && axis == SetAxis.CHAT &&
                backStack.size == 2 && backStack.lastOrNull() is Screen.Chat)
        LaunchedEffect(axis, backStack.size, backStack.lastOrNull()) {
            if (!onAxisDestination) axisMotionOrigin = null
            if (axis != SetAxis.HOME && backStack.size == 1) {
                backStack.add(
                    when (axis) {
                        SetAxis.CHAT -> Screen.SetChatStart
                        SetAxis.MEMORY -> Screen.AssistantMemory(settings.assistantId.toString())
                        SetAxis.CORE -> Screen.Habitat
                        SetAxis.ARMILLARY -> Screen.SetArmillary
                        SetAxis.HOME -> return@LaunchedEffect
                    }
                )
                returnFromAxis()
            }
        }
        LaunchedEffect(backStack.lastOrNull()) {
            val route = backStack.lastOrNull() as? Screen.CrossAppRoute ?: return@LaunchedEffect
            runCatching {
                navigationOriginRepository.pathTo(route.originId, INFOSET_USER_ACTOR_ID)
            }.onSuccess { path ->
                val rebuilt = rebuiltCrossAppStack(backStack, path)
                if (rebuilt != backStack.toList()) {
                    backStack.clear()
                    backStack.addAll(rebuilt)
                }
            }
        }
        SideEffect {
            navStack = backStack
            openSoftwareChat = if (inSet) ::selectSoftwareChat else null
            if (shellUnlocked) drainPendingIntents()
        }

        val activeScreen = backStack.lastOrNull()
        // An outgoing NavEntry can retain the provider that captured its old axis stack.
        // That stack still ends in Chat while the user is in Memory settings.
        val foregroundScreen by rememberUpdatedState(activeScreen)
        // Generated speech is attached to its chat bubble. Do not leave an inaccessible
        // player running after a route change, nor autoplay when no chat can show controls.
        LaunchedEffect(activeScreen) {
            generatedSpeech.close()
        }
        LaunchedEffect(tts, generatedSpeech, eventBus) {
            eventBus.events.collect { event ->
                when (event) {
                    is AppEvent.Speak -> {
                        if (event.audioId != null) {
                            if (foregroundScreen is Screen.Chat) generatedSpeech.play(event.audioId)
                        } else tts.speak(event.text)
                    }
                    is AppEvent.OpenUsageAccessSettings -> this@RouteActivity.openUsageAccessSettings()
                    is AppEvent.ChatGenerationUpdate -> Unit // 由 ChatNotificationManager 消费
                    is AppEvent.ChatGenerationEnded -> Unit // 由 ChatNotificationManager 消费
                }
            }
        }
        val habitatNight = remember { mutableStateOf(false) }
        val lowerFloor = inSet && activeScreen == Screen.Habitat && habitatNight.value
        val observation = when (activeScreen) {
            is Screen.AssistantMemory, is Screen.MemoryFile, is Screen.MemoryRecallInspector -> true
            Screen.DaddyHome, Screen.SetCore, Screen.RecoveryScheduler, is Screen.RuntimeTaskCost -> true
            else -> false
        }
        var openingDarkIcons by remember { mutableStateOf<Boolean?>(null) }
        var lockFaceVisible by remember { mutableStateOf(false) }
        val darkTheme = LocalDarkMode.current
        val useDarkIcons = when {
            activeScreen == Screen.LockScreen && openingDarkIcons != null -> openingDarkIcons == true
            activeScreen == Screen.LockScreen && lockFaceVisible -> true
            inSet && (observation || lowerFloor) -> false
            activeScreen is Screen.WorkspaceTerminal && !settings.infoOsSettings.automaticAppearance -> false
            else -> !darkTheme
        }
        // Only the foreground route owns the activity status bar, including during overlapping transitions.
        SideEffect {
            darkStatusBarIcons = useDarkIcons
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (controller.isAppearanceLightStatusBars != useDarkIcons) {
                controller.isAppearanceLightStatusBars = useDarkIcons
            }
        }
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        SoftwareRouteTheme(inSet, observation, settings.infoOsSettings.boldText, lowerFloor = lowerFloor) {
            val environment = Infoset.env
            val still = environment.lowGpu || environment.reducedMotion || environment.thermalSevere
            val axisSwitchBack = axisMotionOrigin
                ?.takeIf { it != axis && onAxisDestination }
                ?.let { setAxisTravelBack(it, axis) }
            fun softwareTransition(back: Boolean) = pageTravel(
                axisSwitchBack ?: back,
                rtl,
                still || systemReducedMotion(),
                dockSwitch = axisSwitchBack != null,
            )
            SharedTransitionLayout {
                CompositionLocalProvider(
                    LocalHabitatNight provides habitatNight,
                    LocalNavController provides Navigator(backStack, onOriginPopped = { originId ->
                        lifecycleScope.launch {
                            navigationOriginRepository.complete(originId, INFOSET_USER_ACTOR_ID)
                        }
                    }, onSurfaceBack = ::returnFromAxisRoot, onOpenChatSurface = if (inSet) {
                        ({ chat ->
                            selectSoftwareChat(chat)
                            true
                        })
                    } else {
                        null
                    }),
                    LocalSharedTransitionScope provides this,
                    LocalSettings provides settings,
                    LocalToaster provides toastState,
                    LocalTTSState provides tts,
                    me.rerere.rikkahub.ui.components.message.LocalGeneratedSpeechPlayer provides generatedSpeech,
                    LocalASRState provides asr,
                ) {
                    TTSController()
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .semantics { testTagsAsResourceId = true }
                            .background(if (lowerFloor) NightPalette.base else MaterialTheme.colorScheme.background)
                    ) {
                        val provider = entryProvider<NavKey> {
                            entry<Screen.LockScreen>(
                                metadata = NavDisplay.transitionSpec { fadeIn() togetherWith fadeOut() } +
                                    NavDisplay.popTransitionSpec { fadeIn() togetherWith fadeOut() }
                            ) {
                                val mainLaunch = intent.action == Intent.ACTION_MAIN || intent.action == null
                                val openingFrequency = settings.infoOsSettings.opening.displayFrequency
                                val today = remember { java.time.LocalDate.now().toString() }
                                val showOpeningOnLaunch = remember(mainLaunch, openingFrequency, today) {
                                    mainLaunch && shouldShowOpening(
                                        frequency = openingFrequency,
                                        lastShownDate = readStringPreference(OPENING_LAST_SHOWN_DATE),
                                        today = today,
                                    )
                                }
                                var opening by rememberSaveable(openingFrequency) {
                                    mutableStateOf(showOpeningOnLaunch)
                                }
                                var openingEntry by rememberSaveable { mutableStateOf(0) }
                                val directMode = settings.infoOsSettings.opening.directMode
                                    ?.takeIf { it.infoSetMode() in enabledModes }
                                    ?: enabledModes.defaultOpeningDestination()
                                var directWorld by rememberSaveable(openingFrequency, directMode, enabledModes) {
                                    mutableStateOf(
                                        mainLaunch && !showOpeningOnLaunch && directMode == OpeningDestination.WORLD
                                    )
                                }
                                var requestSoftware by rememberSaveable(openingFrequency, directMode, enabledModes) {
                                    mutableStateOf(
                                        mainLaunch && !showOpeningOnLaunch && directMode == OpeningDestination.SOFTWARE
                                    )
                                }
                                LaunchedEffect(opening, openingFrequency, today) {
                                    if (opening && openingFrequency == OpeningDisplayFrequency.DAILY_FIRST) {
                                        writeStringPreference(OPENING_LAST_SHOWN_DATE, today)
                                    }
                                }
                                LaunchedEffect(floatingEntryRequested) {
                                    if (floatingEntryRequested) {
                                        opening = false
                                        directWorld = false
                                        requestSoftware = true
                                        floatingEntryRequested = false
                                    }
                                }
                                // Keep the last rendered horizon above the gate while the existing
                                // lock policy runs. A required PIN takes the foreground immediately.
                                var holdHorizon by remember { mutableStateOf(false) }
                                var leftGate by remember { mutableStateOf(false) }
                                val currentScreen = backStack.lastOrNull()
                                LaunchedEffect(currentScreen) {
                                    if (currentScreen == Screen.LockScreen && leftGate) holdHorizon = false
                                    leftGate = currentScreen != Screen.LockScreen
                                }
                                Box(Modifier.fillMaxSize()) {
                                    if (!opening && !directWorld && !settings.init) {
                                        BackHandler {
                                            if (!showOpeningOnLaunch) {
                                                this@RouteActivity.finish()
                                            } else {
                                                requestSoftware = false
                                                holdHorizon = false
                                                openingEntry++
                                                opening = true
                                            }
                                        }
                                        InfoSetLockScreenPage(
                                            infoOsSettings = settings.infoOsSettings,
                                            openSoftwareOnEntry = requestSoftware,
                                            leavingForSoftware = currentScreen == Screen.SoftwareHome,
                                            onOsFaceVisible = { lockFaceVisible = it },
                                            onEntryHandled = { needsPasscode ->
                                                requestSoftware = false
                                                if (needsPasscode) holdHorizon = false
                                            },
                                            onUnlock = { software ->
                                                if (backStack.lastOrNull() == Screen.LockScreen) {
                                                    shellUnlocked = true
                                                    backStack.add(if (software) Screen.SoftwareHome else Screen.Desktop)
                                                    // Dispatch after the unlocked shell installs its primary tab stacks.
                                                }
                                            }
                                        )
                                    } else if (!opening && !directWorld && !holdHorizon) {
                                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                                    }
                                    if ((opening || directWorld || holdHorizon) && !settings.init) {
                                        val resolver = koinInject<OpeningSceneResolver>()
                                        val config =
                                            rememberSaveable(
                                                openingEntry
                                            ) { resolver.resolve(settings.infoOsSettings.opening) }
                                        if (opening) {
                                            androidx.compose.runtime.DisposableEffect(config) {
                                                openingDarkIcons = config.timeOfDay == "day"
                                                onDispose { openingDarkIcons = null }
                                            }
                                        }
                                        key(openingEntry) {
                                            ConverterOpening(
                                                config = config,
                                                startInWorld = directWorld,
                                                enabledModes = enabledModes,
                                                onChoose = { software ->
                                                    if (opening || directWorld) {
                                                        directWorld = false
                                                        holdHorizon = software
                                                        requestSoftware = software
                                                        opening = false
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }
                            }

                            entry<Screen.Desktop>(
                                metadata = NavDisplay.transitionSpec { fadeIn() togetherWith fadeOut() } +
                                    NavDisplay.popTransitionSpec { fadeIn() togetherWith fadeOut() }
                            ) {
                                InfoSetDesktopPage(
                                    modifier = Modifier.testTag("infoset.desktop.root"),
                                    infoOsSettings = settings.infoOsSettings,
                                    onUpdateInfoOsSettings = { transform ->
                                        lifecycleScope.launch {
                                            settingsStore.update { latest ->
                                                latest.copy(
                                                    infoOsSettings = transform(latest.infoOsSettings)
                                                )
                                            }
                                        }
                                    },
                                    onOpenChat = {
                                        if (backStack.lastOrNull() == Screen.Desktop) {
                                            backStack.add(initialChatScreen)
                                        }
                                    },
                                    onOpenMemory = {
                                        if (backStack.lastOrNull() == Screen.Desktop) {
                                            backStack.add(Screen.AssistantMemory(settings.assistantId.toString()))
                                        }
                                    },
                                    onOpenHabitat = {
                                        if (backStack.lastOrNull() ==
                                            Screen.Desktop) {
                                            backStack.add(Screen.Habitat)
                                        }
                                    },
                                    onOpenMailbox = {
                                        if (backStack.lastOrNull() == Screen.Desktop) {
                                            backStack.add(Screen.Mailbox)
                                        }
                                    },
                                    onOpenDiary = { backStack.add(Screen.Diary) },
                                    onOpenAgenda = { backStack.add(Screen.Agenda) },
                                    onOpenReading = {
                                        if (backStack.lastOrNull() == Screen.Desktop) {
                                            backStack.add(Screen.Reading)
                                        }
                                    },
                                    onOpenSettings = {
                                        if (backStack.lastOrNull() == Screen.Desktop) {
                                            backStack.add(Screen.Setting)
                                        }
                                    },
                                )
                            }

                            entry<Screen.SoftwareHome> {
                                NavObjectContinuity {
                                    SoftwareHomePage(
                                        authorLabel = settings.displaySetting.userNickname.ifBlank { "我" },
                                        onOpenHabitat = {
                                            if (backStack.lastOrNull() == Screen.SoftwareHome) {
                                                travelToAxis(SetAxis.CORE, returnTo = SetAxis.HOME)
                                            }
                                        },
                                        onOpenMailbox = {
                                            if (backStack.lastOrNull() ==
                                                Screen.SoftwareHome) {
                                                backStack.add(Screen.Mailbox)
                                            }
                                        },
                                        onOpenMoments = {
                                            if (backStack.lastOrNull() ==
                                                Screen.SoftwareHome) {
                                                backStack.add(Screen.SetMoments)
                                            }
                                        },
                                        onOpenMoment = { id ->
                                            if (backStack.lastOrNull() ==
                                                Screen.SoftwareHome) {
                                                backStack.add(Screen.SoftwareMoment(id))
                                            }
                                        },
                                        onOpenMomentFrom = { id, source ->
                                            if (backStack.lastOrNull() ==
                                                Screen.SoftwareHome) {
                                                backStack.add(Screen.SoftwareMoment(id, source))
                                            }
                                        },
                                        onOpenConversation = { id ->
                                            if (backStack.lastOrNull() == Screen.SoftwareHome) {
                                                selectSoftwareChat(Screen.Chat(id))
                                            }
                                        },
                                        onOpenLetter = { id ->
                                            if (backStack.lastOrNull() ==
                                                Screen.SoftwareHome) {
                                                backStack.add(Screen.MailboxLetter(id))
                                            }
                                        },
                                        onOpenActivity = { id ->
                                            if (backStack.lastOrNull() ==
                                                Screen.SoftwareHome) {
                                                backStack.add(Screen.ActivityDetail(id))
                                            }
                                        },
                                        onOpenPending = {
                                            if (backStack.lastOrNull() ==
                                                Screen.SoftwareHome) {
                                                backStack.add(Screen.CrossAppOperations)
                                            }
                                        },
                                        onOpenChat = {
                                            if (backStack.lastOrNull() == Screen.SoftwareHome) {
                                                travelToAxis(SetAxis.CHAT, returnTo = SetAxis.HOME)
                                            }
                                        },
                                        onOpenMemory = {
                                            if (backStack.lastOrNull() == Screen.SoftwareHome) {
                                                travelToAxis(SetAxis.MEMORY, returnTo = SetAxis.HOME)
                                            }
                                        },
                                        onOpenDaddyHome = {
                                            if (backStack.lastOrNull() ==
                                                Screen.SoftwareHome) {
                                                backStack.add(Screen.DaddyHome)
                                            }
                                        },
                                    )
                                }
                            }

                            entry<Screen.TaskSource> { key ->
                                me.rerere.rikkahub.ui.pages.software.MomentTaskSource(key.postId, key.taskId) {
                                    if (backStack.lastOrNull() == key) backStack.removeLastOrNull()
                                }
                            }
                            entry<Screen.Diary> {
                                me.rerere.rikkahub.ui.pages.software.DiaryPage(onShareDiary = if (inSet) ({ id ->
                                    returnToNarration(objectShare = ChatObjectReference("shared_diary", id))
                                }) else null)
                            }
                            entry<Screen.DiaryReference> { key ->
                                me.rerere.rikkahub.ui.pages.software.DiaryPage(initialSharedReference = key.id)
                            }
                            entry<Screen.AireTasks> { me.rerere.rikkahub.ui.pages.software.AgendaPage(initialTasks=true) }
                            entry<Screen.Agenda> { me.rerere.rikkahub.ui.pages.software.AgendaPage() }
                            entry<Screen.Todo> { me.rerere.rikkahub.ui.pages.software.AgendaPage(standalone=true) }

                            entry<Screen.SetMoments> {
                                NavObjectContinuity {
                                    MomentPage(
                                        authorLabel = settings.displaySetting.userNickname.ifBlank { "我" },
                                        onOpenMoment = { id, source ->
                                            backStack.add(
                                                Screen.SoftwareMoment(id, source)
                                            )
                                        },
                                        onOpenChat = { returnToNarration() },
                                        onOpenHabitat = { backStack.add(Screen.Habitat) },
                                        onOpenMailbox = { backStack.add(Screen.Mailbox) },
                                    )
                                }
                            }

                            // 此刻 detail: the source page stays under while the panel and photo fly
                            // (shared objects); back / predictive back reverses the same transition.
                            entry<Screen.SoftwareMoment>(
                                metadata = NavDisplay.transitionSpec { softwareTransition(back = false) } +
                                    NavDisplay.popTransitionSpec { softwareTransition(back = true) } +
                                    NavDisplay.predictivePopTransitionSpec { softwareTransition(back = true) }
                            ) { key ->
                                NavObjectContinuity {
                                    MomentDetailPage(
                                        postId = key.postId,
                                        authorLabel = settings.displaySetting.userNickname.ifBlank { "我" },
                                        onBack = { if (backStack.lastOrNull() == key) backStack.removeLastOrNull() },
                                        onShareToChat = if (inSet) ({ returnToNarration(key.postId) }) else null,
                                        onOpenTask = { id -> backStack.add(Screen.TaskSource(key.postId, id)) },
                                        source = key.source,
                                        backLabel = when (key.source) {
                                            "chat" -> "聊天"
                                            "moment" -> "此刻"
                                            else -> "此间"
                                        },
                                    )
                                }
                            }

                            entry<Screen.SetChatStart>(metadata = mapOf(CHAT_SURFACE to true)) {
                                val conversations = koinInject<ConversationRepository>()
                                LaunchedEffect(settings.assistantId) {
                                    val owner = settings.assistantId
                                    // V1 曾把“最近窗口”直接写成 primary，历史导入窗因此可能被误当成可写宿主。
                                    // V2 只信任自己写过的绑定；第一次升级统一切到每个助手的专用稳定宿主。
                                    val trusted = readStringPreference("infoset.primaryConversationIdV2.$owner")
                                        ?.let { runCatching { Uuid.parse(it) }.getOrNull() }
                                    val owned = conversations.observeBranchMetadata(owner).first()
                                    val primary = narrationMain(owner, trusted, owned)
                                    val id = primary.toString()
                                    if (backStack.lastOrNull() == Screen.SetChatStart) {
                                        writeStringPreference("infoset.primaryConversationIdV2.$owner", id)
                                        writeStringPreference("infoset.primaryConversationId.$owner", id)
                                        backStack[backStack.lastIndex] = Screen.Chat(id, unifiedTimeline = true)
                                    }
                                }
                            }
                            // Legacy SetCore route now lands on the real 星核 / Daddy Home surface.
                            entry<Screen.SetCore> {
                                ObservationRoute(inSet) { DaddyHomePage() }
                            }
                            entry<Screen.SetArmillary> {
                                SetDirectoryPage(SetAxis.ARMILLARY, { backStack.add(it) }, {
                                    travelToAxis(it, returnTo = SetAxis.ARMILLARY)
                                })
                            }
                            entry<Screen.Habitat> {
                                me.rerere.rikkahub.ui.pages.home.HabitatPage(isAxisRoot =
                                    axis == SetAxis.CORE && backStack.size == 2)
                            }
                            entry<Screen.HabitatSettings> { me.rerere.rikkahub.ui.pages.home.HabitatSettingsPage() }
                            entry<Screen.HabitatSettingsFolder> { key ->
                                me.rerere.rikkahub.ui.pages.home.HabitatSettingsPage(folder = key.folder)
                            }
                            entry<Screen.HabitatMaintenance> {
                                me.rerere.rikkahub.ui.pages.home.HabitatMaintenancePage()
                            }

                            entry<Screen.Mailbox> {
                                MailboxPage(
                                    outgoingRecipientId = settings.assistantId.toString(),
                                    onOpenLetter = { id -> backStack.add(Screen.MailboxLetter(id)) }
                                )
                            }

                            entry<Screen.MailboxLetter> { key ->
                                MailboxLetterPage(id = key.id, referenceOnly = key.chatReference, chatReference = key.chatReference,
                                    shareToChat = if (inSet && !key.chatReference) ({ letterId, body ->
                                        returnToNarration(letter = letterId to body)
                                    }) else null,
                                )
                            }

                            entry<Screen.MailboxSettings> { key ->
                                MailboxSettingsPage(section = key.section,
                                    shareToChat = if (inSet) ({ letterId, body ->
                                        returnToNarration(letter = letterId to body)
                                    }) else null,
                                )
                            }

                            entry<Screen.Chat>(metadata = mapOf(CHAT_SURFACE to true)) { key ->
                                var returnedFromMoment by rememberSaveable(key.id) { mutableStateOf(false) }
                                var originMessage by rememberSaveable(key.id) { mutableStateOf<String?>(null) }
                                val openMoment: ((String, String) -> Unit)? = if (Screen.SoftwareHome in
                                    backStack) {
                                    ({ id, message ->
                                        if (backStack.lastOrNull() == key) {
                                            returnedFromMoment = true
                                            originMessage = message
                                            backStack.add(Screen.SoftwareMoment(id, "chat"))
                                        }
                                    })
                                } else {
                                    null
                                }
                                val openLetter: ((String, String) -> Unit)? = if (Screen.SoftwareHome in backStack) {
                                    ({ id, message ->
                                        if (backStack.lastOrNull() == key) {
                                            returnedFromMoment = true
                                            originMessage = message
                                            backStack.add(Screen.MailboxLetter(id, chatReference = true))
                                        }
                                    })
                                } else null
                                val shares = pendingMomentIds.takeIf {
                                    axis == SetAxis.CHAT && key.unifiedTimeline &&
                                        backStack.size == 2 && backStack.lastOrNull() == key
                                }.orEmpty()
                                val openObject: ((ChatObjectReference, String) -> Unit)? = if (Screen.SoftwareHome in backStack) {
                                    ({ ref, message ->
                                        if (backStack.lastOrNull() == key && ref.sourceRefOrNull() != null) {
                                            returnedFromMoment = true
                                            originMessage = message
                                            when (ref.kind) {
                                                "reading_item" -> backStack.add(Screen.ReadingBook(ref.objectId,
                                                    ref.documentVersion, chatReference = true))
                                                "shared_diary" -> backStack.add(Screen.DiaryReference(ref.objectId))
                                                else -> Unit
                                            }
                                        }
                                    })
                                } else null
                                CompositionLocalProvider(LocalOpenChatMoment provides openMoment,
                                    LocalOpenChatLetter provides openLetter, LocalOpenChatObject provides openObject) {
                                    ChatPage(
                                        id = Uuid.parse(key.id),
                                        viewportRouteActive = foregroundScreen == key,
                                        branchOffset = key.branchOffset,
                                        composeFrom = key.composeFrom,
                                        requestToken = key.requestToken,
                                        text = key.text,
                                        files = key.files.map { it.toUri() },
                                        // Direct request links always address the owner, even if the unified
                                        // timeline hides that window or has loaded a different archive page.
                                        resumeMain = key.unifiedTimeline && key.requestToken == null &&
                                            key.nodeId == null && key.messageId == null && key.branchOffset == null,
                                        pagedTimeline = key.requestToken == null && Screen.SoftwareHome in backStack &&
                                            (key.unifiedTimeline ||
                                                Uuid.parse(key.id) ==
                                                softwarePrimaryConversationId(settings.assistantId)),
                                        nodeId = key.nodeId?.takeUnless { returnedFromMoment }?.let { Uuid.parse(it) },
                                        messageId = key.messageId?.takeUnless { returnedFromMoment }?.let {
                                            Uuid.parse(
                                                it
                                            )
                                        },
                                        partId = key.partId?.takeUnless { returnedFromMoment }?.let { Uuid.parse(it) },
                                        pendingLetters = if (axis == SetAxis.CHAT && key.unifiedTimeline &&
                                            backStack.size == 2 && backStack.lastOrNull() == key
                                        ) pendingLetters else emptyMap(),
                                        onLettersAttached = { pendingLetters = emptyMap() },
                                        pendingObjects = if (axis == SetAxis.CHAT && key.unifiedTimeline &&
                                            backStack.size == 2 && backStack.lastOrNull() == key
                                        ) pendingObjects else emptyList(),
                                        onObjectsAttached = { pendingObjects = emptyList() },
                                        pendingMomentIds = shares,
                                        onMomentsAttached = {
                                            originMessage = null
                                            pendingMomentIds = pendingMomentIds - shares.toSet()
                                        },
                                        onMomentOriginHandled = { originMessage = null },
                                        momentOrigin = originMessage?.takeIf {
                                            shares.isEmpty() && backStack.lastOrNull() == key
                                        }?.let {
                                            Uuid.parse(
                                                it
                                            )
                                        },
                                    )
                                }
                            }

                            entry<Screen.WindowPreview> { key ->
                                me.rerere.rikkahub.ui.pages.chat.WindowPreviewPage(key.assistantId, route = key)
                            }
                            entry<Screen.ChatWindowPicker> { key ->
                                me.rerere.rikkahub.ui.pages.chat.ChatWindowPickerPage(
                                    assistantId = key.assistantId,
                                    currentConversationId = key.currentConversationId,
                                    onBack = { if (backStack.lastOrNull() == key) backStack.removeLastOrNull() },
                                    onSelect = { id, main ->
                                        if (backStack.lastOrNull() == key) {
                                            backStack.removeLastOrNull()
                                            val destination = Screen.Chat(id, unifiedTimeline = main)
                                            if (backStack.lastOrNull() is Screen.Chat) {
                                                backStack[backStack.lastIndex] = destination
                                            } else backStack.add(destination)
                                        }
                                    },
                                )
                            }
                            entry<Screen.HistoryReader> { key ->
                                me.rerere.rikkahub.ui.pages.chat.HistoryReaderPage(key)
                            }
                            entry<Screen.ChatSettings> { key ->
                                ChatSettingsPage(assistantId = key.assistantId, currentId = key.currentId)
                            }
                            entry<Screen.ChatSettingsFolder> { key ->
                                me.rerere.rikkahub.ui.pages.chat.ChatSettingsFolderPage(key.assistantId, key.currentId)
                            }
                            entry<Screen.ChatCompressionSettings> { key ->
                                me.rerere.rikkahub.ui.pages.chat.ChatCompressionSettingsPage(key.assistantId)
                            }
                            entry<Screen.ChatCacheSettings> { key ->
                                me.rerere.rikkahub.ui.pages.chat.ChatCacheSettingsPage(key.currentId)
                            }
                            entry<Screen.ChatCompressionModels> { key ->
                                me.rerere.rikkahub.ui.pages.assistant.detail.AssistantCompressionModelPage(key.assistantId)
                            }
                            entry<Screen.ChatBackground> { key ->
                                me.rerere.rikkahub.ui.pages.chat.ChatBackgroundPage(key.assistantId)
                            }

                            entry<Screen.ShareHandler> { key ->
                                ShareHandlerPage(
                                    text = key.text,
                                    image = key.streamUri
                                )
                            }

                            entry<Screen.History> {
                                HistoryPage()
                            }

                            entry<Screen.Favorite> {
                                FavoritePage()
                            }

                            entry<Screen.Assistant> {
                                AssistantPage()
                            }

                            entry<Screen.AssistantDetail> { key ->
                                AssistantDetailPage(key.id)
                            }

                            entry<Screen.AssistantBasic> { key ->
                                AssistantBasicPage(key.id)
                            }

                            entry<Screen.AssistantPrompt> { key ->
                                AssistantPromptPage(key.id)
                            }

                            entry<Screen.AssistantMemory> { key ->
                                if (axis != SetAxis.MEMORY ||
                                    (selectedMemoryLibrary != null && key.id == settings.assistantId.toString())) {
                                    AssistantMemoryPage(
                                        key.id,
                                        selectedMemoryLibrary.takeIf { axis == SetAxis.MEMORY },
                                        management = key.management,
                                        initialSection = key.section,
                                        isAxisRoot = axis == SetAxis.MEMORY && !key.management && backStack.size == 2,
                                    )
                                } else {
                                    Text("记忆来源暂不可用")
                                }
                            }

                            entry<Screen.MemoryFile> { key ->
                                // The route already freezes the source library identity. Owner/library changes
                                // reset the MEMORY stack above, so a transient settings recomposition must not
                                // turn an otherwise valid source document into an unavailable blank page.
                                MemoryFilePage(memoryId = key.memoryId, path = key.path)
                            }

                            entry<Screen.MemoryRecallInspector> { key ->
                                if (axis != SetAxis.MEMORY || key.memoryId == selectedMemoryLibrary) {
                                    MemoryRecallInspectorPage(memoryId = key.memoryId)
                                } else {
                                    Text("记忆来源暂不可用")
                                }
                            }

                            entry<Screen.AssistantRequest> { key ->
                                AssistantRequestPage(key.id)
                            }

                            entry<Screen.AssistantMcp> { key ->
                                AssistantMcpPage(key.id)
                            }

                            entry<Screen.AssistantLocalTool> { key ->
                                AssistantLocalToolPage(key.id)
                            }

                            entry<Screen.AssistantInjections> { key ->
                                AssistantExtensionsPage(key.id)
                            }

                            entry<Screen.Translator> {
                                TranslatorPage()
                            }

                            entry<Screen.Setting> {
                                SettingPage()
                            }

                            entry<Screen.DaddyHome> {
                                ObservationRoute(inSet) { DaddyHomePage() }
                            }

                            entry<Screen.AssistantActivity> { route ->
                                AutonomousActivitySettingsPage(assistantId = route.id)
                            }
                            entry<Screen.AutonomousActivity> {
                                AutonomousActivitySettingsPage()
                            }

                            entry<Screen.ContextWorkbench> {
                                ContextWorkbenchPage(
                                    activeChat = backStack.filterIsInstance<Screen.Chat>().lastOrNull()?.id
                                )
                            }

                            entry<Screen.ActivityJournal> {
                                ActivityJournalPage()
                            }

                            entry<Screen.ActivityDetail> { key ->
                                ActivityDetailPage(key.activityId)
                            }

                            entry<Screen.RuntimeTaskCost> { key ->
                                RuntimeTaskCostPage(key.taskId)
                            }

                            entry<Screen.InfoOsSetting> { key ->
                                InfoOsSettingsPage(key.section, key.detail)
                            }

                            entry<Screen.ObjectReferences> { key ->
                                ObjectReferencePage(restoreOriginId = key.restoreOriginId)
                            }

                            entry<Screen.SourceMigration> {
                                SourceMigrationPage()
                            }

                            entry<Screen.Reading> {
                                ReadingShelfPage(
                                    onOpenBook = { itemId, version, section, offset ->
                                        // Normal reading follows edits. A note points at the exact version it quotes.
                                        backStack.add(Screen.ReadingBook(itemId, version.takeIf { section != null }, section, offset))
                                    },
                                )
                            }

                            entry<Screen.ReadingBook> { key ->
                                ReadingBookPage(
                                    itemId = key.itemId,
                                    documentVersion = key.documentVersion,
                                    initialSectionId = key.sectionId,
                                    initialOffset = key.offset,
                                    onOpenSettings = { backStack.add(Screen.ReadingSettings) },
                                    referenceOnly = key.chatReference,
                                    onShareBook = if (inSet && !key.chatReference) ({ id, version ->
                                        returnToNarration(objectShare = ChatObjectReference("reading_item", id, version))
                                    }) else null,
                                )
                            }

                            entry<Screen.ReadingSettings> {
                                ReadingSettingsPage()
                            }

                            entry<Screen.CrossAppRoute> { key ->
                                CrossAppRoutePage(
                                    originId = key.originId,
                                    restoreFromChildOriginId = key.restoreFromChildOriginId,
                                )
                            }

                            entry<Screen.CrossAppOperations> {
                                CrossAppOperationPage()
                            }

                            entry<Screen.RecoveryScheduler> {
                                RecoverySchedulerPage()
                            }

                            entry<Screen.Backup> {
                                BackupPage()
                            }

                            entry<Screen.ImageGen> {
                                ImageGenPage()
                            }

                            entry<Screen.MediaCreationSessions> {
                                MediaCreationSessionsPage()
                            }

                            entry<Screen.MediaCreation>(
                                metadata = NavDisplay.transitionSpec {
                                    if (inSet) softwareTransition(back = false) else fadeIn() togetherWith fadeOut()
                                } + NavDisplay.popTransitionSpec {
                                    if (inSet) softwareTransition(back = true) else fadeIn() togetherWith fadeOut()
                                } + NavDisplay.predictivePopTransitionSpec {
                                    if (inSet) softwareTransition(back = true) else fadeIn() togetherWith fadeOut()
                                }
                            ) { key ->
                                MediaCreationPage(key.id)
                            }

                            entry<Screen.WebView> { key ->
                                WebViewPage(key.url, key.contentId)
                            }

                            entry<Screen.SettingTheme> {
                                SettingThemePage()
                            }

                            entry<Screen.SettingPreferences> {
                                SettingPreferencesPage()
                            }

                            entry<Screen.SettingPreferencesTheme> {
                                SettingPreferencesThemePage()
                            }

                            entry<Screen.SettingPreferencesNotification> {
                                SettingPreferencesNotificationPage()
                            }

                            entry<Screen.SettingPreferencesGeneral> {
                                SettingPreferencesGeneralPage()
                            }

                            entry<Screen.SettingPreferencesUI> {
                                SettingPreferencesUIPage()
                            }

                            entry<Screen.SettingPreferencesNetwork> {
                                SettingPreferencesNetworkPage()
                            }

                            entry<Screen.SettingProvider> {
                                SettingProviderPage()
                            }

                            entry<Screen.SettingProviderDetail> { key ->
                                val id = Uuid.parse(key.providerId)
                                SettingProviderDetailPage(id = id)
                            }

                            entry<Screen.SettingModels> {
                                SettingModelPage()
                            }

                            entry<Screen.SettingModelRouting> {
                                SettingModelRoutingPage()
                            }

                            entry<Screen.SettingAbout> {
                                SettingAboutPage()
                            }

                            entry<Screen.SettingSearch> {
                                SettingSearchPage()
                            }

                            entry<Screen.SettingSearchDetail> { key ->
                                val id = Uuid.parse(key.serviceId)
                                SettingSearchDetailPage(id)
                            }

                            entry<Screen.SettingSpeech> {
                                SettingSpeechPage()
                            }

                            entry<Screen.SettingMedia> {
                                SettingMediaPage()
                            }

                            entry<Screen.SettingMediaProviderDetail> { key ->
                                SettingMediaProviderDetailPage(id = Uuid.parse(key.providerId))
                            }

                            entry<Screen.SettingMcp> {
                                SettingMcpPage()
                            }

                            entry<Screen.SettingMcpDetail> { key ->
                                SettingMcpDetailPage(id = Uuid.parse(key.serverId))
                            }

                            entry<Screen.SettingDonate> {
                                SettingDonatePage()
                            }

                            entry<Screen.QuickStart> {
                                SettingProviderPage() // Compatibility with a saved pre-73 navigation stack.
                            }

                            entry<Screen.SettingFiles> {
                                SettingFilesPage()
                            }

                            entry<Screen.SettingWeb> {
                                SettingWebPage()
                            }

                            entry<Screen.Debug> {
                                DebugPage()
                            }

                            entry<Screen.Log> {
                                LogPage()
                            }

                            entry<Screen.Extensions> {
                                ExtensionsPage()
                            }

                            entry<Screen.QuickMessages> {
                                QuickMessagesPage()
                            }

                            entry<Screen.Prompts> {
                                PromptPage()
                            }

                            entry<Screen.Lorebooks> {
                                PromptPage(openLorebooks = true)
                            }

                            entry<Screen.Skills> {
                                SkillsPage()
                            }

                            entry<Screen.Workspaces> {
                                WorkspacePage()
                            }

                            entry<Screen.WorkspaceDetail> { key ->
                                WorkspaceDetailPage(key.id)
                            }

                            entry<Screen.WorkspaceTerminal> { key ->
                                WorkspaceTerminalPage(key.id)
                            }

                            entry<Screen.WorkspaceSshEditor> { key ->
                                WorkspaceSshEditorPage(key.id)
                            }

                            entry<Screen.WorkspaceFileEditor> { key ->
                                WorkspaceFileEditorPage(
                                    id = key.id,
                                    area = WorkspaceStorageArea.valueOf(key.area),
                                    path = key.path,
                                )
                            }

                            entry<Screen.SkillDetail> { key ->
                                SkillDetailPage(skillName = key.skillName)
                            }

                            entry<Screen.MessageSearch> { key ->
                                SearchPage(initialQuery = key.initialQuery)
                            }

                            entry<Screen.Stats> {
                                StatsPage()
                            }
                        }
                        val entries = stacks.mapValues { (tab, stack) ->
                            androidx.compose.runtime.key(tab) {
                                rememberDecoratedNavEntries(stack, listOf(
                                    rememberSaveableStateHolderNavEntryDecorator(),
                                    rememberViewModelStoreNavEntryDecorator()
                                ), provider)
                            }
                        }
                        val shellEntries = entries.getValue(SetAxis.HOME)
                        // Predictive back paints the preceding entry before it commits the navigation.
                        // Put the real directory underneath a surface opened from its globe.
                        val directoryEntries = if (axisOrigin == SetAxis.ARMILLARY && axis != SetAxis.ARMILLARY) {
                            entries.getValue(SetAxis.ARMILLARY).drop(1)
                        } else {
                            emptyList()
                        }
                        val visibleEntries = when {
                            axis != SetAxis.HOME -> shellEntries + directoryEntries + entries.getValue(axis).drop(1)
                            directoryEntries.isNotEmpty() -> {
                                val home = shellStack.indexOf(Screen.SoftwareHome).coerceAtLeast(0)
                                shellEntries.take(home) + directoryEntries + shellEntries.drop(home)
                            }
                            else -> shellEntries
                        }
                        val primaryVisible = inSet && when (axis) {
                            SetAxis.HOME -> backStack.lastOrNull() == Screen.SoftwareHome
                            SetAxis.CHAT -> backStack.size == 2 &&
                                (backStack.last() is Screen.Chat || backStack.last() == Screen.SetChatStart)
                            SetAxis.MEMORY -> backStack.size == 2 &&
                                (activeScreen as? Screen.AssistantMemory)?.management == false
                            SetAxis.CORE -> backStack.size == 2 && activeScreen == Screen.Habitat
                            SetAxis.ARMILLARY -> backStack.lastOrNull() == Screen.SetArmillary
                        }
                        val noticeSource = rememberHazeState()
                        Box(Modifier.fillMaxSize().hazeSource(noticeSource)) {
                        SetAxisFrame(axis, primaryVisible, { target ->
                            travelToAxis(target)
                        }) {
                            NavDisplay(
                                entries = visibleEntries,
                                modifier = Modifier.fillMaxSize(),
                                // 同一帧内连续两次返回时 NavDisplay 的返回状态还没更新，会多回调一次，不加判断会把栈弹空
                                onBack = {
                                    if (!returnFromAxisRoot() && backStack.size > 1) {
                                        if (backStack.lastOrNull().isPresentationRoot()) {
                                            shellUnlocked = false
                                        }
                                        val removed = backStack.removeLastOrNull()
                                        if (removed is Screen.CrossAppRoute) {
                                            lifecycleScope.launch {
                                                navigationOriginRepository.complete(
                                                    removed.originId,
                                                    INFOSET_USER_ACTOR_ID,
                                                )
                                            }
                                        }
                                    }
                                },
                                transitionSpec = {
                                    // Resolve motion on the current stack, not in cached chat entry metadata.
                                    val chatSwap = initialState.entries.lastOrNull()?.metadata?.get(CHAT_SURFACE) == true &&
                                        targetState.entries.lastOrNull()?.metadata?.get(CHAT_SURFACE) == true
                                    if (chatSwap &&
                                        (backStack.lastOrNull() as? Screen.Chat)?.branchOffset != null) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else if (inSet) {
                                        softwareTransition(back = false)
                                    } else if (backStack.size == 1) {
                                        fadeIn() togetherWith fadeOut()
                                    } else {
                                        slideInHorizontally { it } togetherWith
                                            slideOutHorizontally { -it / 2 } + scaleOut(targetScale = 0.7f) + fadeOut()
                                    }
                                },
                                popTransitionSpec = {
                                    if (initialState.entries.lastOrNull()?.metadata?.get(CHAT_SURFACE) == true &&
                                        targetState.entries.lastOrNull()?.metadata?.get(CHAT_SURFACE) == true &&
                                        (backStack.lastOrNull() as? Screen.Chat)?.branchOffset != null) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else if (inSet) {
                                        softwareTransition(back = true)
                                    } else {
                                        slideInHorizontally { -it / 2 } + scaleIn(
                                            initialScale = 0.7f
                                        ) + fadeIn() togetherWith
                                            slideOutHorizontally { it }
                                    }
                                },
                                predictivePopTransitionSpec = {
                                    if (initialState.entries.lastOrNull()?.metadata?.get(CHAT_SURFACE) == true &&
                                        targetState.entries.lastOrNull()?.metadata?.get(CHAT_SURFACE) == true &&
                                        (backStack.lastOrNull() as? Screen.Chat)?.branchOffset != null) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else if (inSet) {
                                        softwareTransition(back = true)
                                    } else {
                                        slideInHorizontally { -it / 2 } + scaleIn(
                                            initialScale = 0.7f
                                        ) + fadeIn() togetherWith
                                            slideOutHorizontally { it }
                                    }
                                },
                            )
                        }
                        if (BuildConfig.DEBUG && backStack.lastOrNull() !in setOf(
                                Screen.LockScreen,
                                Screen.Desktop,
                                Screen.SoftwareHome,
                            )
                        ) {
                            Text(
                                text = "[开发模式]",
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
                            )
                        }
                        AnimatedVisibility(
                            visible = migrationState is MigrationState.Migrating,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            val state = migrationState as? MigrationState.Migrating
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    CircularProgressIndicator()
                                    Text(
                                        text = stringResource(R.string.db_migrating),
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                    if (state != null) {
                                        Text(
                                            text = "v${state.from} → v${state.to}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                        }
                        Toaster(
                            glass = noticeLens(noticeSource),
                            state = toastState,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                        ErrorCardsDisplay(
                            errors = diagnostics,
                            onDismissError = diagnosticCenter::dismiss,
                            onClearAllErrors = diagnosticCenter::clearAll,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .zIndex(100f),
                        )
                    }
                }
            }
        }
    }
}

sealed interface Screen : NavKey {
    @Serializable
    data object LockScreen : Screen

    @Serializable
    data object Desktop : Screen

    @Serializable
    data object SoftwareHome : Screen

    @Serializable data object SetChatStart : Screen

    @Serializable data class TaskSource(val postId: String, val taskId: String) : Screen

    @Serializable data object Diary : Screen
    @Serializable data class DiaryReference(val id: String) : Screen
    @Serializable data object AireTasks : Screen
    @Serializable data object Agenda : Screen
    @Serializable data object Todo : Screen

    @Serializable data object SetMoments : Screen

    @Serializable data object SetCore : Screen

    @Serializable data object SetArmillary : Screen

    @Serializable
    data class SoftwareMoment(val postId: String, val source: String = "timeline") : Screen

    @Serializable
    data object Habitat : Screen

    @Serializable
    data object HabitatSettings : Screen

    @Serializable
    data class HabitatSettingsFolder(val folder: String) : Screen

    @Serializable
    data object HabitatMaintenance : Screen

    @Serializable
    data object Mailbox : Screen

    @Serializable
    data class MailboxLetter(val id: String, val chatReference: Boolean = false) : Screen

    @Serializable
    data class MailboxSettings(val section: String = "") : Screen

    @Serializable
    data class Chat(
        val id: String,
        val text: String? = null,
        val files: List<String> = emptyList(),
        val nodeId: String? = null,
        val messageId: String? = null,
        val partId: String? = null,
        val branchOffset: Int? = null,
        // Navigation 3 keeps outgoing entries alive during branch animations. A quick A -> B -> A
        // switch must therefore use a fresh key for the returning branch instead of reusing the
        // still-disposing A key. Ordinary chat destinations keep their historical value equality.
        @kotlinx.serialization.Transient
        val branchNavigationInstance: String = if (branchOffset == null) "" else Uuid.random().toString(),
        val unifiedTimeline: Boolean = false,
        val requestToken: String? = null,
        val composeFrom: String? = null,
    ) : Screen

    @Serializable
    data class ChatSettings(val assistantId: String, val currentId: String? = null) : Screen
    @Serializable data class ChatSettingsFolder(val assistantId: String, val currentId: String? = null) : Screen
    @Serializable data class ChatCompressionSettings(val assistantId: String) : Screen
    @Serializable data class ChatCacheSettings(val currentId: String?) : Screen
    @Serializable data class ChatCompressionModels(val assistantId: String) : Screen
    @Serializable data class ChatBackground(val assistantId: String) : Screen

    @Serializable
    data class WindowPreview(
        val assistantId: String,
        val currentId: String? = null,
        val section: String? = null,
        val targetId: String? = null,
    ) : Screen

    @Serializable
    data class ChatWindowPicker(
        val assistantId: String,
        val currentConversationId: String,
    ) : Screen

    @Serializable
    data class HistoryReader(
        val conversationId: String,
        val title: String,
        val nodeId: String? = null,
        val messageId: String? = null,
        val partId: String? = null
    ) : Screen

    @Serializable
    data class ShareHandler(val text: String, val streamUri: String? = null) : Screen

    @Serializable
    data object History : Screen

    @Serializable
    data object Favorite : Screen

    @Serializable
    data object Assistant : Screen

    @Serializable
    data class AssistantDetail(val id: String) : Screen

    @Serializable
    data class AssistantBasic(val id: String) : Screen

    @Serializable
    data class AssistantPrompt(val id: String) : Screen

    @Serializable
    data class AssistantMemory(val id: String, val management: Boolean = false, val section: String? = null) : Screen

    /** 记忆库 [memoryId] 里的一个文件，[path] 为 null 时新建 */
    @Serializable
    data class MemoryFile(val memoryId: String, val path: String? = null) : Screen

    @Serializable
    data class MemoryRecallInspector(val memoryId: String) : Screen

    @Serializable
    data class AssistantRequest(val id: String) : Screen

    @Serializable
    data class AssistantMcp(val id: String) : Screen

    @Serializable
    data class AssistantLocalTool(val id: String) : Screen

    @Serializable
    data class AssistantInjections(val id: String) : Screen

    @Serializable
    data object Translator : Screen

    @Serializable
    data object Setting : Screen

    @Serializable
    data object DaddyHome : Screen

    @Serializable
    data object AutonomousActivity : Screen

    @Serializable
    data class AssistantActivity(val id: String) : Screen

    @Serializable
    data object ContextWorkbench : Screen

    @Serializable
    data object ActivityJournal : Screen

    @Serializable
    data class ActivityDetail(val activityId: String) : Screen

    @Serializable
    data class RuntimeTaskCost(val taskId: String) : Screen

    @Serializable
    data class InfoOsSetting(val section: String, val detail: String = "") : Screen

    @Serializable
    data class ObjectReferences(val restoreOriginId: String? = null) : Screen

    @Serializable
    data object SourceMigration : Screen

    @Serializable
    data object Reading : Screen

    @Serializable
    data class ReadingBook(
        val itemId: String,
        val documentVersion: Int? = null,
        val sectionId: String? = null,
        val offset: Int? = null,
        val chatReference: Boolean = false,
    ) : Screen

    @Serializable
    data object ReadingSettings : Screen

    @Serializable
    data class CrossAppRoute(
        val originId: String,
        val restoreFromChildOriginId: String? = null,
    ) : Screen

    @Serializable
    data object CrossAppOperations : Screen

    @Serializable
    data object RecoveryScheduler : Screen

    @Serializable
    data object Backup : Screen

    @Serializable
    data object ImageGen : Screen

    @Serializable
    data object MediaCreationSessions : Screen

    @Serializable
    data class MediaCreation(val id: String) : Screen

    @Serializable
    data class WebView(val url: String = "", val contentId: String = "") : Screen

    @Serializable
    data object SettingTheme : Screen

    @Serializable
    data object SettingPreferences : Screen

    @Serializable
    data object SettingPreferencesTheme : Screen

    @Serializable
    data object SettingPreferencesNotification : Screen

    @Serializable
    data object SettingPreferencesGeneral : Screen

    @Serializable
    data object SettingPreferencesUI : Screen

    @Serializable
    data object SettingPreferencesNetwork : Screen

    @Serializable
    data object SettingProvider : Screen

    @Serializable
    data class SettingProviderDetail(val providerId: String) : Screen

    @Serializable
    data object SettingModels : Screen

    @Serializable
    data object SettingModelRouting : Screen

    @Serializable
    data object SettingAbout : Screen

    @Serializable
    data object SettingSearch : Screen

    @Serializable
    data class SettingSearchDetail(val serviceId: String) : Screen

    @Serializable
    data object SettingSpeech : Screen

    @Serializable
    data object SettingMedia : Screen

    @Serializable
    data class SettingMediaProviderDetail(val providerId: String) : Screen

    @Serializable
    data object SettingMcp : Screen

    @Serializable
    data class SettingMcpDetail(val serverId: String) : Screen

    @Serializable
    data object SettingDonate : Screen

    @Serializable
    data object QuickStart : Screen

    @Serializable
    data object SettingFiles : Screen

    @Serializable
    data object SettingWeb : Screen

    @Serializable
    data object Debug : Screen

    @Serializable
    data object Log : Screen

    @Serializable
    data object Extensions : Screen

    @Serializable
    data object QuickMessages : Screen

    @Serializable
    data object Prompts : Screen

    @Serializable
    data object Lorebooks : Screen

    @Serializable
    data object Skills : Screen

    @Serializable
    data object Workspaces : Screen

    @Serializable
    data class WorkspaceDetail(val id: String) : Screen

    @Serializable
    data class WorkspaceTerminal(val id: String) : Screen

    /** [id] 为 null 时新建 */
    @Serializable
    data class WorkspaceSshEditor(val id: String? = null) : Screen

    @Serializable
    data class WorkspaceFileEditor(val id: String, val area: String, val path: String) : Screen

    @Serializable
    data class SkillDetail(val skillName: String) : Screen

    @Serializable
    data class MessageSearch(val initialQuery: String? = null) : Screen

    @Serializable
    data object Stats : Screen
}
