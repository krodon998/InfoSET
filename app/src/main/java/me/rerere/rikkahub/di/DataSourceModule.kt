package me.rerere.rikkahub.di

import me.rerere.rikkahub.data.sync.withMigrationGuard
import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.HttpHeaders
import io.pebbletemplates.pebble.PebbleEngine
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.Json
import me.rerere.ai.core.VaultToolRequest
import me.rerere.ai.provider.ProviderManager
import me.rerere.common.http.AcceptLanguageBuilder
import me.rerere.mediagen.provider.MediaGenerationManager
import me.rerere.oauth.OAuthHttpClient
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.data.ai.AIRequestInterceptor
import me.rerere.rikkahub.data.ai.ConversationMetaGenerator
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.ai.MemoryConsolidator
import me.rerere.ai.provider.providers.openai.isDirectOfficialOpenAITextEndpoint
import me.rerere.rikkahub.data.ai.RequestLoggingInterceptor
import me.rerere.rikkahub.data.ai.TranslationHandler
import me.rerere.rikkahub.data.ai.UsageRecorder
import me.rerere.rikkahub.data.ai.account.GitHubAccountManager
import me.rerere.rikkahub.data.ai.account.GitHubCredentialVault
import me.rerere.rikkahub.data.ai.account.ProviderAccountManager
import me.rerere.rikkahub.data.ai.account.ProviderCredentialVault
import me.rerere.rikkahub.data.ai.credentialHeaders
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.ai.transformers.AssistantTemplateLoader
import me.rerere.rikkahub.data.ai.transformers.TemplateTransformer
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.fts.MessageFtsManager
import me.rerere.rikkahub.data.remote.ModelsDevUpdater
import me.rerere.rikkahub.data.remote.RemoteFileStore
import me.rerere.rikkahub.data.remote.RikkaHubAPI
import me.rerere.rikkahub.data.remote.SettingsProxyAuthenticator
import me.rerere.rikkahub.data.remote.SettingsProxySelector
import me.rerere.rikkahub.data.remote.SettingsSocks5Authenticator
import me.rerere.rikkahub.data.remote.SponsorAPI
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.GitHubHomeGateway
import me.rerere.rikkahub.data.runtime.ModelRoutingEngine
import me.rerere.rikkahub.data.runtime.ProviderAvailabilityRepository
import me.rerere.rikkahub.data.runtime.ProviderRuntimeQuotaRepository
import me.rerere.rikkahub.data.runtime.RuntimeExecutionStore
import me.rerere.rikkahub.data.runtime.RuntimeFactStore
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.data.runtime.RuntimeReconcileCoordinator
import me.rerere.rikkahub.data.sync.BackupManager
import me.rerere.rikkahub.data.sync.S3Sync
import me.rerere.rikkahub.data.sync.webdav.WebDavSync
import me.rerere.rikkahub.service.AireNudgeRuntime
import me.rerere.rikkahub.service.memoryDreamKeepAlive
import me.rerere.search.SearchService
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import org.koin.dsl.module
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

val dataSourceModule = module {
    single {
        SettingsStore(context = get(), scope = get())
    }

    single {
        val context: Context = get()
        val settings = get<SettingsStore>()
        // Room opens lazily on its query executor. A first write must not outrun the settings observer.
        val db = AppDatabaseFactory.create(context, inboxRecipient = {
            val loaded = settings.settingsFlow.value.takeUnless { it.init }
                ?: kotlinx.coroutines.runBlocking { settings.awaitLoaded() }
            loaded.assistants.firstOrNull { it.id == loaded.assistantId }?.id?.toString().orEmpty()
        })
        get<AppScope>().launch {
            settings.awaitLoaded()
            settings.settingsFlow.map { current ->
                current.assistants.firstOrNull { it.id == current.assistantId }?.id?.toString().orEmpty()
            }.distinctUntilChanged().collect { actor ->
                me.rerere.rikkahub.data.ai.tools.HomeToolAccess.initialize(context, actor)
                db.sharedStateDao().setEventRule(me.rerere.rikkahub.data.db.entity.AireEventRule("", "bound", actor))
            }
        }
        db
    }

    single {
        AssistantTemplateLoader(settingsStore = get())
    }

    single {
        val engine = PebbleEngine.Builder()
            .loader(get<AssistantTemplateLoader>())
            .defaultLocale(Locale.getDefault())
            .autoEscaping(false)
            .build()
        // 消息模板按助手 ID 缓存，内容取自设置，设置变了就让已编译的模板失效
        val settingsStore = get<SettingsStore>()
        get<AppScope>().launch {
            settingsStore.settingsFlow.collect { engine.templateCache.invalidateAll() }
        }
        engine
    }

    single { TemplateTransformer(engine = get(), settingsStore = get()) }

    single {
        get<AppDatabase>().conversationDao()
    }

    single {
        get<AppDatabase>().memoryDao()
    }

    single {
        get<AppDatabase>().memoryAtomDao()
    }

    single {
        get<AppDatabase>().memoryGalaxyDao()
    }

    single {
        get<AppDatabase>().memoryConsolidationDao()
    }

    single {
        get<AppDatabase>().genMediaDao()
    }

    single {
        get<AppDatabase>().messageNodeDao()
    }

    single {
        get<AppDatabase>().managedFileDao()
    }

    single {
        get<AppDatabase>().favoriteDao()
    }

    single {
        get<AppDatabase>().workspaceDao()
    }

    single {
        get<AppDatabase>().folderDao()
    }

    single {
        get<AppDatabase>().mediaCreationDao()
    }

    single {
        get<AppDatabase>().translationHistoryDao()
    }

    single {
        get<AppDatabase>().usageRecordDao()
    }

    single {
        get<AppDatabase>().mailboxLetterDao()
    }

    single {
        get<AppDatabase>().daddyHomeDao()
    }

    single {
        get<AppDatabase>().sharedStateDao()
    }

    single {
        get<AppDatabase>().dynamicPostDao()
    }

    single {
        get<AppDatabase>().objectReferenceDao()
    }

    single {
        get<AppDatabase>().crossAppOperationDao()
    }

    single {
        get<AppDatabase>().navigationOriginDao()
    }

    single {
        get<AppDatabase>().recoveryScheduleDao()
    }

    single {
        get<AppDatabase>().habitatRoomDao()
    }

    single { DaddyHomeRepository(dao = get()) }

    single { RuntimeFactStore(database = get(), usageDao = get()) }

    single {
        UsageRecorder(
            dao = get(),
            scope = get<AppScope>(),
            runtimeFacts = get<me.rerere.rikkahub.data.runtime.RuntimeFactStore>()
        )
    }

    single {
        MessageFtsManager(get())
    }

    single {
        McpManager(
            settingsStore = get(),
            appScope = get(),
            filesManager = get(),
            githubAccountManager = get(),
            daddyHomeRepository = get(),
            diagnosticCenter = get(),
        )
    }

    single {
        me.rerere.rikkahub.data.repository.DreamMaintenance(get(), get(), get(), get(), get(), get(), get(), get<Context>().applicationContext)
    }

    single {
        val syncContext = get<Context>().applicationContext
        MemoryConsolidator(
            ledgerCacheDir = java.io.File(syncContext.noBackupFilesDir, "memory-ledger-cursors"),
            ledgerProofContext = syncContext,
            onMemoryChanged = { id -> me.rerere.rikkahub.service.enqueueDreamSync(syncContext, id) },
            maintenance = get(),
            runtimeModelExecutor = get(),
            memoryRepository = get(),
            atomicMemoryRepository = get(),
            memoryGalaxyRepository = get(),
            memoryGalaxyService = get(),
            universeAnalysisRunner = get(),
            eventRunner = get(),
            database = get(),
            conversationRepo = get(),
            consolidationDao = get(),
            settingsStore = get(),
        )
    }

    single {
        MemoryConsolidationScheduler(
            scope = get<AppScope>(),
            worker = get<MemoryConsolidator>(),
            keepAlive = memoryDreamKeepAlive(get<Context>()),
            isAppVisible = { ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) },
            diagnosticCenter = get(),
        )
    }

    single {
        TranslationHandler(runtimeModelExecutor = get())
    }

    single {
        ConversationMetaGenerator(runtimeModelExecutor = get())
    }

    single<OkHttpClient> {
        val settingsStore: SettingsStore = get()
        val acceptLang = AcceptLanguageBuilder.fromAndroid(get())
            .build()
        java.net.Authenticator.setDefault(SettingsSocks5Authenticator(settingsStore))
        val initialNetworkSetting = settingsStore.settingsFlow.value.networkSetting
        val appliedProxySetting = AtomicReference(
            Triple(
                initialNetworkSetting.proxyUrl,
                initialNetworkSetting.proxyUsername,
                initialNetworkSetting.proxyPassword,
            )
        )
        val httpLogger = HttpLoggingInterceptor().apply {
            credentialHeaders.forEach(::redactHeader)
            level = HttpLoggingInterceptor.Level.HEADERS
        }
        lateinit var client: OkHttpClient
        client = OkHttpClient.Builder().withMigrationGuard()
            .proxySelector(SettingsProxySelector(settingsStore))
            .proxyAuthenticator(SettingsProxyAuthenticator(settingsStore))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.MINUTES)
            .writeTimeout(120, TimeUnit.SECONDS)
            .followSslRedirects(true)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val networkSetting = settingsStore.settingsFlow.value.networkSetting
                val currentProxySetting = Triple(
                    networkSetting.proxyUrl,
                    networkSetting.proxyUsername,
                    networkSetting.proxyPassword,
                )
                if (appliedProxySetting.getAndSet(currentProxySetting) != currentProxySetting) {
                    client.connectionPool.evictAll()
                }

                val originalRequest = chain.request()
                val requestBuilder = originalRequest.newBuilder()
                    .addHeader(HttpHeaders.AcceptLanguage, acceptLang)

                if (originalRequest.header(HttpHeaders.UserAgent) == null) {
                    val userAgent = settingsStore.settingsFlow.value.networkSetting.userAgent
                        .trim()
                        .ifEmpty { "InfoSET-Android/${BuildConfig.VERSION_NAME}" }
                    requestBuilder.addHeader(HttpHeaders.UserAgent, userAgent)
                }

                chain.proceed(requestBuilder.build())
            }
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val contentTypeHeader = request.header("Content-Type")
                if (
                    contentTypeHeader != null &&
                    contentTypeHeader.contains(";") &&
                    contentTypeHeader.substringBefore(";").trim().equals("application/json", ignoreCase = true)
                ) {
                    chain.proceed(
                        request.newBuilder()
                            .header("Content-Type", contentTypeHeader.substringBefore(";").trim())
                            .build()
                    )
                } else {
                    chain.proceed(request)
                }
            }
            .addNetworkInterceptor(RequestLoggingInterceptor())
            .addInterceptor(AIRequestInterceptor())
            .addInterceptor { chain ->
                if (chain.request().tag(VaultToolRequest::class.java) != null ||
                    chain.request().url.isDirectOfficialOpenAITextEndpoint()) {
                    chain.proceed(chain.request())
                } else {
                    httpLogger.intercept(chain)
                }
            }
            .build()
        client.also { SearchService.init(it, get()) }
    }

    single {
        SponsorAPI.create(get())
    }

    single {
        ModelsDevUpdater(context = get(), client = get())
    }

    single {
        ProviderAccountManager(
            settingsStore = get(),
            appScope = get(),
            client = get(),
            credentialVault = get(),
        )
    }

    single { ProviderCredentialVault.create(get()) }
    single { GitHubCredentialVault.create(get()) }

    single { RuntimeExecutionStore.create(get()) }
    single { ProviderAvailabilityRepository(accounts = get()) }
    single { ProviderRuntimeQuotaRepository(providerManager = get()) }
    single {
        ModelRoutingEngine(
            settingsStore = get(),
            availability = get(),
            quota = get(),
            usageDao = get(),
            runtimeStore = get(),
            runtimeFacts = get(),
            daddyHome = get(),
        )
    }
    single {
        RuntimeReconcileCoordinator(
            scope = get(),
            settingsStore = get(),
            accounts = get(),
            mcpManager = get(),
            daddyHome = get(),
            engine = get(),
        )
    }
    single { me.rerere.rikkahub.data.runtime.MemoryMeter(get()) }
    single {
        RuntimeModelExecutor(
            meter = get(),
            providerManager = get(),
            usageRecorder = get(),
            routingEngine = get(),
            runtimeFacts = get(),
            settingsStore = get(),
        )
    }

    single {
        AireNudgeRuntime(
            context = get(),
            settingsStore = get(),
            home = get(),
            habitat = get(),
            tasks = get(),
            sharedState = get(),
            runtimeModels = get(),
            archive = get(),
            chat = lazy { get<me.rerere.rikkahub.service.ChatService>() },
        )
    }

    single {
        GitHubAccountManager(
            appScope = get(),
            httpClient = get(),
            oauthClient = OAuthHttpClient(get()),
            vault = get(),
            clientId = BuildConfig.GITHUB_OAUTH_CLIENT_ID,
        )
    }

    single {
        GitHubHomeGateway(
            httpClient = get(),
            accountManager = get(),
            homeRepository = get(),
            workspaceRepository = get(),
        )
    }

    single {
        ProviderManager(client = get(), context = get(), accountCredentials = get<ProviderAccountManager>())
    }

    single { BackupManager(context = get(), database = get(), settingsStore = get(), json = get()) }

    single {
        WebDavSync(
            backupManager = get(),
            context = get(),
            httpClient = get()
        )
    }

    single<HttpClient> {
        HttpClient(OkHttp) {
            engine {
                config {
                    withMigrationGuard()
                    connectTimeout(20, TimeUnit.SECONDS)
                    readTimeout(10, TimeUnit.MINUTES)
                    writeTimeout(120, TimeUnit.SECONDS)
                    followSslRedirects(true)
                    followRedirects(true)
                    retryOnConnectionFailure(true)
                }
            }
        }
    }

    single {
        S3Sync(
            backupManager = get(),
            context = get(),
            httpClient = get()
        )
    }

    single {
        RemoteFileStore(
            settingsStore = get(),
            httpClient = get(),
            scope = get<AppScope>()
        )
    }

    single {
        MediaGenerationManager(client = get())
    }

    single<Retrofit> {
        Retrofit.Builder()
            .baseUrl("https://api.rikka-ai.com")
            .addConverterFactory(get<Json>().asConverterFactory("application/json; charset=UTF8".toMediaType()))
            .build()
    }

    single<RikkaHubAPI> {
        get<Retrofit>().create(RikkaHubAPI::class.java)
    }
}
