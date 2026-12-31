package me.rerere.rikkahub.di

import android.content.Context
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.sync.ToolOutputStartupRetention
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.analyzer.GalaxyNamer
import me.rerere.rikkahub.data.memory.universe.analyzer.RoomUniverseAnalysisSource
import me.rerere.rikkahub.data.memory.universe.analyzer.RoomUniverseProposalPersistence
import me.rerere.rikkahub.data.memory.universe.analyzer.RuntimeUniverseEmbeddingProvider
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalysisRunner
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalysisSource
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseEmbeddingProvider
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseProposalPersistence
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.data.memory.universe.events.EventWatermarkStore
import me.rerere.rikkahub.data.memory.universe.events.SettingsEventWatermarkStore
import me.rerere.rikkahub.data.repository.AtomMergeService
import me.rerere.rikkahub.data.repository.AtomSnapshotStore
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.CrossAppOperationHandlerRegistry
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.DynamicPostNotifier
import me.rerere.rikkahub.data.repository.DynamicPostObjectResolver
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.GalaxyTransferService
import me.rerere.rikkahub.data.repository.GenMediaRepository
import me.rerere.rikkahub.data.repository.HabitatRoomRepository
import me.rerere.rikkahub.data.repository.MailboxDraftService
import me.rerere.rikkahub.data.repository.MailboxLetterNotifier
import me.rerere.rikkahub.data.repository.MailboxLetterObjectResolver
import me.rerere.rikkahub.data.repository.MailboxRepository
import me.rerere.rikkahub.data.repository.LifeRandomRepository
import me.rerere.rikkahub.data.repository.MediaCreationRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.MoveObjectReferenceOperationHandler
import me.rerere.rikkahub.data.repository.NavigationOriginRepository
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository
import me.rerere.rikkahub.data.repository.ObjectSourceResolverRegistry
import me.rerere.rikkahub.data.repository.ReadingItemObjectResolver
import me.rerere.rikkahub.data.repository.ReadingRepository
import me.rerere.rikkahub.data.repository.RecoveryAlarmScheduler
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import me.rerere.rikkahub.data.repository.ReminderNotifier
import me.rerere.rikkahub.data.repository.RuntimePermissionGate
import me.rerere.rikkahub.data.repository.SharedStateRepository
import me.rerere.rikkahub.data.repository.SourceDocumentObjectResolver
import me.rerere.rikkahub.data.repository.SourceMigrationRepository
import me.rerere.rikkahub.data.repository.TaskRepository
import me.rerere.rikkahub.data.repository.TranslationHistoryRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.search.AppDrawerNavigationSearchProvider
import me.rerere.rikkahub.data.search.AppLocalSearchRuntime
import me.rerere.rikkahub.data.search.AppLocalSearchStateStore
import me.rerere.rikkahub.data.search.ChatAppLocalSearchProvider
import me.rerere.rikkahub.data.search.SettingsAppLocalSearchStateStore
import me.rerere.rikkahub.data.search.SettingsNavigationSearchProvider
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.sync.importer.ChatGptExportMigrator
import me.rerere.rikkahub.data.sync.importer.DeepSeekMigrator
import me.rerere.rikkahub.data.sync.importer.RikkaHubBackupMigrator
import me.rerere.rikkahub.service.AndroidDynamicPostNotifier
import me.rerere.rikkahub.service.AndroidMailboxLetterNotifier
import me.rerere.rikkahub.service.AndroidRecoveryAlarmScheduler
import me.rerere.rikkahub.service.AndroidReminderNotifier
import me.rerere.rikkahub.service.AndroidRuntimePermissionGate
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveActions
import me.rerere.workspace.ProotShellRunner
import me.rerere.workspace.RootfsInstaller
import me.rerere.workspace.WorkspaceBindMount
import me.rerere.workspace.WorkspaceManager
import me.rerere.workspace.ssh.SshConnectionPool
import org.koin.dsl.module
import org.koin.dsl.onClose
import java.io.File

val repositoryModule = module {
    single {
        me.rerere.rikkahub.data.repository.HistoricalImportService(
            get(),
            File(get<android.content.Context>().noBackupFilesDir, "historical-imports")
        )
    }
    single { MailboxRepository(get<AppDatabase>().mailboxLetterDao()) }
    single { MailboxDraftService(get(), get(), get(), get()) }
    single { me.rerere.rikkahub.data.repository.MomentTaskReferences(get(), get(), get()) }
    single { TaskRepository(get<AppDatabase>().taskDao()) }
    single {
        ConversationRepository(get(), get(), get(), get(), get(), get())
    }

    single<AppLocalSearchStateStore> { SettingsAppLocalSearchStateStore(get()) }

    single {
        AppLocalSearchRuntime(
            providers = listOf(
                ChatAppLocalSearchProvider(get()),
                SettingsNavigationSearchProvider(get()),
                AppDrawerNavigationSearchProvider(get()),
            ),
            stateStore = get(),
        )
    }

    single {
        FolderRepository(get(), get())
    }

    single {
        AtomicMemoryRepository(get(), get(), mentionClocks = { library, refs ->
            val owners = get<SettingsStore>().awaitLoaded().assistants
                .filter { it.enableMemory && !it.isSecretary && it.memoryId == library }.mapTo(hashSetOf()) { it.id }
            get<ConversationRepository>().sourceClocks(refs, owners)
        }, clock = System::currentTimeMillis)
    }

    single {
        AtomSnapshotStore(File(get<Context>().noBackupFilesDir, "atom-revisions"))
    }

    single {
        MemoryAtomEditService(
            database = get<AppDatabase>(),
            repository = get(),
            snapshots = get(),
            settings = get(),
            chats = get(),
        )
    }

    single {
        GalaxyNamer(
            runtime = get(),
            settingsStore = get(),
            background = me.rerere.rikkahub.data.ai.MemoryStageReader(get(), get(), get(), get<android.content.Context>()),
        )
    }

    single<UniverseAnalysisSource> {
        RoomUniverseAnalysisSource(
            database = get<AppDatabase>(),
            atoms = get(),
        )
    }

    single<UniverseProposalPersistence> {
        RoomUniverseProposalPersistence(get<AppDatabase>())
    }

    single<UniverseEmbeddingProvider> {
        RuntimeUniverseEmbeddingProvider(
            runtime = get(),
            settingsStore = get(),
        )
    }

    single {
        UniverseAnalysisRunner(
            source = get(),
            proposalPersistence = get(),
            settingsStore = get(),
            embeddings = get(),
        )
    }

    single {
        MemoryGalaxyService(
            database = get<AppDatabase>(),
            settingsStore = get(),
            galaxyNamer = get(),
        )
    }

    single<EventWatermarkStore> {
        SettingsEventWatermarkStore(get())
    }

    single {
        EventRunner(
            database = get<AppDatabase>(),
            atoms = get(),
            galaxyService = get(),
            watermarks = get(),
        )
    }

    single {
        MemoryGalaxyRepository(get(), get(), get())
    }

    single {
        GalaxyTransferService(
            get<AppDatabase>(),
            get(),
            File(get<Context>().noBackupFilesDir, "galaxy-transfers"),
        )
    }

    single {
        AtomMergeService(
            get<AppDatabase>(),
            get(),
            get(),
            File(get<Context>().noBackupFilesDir, "atom-merges"),
            candidateSettings = get<SettingsStore>()::awaitLoaded,
            candidateArchive = get<ConversationRepository>(),
        )
    }

    single {
        me.rerere.rikkahub.data.repository.CrossGalaxyDecisionApplyService(
            get<Context>(), get<AppDatabase>(), get(), get(), get(), get(),
        )
    }

    single {
        me.rerere.rikkahub.data.memory.universe.GalaxyRemovalService(
            get(), get(), get(), get(), get(), get(), get(),
        )
    }

    single {
        me.rerere.rikkahub.data.repository.AireLedger(get(), get(), get())
    }

    single {
        me.rerere.rikkahub.data.repository.CanonicalLedgerSync(
            get(), get(), get(), get(), get(), get(), get(), get(), get(),
        )
    }

    single {
        ArchiveActions(
            galaxies = get(),
            atomMerges = get(),
            atoms = get(),
        )
    }

    single {
        HabitatRoomRepository(get())
    }

    single {
        MemoryRepository(get(), get())
    }

    single {
        val settings = get<SettingsStore>()
        SharedStateRepository(get()) {
            val current = settings.awaitLoaded()
            current.assistants.firstOrNull { it.id == current.assistantId }?.id?.toString()
        }
    }

    single<RecoveryAlarmScheduler> { AndroidRecoveryAlarmScheduler(get()) }

    single<ReminderNotifier> { AndroidReminderNotifier(get()) }

    single<MailboxLetterNotifier> { AndroidMailboxLetterNotifier(get()) }

    single<DynamicPostNotifier> { AndroidDynamicPostNotifier(get()) }

    single<RuntimePermissionGate> { AndroidRuntimePermissionGate(get()) }

    single {
        RecoverySchedulerRepository(
            database = get(),
            dao = get(),
            dynamicPostDao = get(),
            mailboxLetterDao = get(),
            alarmScheduler = get(),
            notifier = get(),
            mailboxNotifier = get(),
            dynamicPostNotifier = get(),
            permissionGate = get(),
        )
    }

    single {
        DynamicPostRepository(get(), get(), get())
    }

    single {
        ObjectSourceResolverRegistry(
            listOf(
                DynamicPostObjectResolver(get()),
                me.rerere.rikkahub.data.repository.DiaryResolver(get<Context>(), get<AppDatabase>().lifeDao(), get()),
                me.rerere.rikkahub.data.repository.EventResolver(get<AppDatabase>().lifeDao()),
                MailboxLetterObjectResolver(get()),
                SourceDocumentObjectResolver(get<AppDatabase>().sourceMigrationDao()),
                ReadingItemObjectResolver(get<AppDatabase>().readingDao()),
                me.rerere.rikkahub.data.repository.TaskObjectResolver(get<AppDatabase>().taskDao()),
            )
        )
    }

    single {
        ObjectReferenceRepository(get(), get())
    }

    single {
        SourceMigrationRepository(
            db = get<AppDatabase>(),
            github = get(),
            home = get(),
            references = get(),
        )
    }

    single {
        ReadingRepository(
            context = get(),
            db = get<AppDatabase>(),
            sourceMigration = get(),
        )
    }

    single {
        LifeRandomRepository(
            db = get<AppDatabase>(),
            migration = get(),
            reading = get(),
            mailbox = get(),
        )
    }

    single {
        CrossAppOperationHandlerRegistry(
            listOf(MoveObjectReferenceOperationHandler(get()))
        )
    }

    single {
        CrossAppOperationRepository(database = get(), dao = get(), handlers = get())
    }

    single {
        NavigationOriginRepository(dao = get(), json = get())
    }

    single {
        TranslationHistoryRepository(get())
    }

    single {
        GenMediaRepository(get())
    }

    single {
        MediaCreationRepository(context = get(), database = get(), dao = get(), json = get())
    }

    single {
        FilesRepository(get())
    }

    single {
        FavoriteRepository(get())
    }

    single {
        val context: Context = get()
        WorkspaceManager(
            baseDir = File(context.filesDir, "workspaces"),
            shellRunner = ProotShellRunner(
                nativeLibraryDir = File(context.applicationInfo.nativeLibraryDir),
            ),
            // 同一份挂载表同时用于 PRoot 的 -b 参数 (命令执行与终端)、文件工具的路径解析和写入审批, 避免多处漂移
            bindMounts = listOf(
                WorkspaceBindMount(
                    source = File(context.filesDir, FileFolders.SKILLS).apply { mkdirs() },
                    target = "/skills",
                    writable = true,
                ),
                WorkspaceBindMount(
                    source = File(context.filesDir, FileFolders.BUILTIN_SKILLS).apply { mkdirs() },
                    target = "/builtin_skills",
                ),
                WorkspaceBindMount(
                    source = ToolOutputStartupRetention.liveDirectory().apply { mkdirs() },
                    target = "/tool_outputs",
                ),
                WorkspaceBindMount(
                    source = File(context.filesDir, FileFolders.UPLOAD).apply { mkdirs() },
                    target = "/upload",
                ),
            ),
        )
    }

    single {
        RootfsInstaller(get())
    }

    single {
        SshConnectionPool()
    } onClose { it?.close() }

    single {
        WorkspaceRepository(get(), get(), get(), get(), get())
    }

    single {
        FilesManager(get(), get(), get())
    }

    single {
        SkillManager(get(), get())
    }

    single {
        DeepSeekMigrator(get(), get(), get(), get())
    }
    single {
        ChatGptExportMigrator(get(), get(), get(), get())
    }
    single {
        RikkaHubBackupMigrator(get(), get(), get(), get())
    }
}
