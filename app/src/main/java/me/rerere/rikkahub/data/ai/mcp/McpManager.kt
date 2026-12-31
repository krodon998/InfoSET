package me.rerere.rikkahub.data.ai.mcp

import me.rerere.rikkahub.data.sync.withMigrationGuard
import me.rerere.ai.core.ToolUnavailableException
import me.rerere.ai.core.isPrivateVaultTool
import android.content.Context
import androidx.core.net.toUri
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpResponseValidator
import me.rerere.rikkahub.service.AppDiagnosticCenter
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.sse.SSE
import io.ktor.serialization.kotlinx.json.json
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.ui.UIMessagePart
import me.rerere.oauth.CustomTabsOAuthAuthorizationLauncher
import me.rerere.oauth.OAuthHttpClient
import me.rerere.oauth.OAuthLoopbackCallbackServer
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.account.GitHubAccountManager
import me.rerere.rikkahub.data.ai.account.GitHubAuth
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.saveUploadFromBytes
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.ActivityResult
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.utils.JsonInstant
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid

/**
 * MCP 子系统的公共入口。
 *
 * 这里仅协调配置、OAuth、连接注册表与 UI 内容转换；单个服务器的连接状态机由
 * [McpSessionRegistry] 管理，OAuth 协议细节由 [McpOAuthCoordinator] 管理。
 */
class McpManager(
    private val settingsStore: SettingsStore,
    private val appScope: AppScope,
    private val filesManager: FilesManager,
    private val githubAccountManager: GitHubAccountManager,
    daddyHomeRepository: DaddyHomeRepository,
    private val diagnosticCenter: AppDiagnosticCenter,
) {
    private val githubCallGuard = GitHubMcpCallGuard(githubAccountManager, daddyHomeRepository)
    private val okHttpClient = OkHttpClient.Builder().withMigrationGuard()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(120, TimeUnit.SECONDS)
        .followSslRedirects(true)
        .followRedirects(true)
        .build()

    private val httpClient = HttpClient(OkHttp) {
        engine {
            preconfigured = okHttpClient
        }
        install(ContentNegotiation) {
            json(Json {
                prettyPrint = true
                isLenient = true
            })
        }
        HttpResponseValidator { validateResponse { McpSetupTrace.observe(it) } }
        install(SSE)
    }

    private val statusStore = McpStatusStore()
    private val oauthCallbackServer = OAuthLoopbackCallbackServer(
        port = MCP_OAUTH_CALLBACK_PORT,
        callbackPath = MCP_OAUTH_CALLBACK_PATH,
    )
    private val oauthCoordinator = McpOAuthCoordinator(
        settingsStore = settingsStore,
        appScope = appScope,
        oauthClient = OAuthHttpClient(okHttpClient),
        discoveryClient = McpOAuthDiscoveryClient(okHttpClient),
        callbackServer = oauthCallbackServer,
        authorizationLauncher = CustomTabsOAuthAuthorizationLauncher,
        updateStatus = statusStore::update,
    )
    private val sessionRegistry = McpSessionRegistry(
        settingsStore = settingsStore,
        appScope = appScope,
        httpClient = httpClient,
        oauthCoordinator = oauthCoordinator,
        statusStore = statusStore,
        runtimeHeadersProvider = McpRuntimeHeadersProvider { config ->
            if (config.isOfficialGitHubMcp()) {
                githubAccountManager.authorizationHeader()?.let(::listOf).orEmpty()
            } else {
                emptyList()
            }
        },
    )

    init {
        appScope.launch {
            settingsStore.settingsFlow
                .map { settings -> settings.mcpServers }
                .distinctUntilChanged()
                .collect(sessionRegistry::reconcile)
        }
        appScope.launch {
            githubAccountManager.status
                .map { it::class }
                .distinctUntilChanged()
                .collect {
                    sessionRegistry.reconnectWhere(McpServerConfig::isOfficialGitHubMcp)
                }
        }
    }

    val syncingStatus: StateFlow<Map<Uuid, McpStatus>>
        get() = statusStore.status

    fun getClient(config: McpServerConfig): Client? = sessionRegistry.getClient(config.id)

    fun getStatus(config: McpServerConfig): Flow<McpStatus> = sessionRegistry.getStatus(config.id)

    fun getAllAvailableTools(assistant: Assistant): List<Triple<Uuid, String, McpTool>> {
        val settings = settingsStore.settingsFlow.value
        return settings.mcpServers
            .filter { it.commonOptions.enable && it.id in assistant.mcpServers }
            .flatMap { server ->
                server.commonOptions.tools
                    .filter { tool -> tool.enable && !isPrivateVaultTool(tool.name) }
                    .map { tool -> Triple(server.id, server.commonOptions.name, tool) }
            }
    }

    suspend fun callTool(serverId: Uuid, toolName: String, args: JsonObject): List<UIMessagePart> {
        if (isPrivateVaultTool(toolName)) return listOf(UIMessagePart.Text("请使用受保护阅读入口"))
        val config = settingsStore.settingsFlow.value.mcpServers.find { it.id == serverId }
        val authorizedCall = if (config?.isOfficialGitHubMcp() == true) {
            githubCallGuard.authorize(toolName, args)
        } else {
            null
        }
        val startedAt = System.currentTimeMillis()
        val result = try {
            sessionRegistry.callTool(serverId, toolName, args).also {
                authorizedCall?.let { call ->
                    githubCallGuard.complete(
                        call = call,
                        result = ActivityResult.SUCCEEDED,
                        waitingDurationMs = System.currentTimeMillis() - startedAt,
                    )
                }
            }
        } catch (e: CancellationException) {
            authorizedCall?.let { call ->
                githubCallGuard.complete(
                    call = call,
                    result = ActivityResult.CANCELLED,
                    waitingDurationMs = System.currentTimeMillis() - startedAt,
                    failure = e,
                )
            }
            throw e
        } catch (e: McpClientUnavailableException) {
            authorizedCall?.let { call ->
                githubCallGuard.complete(
                    call = call,
                    result = ActivityResult.FAILED,
                    waitingDurationMs = System.currentTimeMillis() - startedAt,
                    failure = e,
                )
            }
            throw ToolUnavailableException(
                toolKey = mcpRuntimeToolKey(serverId, toolName),
                safeReason = e.message ?: "mcp_client_unavailable",
            )
        } catch (e: Exception) {
            authorizedCall?.let { call ->
                githubCallGuard.complete(
                    call = call,
                    result = ActivityResult.FAILED,
                    waitingDurationMs = System.currentTimeMillis() - startedAt,
                    failure = e,
                )
            }
            val status = statusStore.status.value[serverId]
            if (status != null && status !is McpStatus.Connected) {
                throw ToolUnavailableException(
                    toolKey = mcpRuntimeToolKey(serverId, toolName),
                    safeReason = "mcp_not_connected",
                )
            }
            throw e
        }
        return result.content.map { content ->
            when (content) {
                is TextContent -> UIMessagePart.Text(content.text)
                is ImageContent -> convertImageContentToFilePart(content)
                else -> UIMessagePart.Text(JsonInstant.encodeToString(content))
            }
        }
    }

    internal fun fixedReadCandidates(assistant: Assistant): List<Pair<McpServerConfig, McpTool>> {
        val all = getAllAvailableTools(assistant)
        return settingsStore.settingsFlow.value.mcpServers.flatMap { cfg ->
            all.filter { it.first == cfg.id }.mapNotNull { (_, _, tool) ->
                (cfg to tool).takeIf { fixedMcpReadEligible(cfg, tool) &&
                    cfg.commonOptions.tools.count { stored -> stored.name == tool.name } == 1 }
            }
        }
    }

    internal suspend fun callFixedRead(grant: FixedMcpReadGrant, occurrenceId: String, occurrence: Long,
        authorized: suspend () -> Boolean): FixedMcpReadReceipt? {
        val result = sessionRegistry.callFixedRead(grant, authorized) ?: return null
        if (!authorized()) return null
        val text = result.content.filterIsInstance<TextContent>().map { it.text }.let { blocks ->
            if (blocks.any(String::isNotBlank)) blocks else result.structuredContent?.let { listOf(it.toString()) } ?: blocks
        }
        return fixedMcpResult(occurrenceId, occurrence, System.currentTimeMillis(),
            result.isError == true, text, result.content.any { it !is TextContent })
    }

    suspend fun addClient(config: McpServerConfig) = sessionRegistry.addClient(config)

    suspend fun removeClient(config: McpServerConfig) = sessionRegistry.removeClient(config)

    // Only explicit pull-to-refresh surfaces global cards. Background failures stay in the
    // corresponding MCP row and safe logs instead of interrupting unrelated conversations.
    suspend fun syncAll() {
        sessionRegistry.syncAll()
        statusStore.lastDiagnostics.value.forEach { (id, receipt) ->
            val current = statusStore.status.value[id]
            if (current is McpStatus.Error || current == McpStatus.NeedsAuthorization) {
                diagnosticCenter.report(SafeMcpDiagnosticException(receipt), title = "MCP · ${receipt.summary}")
            }
        }
    }

    internal fun diagnostic(config: McpServerConfig): Flow<String?> =
        statusStore.lastDiagnostics.map { it[config.id]?.safeText() }.distinctUntilChanged()

    fun startAuthorization(config: McpServerConfig, context: Context) {
        oauthCoordinator.startAuthorization(config, context)
    }

    fun cancelAuthorization(config: McpServerConfig) {
        oauthCoordinator.cancelAuthorization(config.id)
    }

    suspend fun clearAuthorization(config: McpServerConfig) {
        val freshConfig = oauthCoordinator.clearAuthorization(config)
        sessionRegistry.addClient(freshConfig)
    }

    private suspend fun convertImageContentToFilePart(image: ImageContent): UIMessagePart.Image {
        val bytes = Base64.decode(image.data)
        val extension = android.webkit.MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(image.mimeType) ?: "bin"
        val entity = filesManager.saveUploadFromBytes(
            bytes = bytes,
            displayName = "mcp_image.$extension",
            mimeType = image.mimeType,
        )
        return UIMessagePart.Image(url = filesManager.getFile(entity).toUri().toString())
    }
}

internal fun mcpRuntimeToolKey(serverId: Uuid, toolName: String): String =
    "mcp:$serverId:$toolName"

internal fun McpServerConfig.isOfficialGitHubMcp(): Boolean =
    serverUrl.trimEnd('/') == GitHubAuth.MCP_ENDPOINT.trimEnd('/')
