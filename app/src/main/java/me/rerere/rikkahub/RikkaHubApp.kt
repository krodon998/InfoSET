package me.rerere.rikkahub

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.runtime.Composer
import androidx.compose.runtime.tooling.ComposeStackTraceMode
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.rerere.common.android.appTempFolder
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.remote.ModelsDevUpdater
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.RecoveryReconcileReason
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.runtime.ModelRoutingEngine
import me.rerere.rikkahub.data.runtime.RuntimeReconcileCoordinator
import me.rerere.rikkahub.data.runtime.RuntimeReconcileTrigger
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.sync.BackupManager
import me.rerere.rikkahub.data.sync.RestoreFailedException
import me.rerere.rikkahub.data.sync.ToolOutputStartupRetention
import me.rerere.rikkahub.di.appModule
import me.rerere.rikkahub.di.dataSourceModule
import me.rerere.rikkahub.di.repositoryModule
import me.rerere.rikkahub.di.viewModelModule
import me.rerere.rikkahub.service.MediaCreationService
import me.rerere.rikkahub.service.WebServerService
import me.rerere.rikkahub.utils.CrashHandler
import me.rerere.rikkahub.utils.DatabaseUtil
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.workspace.WorkspaceManager
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.androidx.workmanager.koin.workManagerFactory
import org.koin.core.context.startKoin
import java.io.File

private const val TAG = "RikkaHubApp"

const val CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID = "chat_completed"
const val CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID = "chat_live_update"
const val WEB_SERVER_NOTIFICATION_CHANNEL_ID = "web_server"
const val MEDIA_CREATION_NOTIFICATION_CHANNEL_ID = "media_creation"
const val MEMORY_DREAM_NOTIFICATION_CHANNEL_ID = "memory_dream"
const val REMINDER_NOTIFICATION_CHANNEL_ID = "infoset_reminders"
const val MAILBOX_NOTIFICATION_CHANNEL_ID = "infoset_mailbox"
const val MOMENT_POST_NOTIFICATION_CHANNEL_ID = "infoset_now_posts"
const val MOMENT_COMMENT_NOTIFICATION_CHANNEL_ID = "infoset_now_comments"
const val MOMENT_REACTION_NOTIFICATION_CHANNEL_ID = "infoset_now_reactions"

class RikkaHubApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Restore files and settings before eager Koin singletons or workers can access them.
        var restored = false
        try {
            restored = runBlocking(Dispatchers.IO) {
                BackupManager.applyPendingRestore(this@RikkaHubApp, JsonInstant)
            }
            if (restored) {
                Toast.makeText(this, R.string.backup_page_restore_success, Toast.LENGTH_LONG).show()
            }
        } catch (e: RestoreFailedException) {
            Log.e(TAG, "Backup restore rolled back", e)
            Toast.makeText(this, "备份恢复失败，已保留原数据。请重新导入备份。", Toast.LENGTH_LONG).show()
        }
        // Withdraw stale globally mounted output access before any tools/workers
        // can read it. Retain only in private, unmounted migration quarantine.
        try {
            ToolOutputStartupRetention.withdrawLiveMount(filesDir, noBackupFilesDir)
        } catch (failure: Exception) {
            Log.e(TAG, "Migration output custody unavailable; stale tool mount not enabled", failure)
            Toast.makeText(this, "旧工具结果保全失败，未启动工具。请保留原应用数据并检查存储。", Toast.LENGTH_LONG).show()
            throw IllegalStateException("TOOL_OUTPUT_RETENTION_FAILED", failure)
        }
        startKoin {
            androidLogger()
            androidContext(this@RikkaHubApp)
            workManagerFactory()
            modules(appModule, viewModelModule, dataSourceModule, repositoryModule)
        }
        this.createNotificationChannel()

        // set cursor window size to 32MB
        DatabaseUtil.setCursorWindowSize(32 * 1024 * 1024)

        // install crash handler
        CrashHandler.install(this)

        // delete temp files
        deleteTempFiles()

        // cleanup workspace temp dirs (proot + rootfs /tmp)
        cleanupWorkspaceTempDirs()

        // check workspace integrity (mark workspaces with missing files as broken after backup restore)
        checkWorkspaceIntegrity()

        // sync upload files to DB
        syncManagedFiles()

        // Extract builtin skills from assets after install/update
        extractBuiltinSkills()

        // Load models.dev data for model capability matching, then refresh it in background
        updateModelsDev()

        // Start WebServer if enabled in settings
        startWebServerIfEnabled()

        // Resume media generations interrupted by the last process death
        resumeMediaCreations()
        resumeMemoryConsolidation()
        get<AppScope>().launch(Dispatchers.IO) {
            me.rerere.rikkahub.service.observeMemorySyncSchedule(this@RikkaHubApp, get())
        }
        get<AppScope>().launch(Dispatchers.IO) {
            me.rerere.rikkahub.data.memory.universe.analyzer.observeUniverseAnalysisSchedule(
                this@RikkaHubApp,
                get(),
            )
        }
        resumeRecoveryScheduler(restored)
        resumeRuntime(restored)
        resumeAireNudgeScheduler()
        resumeCrossAppIncidentRecovery(restored)

        // Increment launch count
        incrementLaunchCount()

        // Composer.setDiagnosticStackTraceMode(ComposeStackTraceMode.Auto)
    }

    private fun resumeMediaCreations() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<MediaCreationService>().resumePending()
            }.onFailure {
                Log.e(TAG, "resumeMediaCreations failed", it)
            }
        }
    }

    private fun resumeMemoryConsolidation() {
        // 应用被切走后进程随时可能被冻结，等不到空闲计时结束，这时直接开始整理
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) get<MemoryConsolidationScheduler>().onAppHidden()
            }
        )
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<MemoryConsolidationScheduler>().resumePending()
            }.onFailure {
                Log.e(TAG, "resumeMemoryConsolidation failed", it)
            }
        }
    }

    private fun resumeRecoveryScheduler(restored: Boolean) {
        get<AppScope>().launch(Dispatchers.IO) {
            try { me.rerere.rikkahub.data.repository.DiscountReviewQueue.recover(applicationContext, restored) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { Log.w(TAG, "Official review recovery unavailable; not resubmitting") }
        }
        get<AppScope>().launch(Dispatchers.IO) {
            try {
                me.rerere.rikkahub.data.repository.ScheduledLocalActions.loadAndRecover(applicationContext, restored)
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { Log.w(TAG, "Fixed local actions recovery unavailable; no action dispatched") }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_START) {
                    get<AppScope>().launch(Dispatchers.IO) {
                        runCatching {
                            get<RecoverySchedulerRepository>().reconcile(RecoveryReconcileReason.APP_START)
                        }.onFailure {
                            Log.e(TAG, "reconcileRecoverySchedulerOnForeground failed", it)
                        }
                    }
                }
            }
        )
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<RecoverySchedulerRepository>().reconcile(
                    reason = if (restored) {
                        RecoveryReconcileReason.RESTORE
                    } else {
                        RecoveryReconcileReason.APP_START
                    },
                )
            }.onFailure {
                Log.e(TAG, "resumeRecoveryScheduler failed", it)
            }
        }
    }

    private fun resumeRuntime(restored: Boolean) {
        get<RuntimeReconcileCoordinator>().start()
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_START) {
                    get<AppScope>().launch(Dispatchers.IO) {
                        runCatching {
                            get<ModelRoutingEngine>().reconcile(RuntimeReconcileTrigger.APP_START)
                        }.onFailure {
                            Log.e(TAG, "reconcileRuntimeOnForeground failed", it)
                        }
                    }
                }
            }
        )
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                val engine = get<ModelRoutingEngine>()
                engine.reconcile(RuntimeReconcileTrigger.PROCESS_START)
                if (restored) engine.reconcile(RuntimeReconcileTrigger.RESTORE)
            }.onFailure {
                Log.e(TAG, "resumeRuntime failed", it)
            }
        }
    }

    private fun resumeAireNudgeScheduler() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                me.rerere.rikkahub.service.observeAireNudgeSchedule(
                    context = this@RikkaHubApp,
                    store = get(),
                    runtime = get(),
                )
            }.onFailure {
                Log.e(TAG, "observeAireNudgeSchedule failed", it)
            }
        }
    }

    private fun resumeCrossAppIncidentRecovery(restored: Boolean) {
        if (!restored) return
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<CrossAppOperationRepository>().reconcileRestoredIncidents()
            }.onFailure {
                Log.e(TAG, "resumeCrossAppIncidentRecovery failed", it)
            }
        }
    }

    private fun incrementLaunchCount() {
        get<AppScope>().launch {
            runCatching {
                val count = get<SettingsStore>().incrementLaunchCount()
                Log.i(TAG, "incrementLaunchCount: $count")
            }.onFailure {
                Log.e(TAG, "incrementLaunchCount failed", it)
            }
        }
    }

    private fun cleanupWorkspaceTempDirs() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<WorkspaceManager>().cleanupAllTempDirs()
            }.onFailure {
                Log.e(TAG, "cleanupWorkspaceTempDirs failed", it)
            }
        }
    }

    private fun checkWorkspaceIntegrity() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<WorkspaceRepository>().checkIntegrity()
            }.onFailure {
                Log.e(TAG, "checkWorkspaceIntegrity failed", it)
            }
        }
    }

    private fun deleteTempFiles() {
        get<AppScope>().launch(Dispatchers.IO) {
            val dir = appTempFolder
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }
    }

    private fun extractBuiltinSkills() {
        get<AppScope>().launch(Dispatchers.IO) {
            get<SettingsStore>().awaitLoaded()
            get<SkillManager>().pruneOrphanedEnabledSkills()
        }
    }

    private fun updateModelsDev() {
        get<AppScope>().launch {
            get<ModelsDevUpdater>().start()
        }
    }

    private fun syncManagedFiles() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<FilesManager>().syncFolder()
            }.onFailure {
                Log.e(TAG, "syncManagedFiles failed", it)
            }
        }
    }

    private fun startWebServerIfEnabled() {
        get<AppScope>().launch {
            runCatching {
                delay(500)
                val settings = get<SettingsStore>().awaitLoaded()
                if (settings.webServerEnabled) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this@RikkaHubApp,
                            android.Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        Log.w(TAG, "startWebServerIfEnabled: notification permission not granted, skipping")
                        return@launch
                    }
                    if (Build.VERSION.SDK_INT >= 37 &&
                        !settings.webServerLocalhostOnly &&
                        ContextCompat.checkSelfPermission(
                            this@RikkaHubApp,
                            android.Manifest.permission.ACCESS_LOCAL_NETWORK
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        Log.w(TAG, "startWebServerIfEnabled: local network permission not granted, skipping")
                        return@launch
                    }
                    val intent = Intent(this@RikkaHubApp, WebServerService::class.java).apply {
                        action = WebServerService.ACTION_START
                        putExtra(WebServerService.EXTRA_PORT, settings.webServerPort)
                        putExtra(WebServerService.EXTRA_LOCALHOST_ONLY, settings.webServerLocalhostOnly)
                    }
                    startForegroundService(intent)
                }
            }.onFailure {
                Log.e(TAG, "startWebServerIfEnabled failed", it)
            }
        }
    }

    private fun createNotificationChannel() {
        val notificationManager = NotificationManagerCompat.from(this)
        val chatCompletedChannel = NotificationChannelCompat
            .Builder(
                CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID,
                NotificationManagerCompat.IMPORTANCE_HIGH
            )
            .setName(getString(R.string.notification_channel_chat_completed))
            .setVibrationEnabled(true)
            .build()
        notificationManager.createNotificationChannel(chatCompletedChannel)

        val chatLiveUpdateChannel = NotificationChannelCompat
            .Builder(
                CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID,
                NotificationManagerCompat.IMPORTANCE_LOW
            )
            .setName(getString(R.string.notification_channel_chat_live_update))
            .setVibrationEnabled(false)
            .build()
        notificationManager.createNotificationChannel(chatLiveUpdateChannel)

        val webServerChannel = NotificationChannelCompat
            .Builder(WEB_SERVER_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(getString(R.string.notification_channel_web_server))
            .setVibrationEnabled(false)
            .setShowBadge(false)
            .build()
        notificationManager.createNotificationChannel(webServerChannel)

        val mediaCreationChannel = NotificationChannelCompat
            .Builder(MEDIA_CREATION_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(getString(R.string.media_creation_title))
            .build()
        notificationManager.createNotificationChannel(mediaCreationChannel)

        val memoryDreamChannel = NotificationChannelCompat
            .Builder(MEMORY_DREAM_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(getString(R.string.memory_dream_title))
            .setVibrationEnabled(false)
            .setShowBadge(false)
            .build()
        notificationManager.createNotificationChannel(memoryDreamChannel)

        val reminderChannel = NotificationChannelCompat
            .Builder(REMINDER_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName("InfoSET 提醒")
            .setVibrationEnabled(true)
            .build()
        notificationManager.createNotificationChannel(reminderChannel)

        val mailboxChannel = NotificationChannelCompat
            .Builder(MAILBOX_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName("InfoSET 信箱")
            .setVibrationEnabled(true)
            .build()
        notificationManager.createNotificationChannel(mailboxChannel)

        notificationManager.createNotificationChannel(
            NotificationChannelCompat
                .Builder(MOMENT_POST_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName("此刻 · 新动态")
                .setVibrationEnabled(true)
                .build()
        )
        notificationManager.createNotificationChannel(
            NotificationChannelCompat
                .Builder(MOMENT_COMMENT_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName("此刻 · 评论与回复")
                .setVibrationEnabled(true)
                .build()
        )
        notificationManager.createNotificationChannel(
            NotificationChannelCompat
                .Builder(MOMENT_REACTION_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName("此刻 · Reaction")
                .setVibrationEnabled(false)
                .build()
        )
    }

    override fun onTerminate() {
        super.onTerminate()
        get<AppScope>().cancel()
        stopService(Intent(this, WebServerService::class.java))
    }
}

class AppScope : CoroutineScope by CoroutineScope(
    SupervisorJob() +
        Dispatchers.Main +
        CoroutineName("AppScope") +
        CoroutineExceptionHandler { _, e ->
            Log.e(TAG, "AppScope exception", e)
        }
)
