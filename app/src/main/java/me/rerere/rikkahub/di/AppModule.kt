package me.rerere.rikkahub.di

import com.google.firebase.Firebase
import com.google.firebase.analytics.analytics
import com.google.firebase.crashlytics.crashlytics
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.ChatRequestFactory
import me.rerere.rikkahub.data.ai.tools.ChatToolFactory
import me.rerere.rikkahub.data.ai.tools.local.LocalTools
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.opening.OpeningMapCatalog
import me.rerere.rikkahub.data.opening.OpeningSceneResolver
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.service.AppDiagnosticCenter
import me.rerere.rikkahub.service.BackgroundShellManager
import me.rerere.rikkahub.service.ChatFloatingTracker
import me.rerere.rikkahub.service.ChatNotificationManager
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.service.MediaCreationService
import me.rerere.rikkahub.ui.floating.ChatFloatingWindows
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceTerminalSessionManager
import me.rerere.rikkahub.utils.EmojiData
import me.rerere.rikkahub.utils.EmojiUtils
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.SoundEffectPlayer
import me.rerere.rikkahub.utils.UpdateChecker
import me.rerere.rikkahub.web.WebServerManager
import me.rerere.tts.provider.TTSManager
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val appModule = module {
    single<Json> { JsonInstant }
    single {
        androidContext().assets.open(
            "converter/maps.json"
        ).bufferedReader().use { OpeningMapCatalog.read(it.readText()) }
    }
    single { OpeningSceneResolver(catalog = get(), ai = getOrNull(), weather = getOrNull()) }

    single {
        AppEventBus()
    }

    single {
        AppDiagnosticCenter()
    }

    single {
        PhoneUseManager()
    }

    single {
        LocalTools(get(), get(), get(), get(), get(), get(), get(), get(), get())
    }

    single {
        UpdateChecker(
            client = get(),
            appScope = get(),
        )
    }

    single {
        AppScope()
    }

    single<EmojiData> {
        EmojiUtils.loadEmoji(get())
    }

    single {
        TTSManager(get())
    }

    single {
        Firebase.crashlytics
    }

    single {
        Firebase.analytics
    }

    single {
        SoundEffectPlayer(get())
    }

    single {
        WorkspaceTerminalSessionManager(get(), get(), get(), get())
    }

    // 生成通知与业务解耦：ChatService 只发事件，通知由这里消费；
    // createdAtStart 保证进程启动即订阅，否则后台生成的事件会因无订阅者而丢失
    single(createdAtStart = true) {
        ChatNotificationManager(
            context = get(),
            appScope = get(),
            eventBus = get(),
            settingsStore = get(),
        )
    }

    // ChatService 只在后台才用到，延迟创建
    single {
        ChatFloatingTracker(
            appScope = get(),
            lazyChatService = lazy { get() },
            settingsStore = get(),
        )
    }

    // 同上，进程启动即开始监听前后台切换
    single(createdAtStart = true) {
        ChatFloatingWindows(
            context = get(),
            appScope = get(),
            tracker = get(),
            phoneUseManager = get(),
            settingsStore = get(),
            lazyChatService = lazy { get() },
        )
    }

    single {
        ChatToolFactory(
            memoryScheduler = lazy { get() },
            vaultProviders = get(),
            vaultAvailability = get(),
            chatGptMigrator = get(),
            filesManager = get(),
            sourceHttpClient = get(),
            backupManager = get(),
            database = get(),
            lazyChatService = lazy { get() },
            runtimeModels = get(),
            memoryMeter = get(),
            github = get(),
            daddyHome = get(),
            context = get(),
            memoryRepository = get(),
            atomicMemoryRepository = get(),
            memoryGalaxyRepository = get(),
            memoryGalaxyService = get(),
            universeAnalysisRunner = get(),
            galaxyTransfers = get(),
            atomMerges = get(),
            atomSnapshots = get(),
            mailboxDraftService = get(),
            sharedStateRepository = get(),
            dynamicPostRepository = get(),
            favoriteRepository = get(),
            habitatRoomRepository = get(),
            objectReferenceRepository = get(),
            sourceMigrationRepository = get(),
            readingRepository = get(),
            lifeRandom = get(),
            crossAppOperationRepository = get(),
            navigationOriginRepository = get(),
            recoverySchedulerRepository = get(),
            appLocalSearchRuntime = get(),
            conversationRepository = get(),
            localTools = get(),
            mcpManager = get(),
            skillManager = get(),
            workspaceRepository = get(),
            backgroundShellManager = get(),
            settingsStore = get(),
        )
    }

    single {
        BackgroundShellManager(
            context = get(),
            workspaceRepository = get(),
        )
    }

    single {
        ChatRequestFactory(
            context = get(),
            providerManager = get(),
            usageRecorder = get(),
            chatToolFactory = get(),
            memoryRepository = get(),
            atomicMemoryRepository = get(),
            memoryGalaxyRepository = get(),
            conversationRepository = get(),
            sharedStateRepository = get(),
            runtimeModelExecutor = get(),
            settingsStore = get(),
            templateTransformer = get(),
            workspaceRepository = get(),
            dynamicPostRepository = get(),
            memoryMeter = get(),
            objectReferences = get(),
            readingRepository = get(),
        )
    }

    single {
        ChatService(
            context = get(),
            appScope = get(),
            appEventBus = get(),
            settingsStore = get(),
            conversationRepo = get(),
            requestFactory = get(),
            memoryConsolidationScheduler = get(),
            translationHandler = get(),
            metaGenerator = get(),
            mcpManager = get(),
            filesManager = get(),
            folderRepository = get(),
            backgroundShellManager = get(),
            runtimeModelExecutor = get(),
            diagnosticCenter = get(),
            atomicMemoryRepository = get(),
            cacheUsageRecorder = get(),
            cacheHttpClient = get(),
        )
    }

    single {
        MediaCreationService(
            context = get(),
            appScope = get(),
            settingsStore = get(),
            repository = get(),
            manager = get(),
            remoteFileStore = get(),
            okHttpClient = get(),
        )
    }

    single {
        WebServerManager(
            context = get(),
            appScope = get(),
            chatService = get(),
            conversationRepo = get(),
            folderRepo = get(),
            settingsStore = get(),
            filesManager = get()
        )
    }
}
