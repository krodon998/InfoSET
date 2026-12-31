package me.rerere.rikkahub.data.ai.mcp

import me.rerere.ai.core.ToolTiming
import me.rerere.ai.core.timedToolStage
import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.util.StringValues
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.SseClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.shared.AbstractTransport
import io.modelcontextprotocol.kotlin.sdk.shared.RequestOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.SettingsStore
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

private const val TAG = "McpSessionRegistry"
private const val MAX_RECONNECT_ATTEMPTS = 5
private const val BASE_RECONNECT_DELAY_MS = 1000L
private const val MAX_RECONNECT_DELAY_MS = 30000L

/** 单个 MCP Server 的全部运行时状态。 */
private class McpSession(initialConfig: McpServerConfig) {
    @Volatile
    var config: McpServerConfig = initialConfig

    @Volatile
    var client: Client? = null

    @Volatile
    var connectedConfig: McpServerConfig? = null

    val lifecycleMutex = Mutex()
    var reconnectJob: Job? = null
    var reconnectAttempt: Int = 0
}

private sealed interface ConnectResult {
    data object Success : ConnectResult
    data object Stale : ConnectResult
    data object NeedsAuthorization : ConnectResult
    data object Failed : ConnectResult
}

internal class McpClientUnavailableException(message: String) : IllegalStateException(message)

internal class McpStatusStore {
    private val _status = MutableStateFlow<Map<Uuid, McpStatus>>(emptyMap())
    val status: StateFlow<Map<Uuid, McpStatus>> = _status.asStateFlow()

    fun get(configId: Uuid): Flow<McpStatus> =
        status.map { it[configId] ?: McpStatus.Idle }.distinctUntilChanged()

    fun update(configId: Uuid, status: McpStatus) {
        if (status == McpStatus.Connected) _lastDiagnostics.update { it - configId }
        _status.update { current -> current + (configId to status) }
    }

    private val _lastDiagnostics = MutableStateFlow<Map<Uuid, McpDiagnostic>>(emptyMap())
    val lastDiagnostics = _lastDiagnostics.asStateFlow()

    fun fail(configId: Uuid, receipt: McpDiagnostic, authorize: Boolean = false) {
        _lastDiagnostics.update { it + (configId to receipt) }
        Log.w(TAG, receipt.safeText())
        update(configId, if (authorize) McpStatus.NeedsAuthorization else McpStatus.Error(receipt.summary, receipt.safeText()))
    }

    fun remove(configId: Uuid) {
        _lastDiagnostics.update { it - configId }
        _status.update { current -> current - configId }
    }
}

/** Adds credentials at transport creation time without persisting them in MCP settings. */
internal fun interface McpRuntimeHeadersProvider {
    fun headersFor(config: McpServerConfig): List<Pair<String, String>>
}

/**
 * MCP 连接运行时注册表。
 *
 * 每个 serverId 对应一个 [McpSession]，该 Session 的连接、同步、关闭和重连通过同一把 Mutex 串行执行。
 * Client 只有在 connect 与首次工具同步都成功后才对外可见。
 */
internal class McpSessionRegistry(
    private val settingsStore: SettingsStore,
    private val appScope: AppScope,
    private val httpClient: HttpClient,
    private val oauthCoordinator: McpOAuthCoordinator,
    private val statusStore: McpStatusStore,
    private val runtimeHeadersProvider: McpRuntimeHeadersProvider = McpRuntimeHeadersProvider { emptyList() },
) {
    private val sessions = ConcurrentHashMap<Uuid, McpSession>()

    fun getClient(configId: Uuid): Client? = sessions[configId]?.client

    fun getStatus(configId: Uuid): Flow<McpStatus> = statusStore.get(configId)

    fun reconcile(configs: List<McpServerConfig>) {
        val activeConfigs = configs
            .filter { it.commonOptions.enable && it.commonOptions.name.isNotBlank() }
            .associateBy { it.id }

        (sessions.keys - activeConfigs.keys).forEach { configId ->
            val detached = sessions.remove(configId) ?: return@forEach
            oauthCoordinator.forget(configId)
            statusStore.remove(configId)
            appScope.launch { closeSession(detached) }
        }

        activeConfigs.values.forEach { newConfig ->
            val existing = sessions[newConfig.id]
            if (existing == null) {
                val session = McpSession(newConfig)
                if (sessions.putIfAbsent(newConfig.id, session) == null) {
                    appScope.launch { addClient(newConfig) }
                }
                return@forEach
            }

            val mustReconnect = !hasSameConnectionParameters(existing.config, newConfig)
            existing.config = newConfig
            if (mustReconnect) {
                appScope.launch { addClient(newConfig) }
            }
        }
    }

    suspend fun callTool(serverId: Uuid, toolName: String, args: JsonObject): CallToolResult {
        val session = sessions[serverId]
            ?: throw McpClientUnavailableException("No MCP session for server $serverId")
        val freshConfig = oauthCoordinator.ensureFreshToken(session.config)
        if (!hasSameConnectionParameters(session.connectedConfig, freshConfig)) {
            session.config = freshConfig
            addClient(freshConfig)
        }

        val sdkClient = session.client
            ?: throw McpClientUnavailableException("MCP client $serverId is not connected")
        val config = session.connectedConfig ?: session.config
        Log.i(TAG, "Calling MCP tool on server $serverId")
        return try {
            timedToolStage(ToolTiming.Stage.NETWORK) {
                sdkClient.callTool(
                    request = CallToolRequest(
                        params = CallToolRequestParams(name = toolName, arguments = args),
                    ),
                    options = RequestOptions(timeout = 120.seconds),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (oauthCoordinator.needsAuthorization(config, e)) {
                statusStore.update(config.id, McpStatus.NeedsAuthorization)
            }
            throw e
        }
    }

    /** One pre-approved fixed read from the same live registry/client. No refresh,
     * fallback account, reconnect dispatch, or post-dispatch retry. */
    suspend fun callFixedRead(grant: FixedMcpReadGrant, authorized: suspend () -> Boolean): CallToolResult? {
        val id = runCatching { Uuid.parse(grant.serverId) }.getOrNull() ?: return null
        val session = sessions[id] ?: throw McpClientUnavailableException("fixed_read_not_connected")
        return session.lifecycleMutex.withLock {
            fun exactConfig(): Pair<McpServerConfig, McpTool>? {
                val cfg = settingsStore.settingsFlow.value.mcpServers.singleOrNull { it.id == id } ?: return null
                val tool = cfg.commonOptions.tools.singleOrNull { it.name == grant.toolName } ?: return null
                return (cfg to tool).takeIf { grant.matches(cfg, tool, System.currentTimeMillis()) }
            }
            val (desired, selected) = exactConfig() ?: return@withLock null
            if (sessions[id] !== session || !hasSameConnectionParameters(session.connectedConfig, desired) ||
                !authorized()) return@withLock null
            val client = session.client ?: throw McpClientUnavailableException("fixed_read_not_connected")
            // Revalidate the server's advertised read hint and schema rather than using its old saved description.
            val advertised = client.listTools().tools.singleOrNull { it.name == grant.toolName }
                ?: return@withLock null
            if (advertised.annotations?.readOnlyHint != true || advertised.description != selected.description ||
                advertised.inputSchema.toSchema() != selected.inputSchema || !authorized()) return@withLock null
            val (live, _) = exactConfig() ?: return@withLock null
            if (sessions[id] !== session || session.client !== client ||
                !hasSameConnectionParameters(session.connectedConfig, live)) return@withLock null
            timedToolStage(ToolTiming.Stage.NETWORK) {
                client.callTool(
                    request = CallToolRequest(params = CallToolRequestParams(
                        name = grant.toolName, arguments = grant.arguments)),
                    options = RequestOptions(timeout = 120.seconds),
                )
            }
        }
    }

    suspend fun addClient(configInput: McpServerConfig) {
        // SettingsStore 是配置真源。旧任务排队后可能晚于新配置执行，不能再写回旧快照。
        val desiredConfig = settingsStore.settingsFlow.value.mcpServers.find { it.id == configInput.id }
        if (desiredConfig == null) {
            removeClient(configInput)
            return
        }
        if (!desiredConfig.commonOptions.enable || desiredConfig.commonOptions.name.isBlank()) {
            removeClient(desiredConfig)
            return
        }

        val session = sessions.computeIfAbsent(desiredConfig.id) { McpSession(desiredConfig) }
        session.config = desiredConfig
        connectSession(
            session = session,
            requestedConfig = desiredConfig,
            cancelPendingReconnect = true,
            forceReconnect = false,
        )
    }

    suspend fun removeClient(config: McpServerConfig) {
        val session = sessions.remove(config.id)
        oauthCoordinator.forget(config.id)
        if (session != null) closeSession(session)
        statusStore.remove(config.id)
    }

    suspend fun syncAll() {
        sessions.values.toList().forEach { session -> syncSession(session) }
    }

    suspend fun reconnectWhere(predicate: (McpServerConfig) -> Boolean) {
        sessions.values.toList()
            .filter { predicate(it.config) }
            .forEach { session ->
                connectSession(
                    session = session,
                    requestedConfig = session.config,
                    cancelPendingReconnect = true,
                    forceReconnect = true,
                )
            }
    }

    private suspend fun connectSession(
        session: McpSession,
        requestedConfig: McpServerConfig,
        cancelPendingReconnect: Boolean,
        forceReconnect: Boolean,
    ): ConnectResult = withContext(Dispatchers.IO) {
        session.lifecycleMutex.withLock {
            if (sessions[requestedConfig.id] !== session) return@withLock ConnectResult.Stale
            if (!hasSameConnectionParameters(session.config, requestedConfig)) {
                return@withLock ConnectResult.Stale
            }

            if (cancelPendingReconnect) {
                session.reconnectJob?.cancel()
                session.reconnectJob = null
                session.reconnectAttempt = 0
            }

            val config = oauthCoordinator.ensureFreshToken(session.config)
            session.config = config
            if (!forceReconnect &&
                session.client != null &&
                hasSameConnectionParameters(session.connectedConfig, config)
            ) {
                return@withLock ConnectResult.Success
            }

            statusStore.update(config.id, McpStatus.Connecting)
            val oldClient = session.client
            session.client = null
            session.connectedConfig = null
            oldClient?.let { closeClient(it) }

            var openingClient: Client? = null
            var phase = McpPhase.PREPARE
            val trace = McpSetupTrace(config.transportKind)
            try {
                val sdkClient = createSdkClient(config)
                openingClient = sdkClient
                val transport = createTransport(config, trace)
                installTransportCallbacks(config, sdkClient, transport)
                phase = McpPhase.INITIALIZE
                trace.begin()
                sdkClient.connect(transport)
                phase = McpPhase.LIST_TOOLS
                trace.begin()
                val syncedConfig = syncTools(session, sdkClient, config)
                if (sessions[config.id] !== session ||
                    !hasSameConnectionParameters(config, syncedConfig)
                ) {
                    closeClient(sdkClient)
                    return@withLock ConnectResult.Stale
                }

                session.config = syncedConfig
                session.connectedConfig = syncedConfig
                session.client = sdkClient
                session.reconnectAttempt = 0
                statusStore.update(config.id, McpStatus.Connected)
                Log.i(TAG, "Connected MCP server ${config.id}")
                ConnectResult.Success
            } catch (e: CancellationException) {
                openingClient?.let { closeClient(it) }
                throw e
            } catch (e: Exception) {
                val receipt = McpDiagnostic.capture(e, phase, config.transportKind, trace.stop(), session.reconnectAttempt)
                openingClient?.let { closeClient(it) }
                if (sessions[config.id] !== session || !hasSameConnectionParameters(config, session.config)) {
                    return@withLock ConnectResult.Stale
                }
                val authorize = oauthCoordinator.needsAuthorization(config, e, receipt)
                if (sessions[config.id] !== session || !hasSameConnectionParameters(config, session.config)) return@withLock ConnectResult.Stale
                statusStore.fail(config.id, receipt, authorize)
                if (authorize) ConnectResult.NeedsAuthorization else ConnectResult.Failed
            } finally {
                trace.stop()
            }
        }
    }

    private suspend fun syncSession(session: McpSession) {
        val config = session.config
        if (session.client == null) {
            addClient(config)
            return
        }

        var reconnectConfig: McpServerConfig? = null
        withContext(Dispatchers.IO) {
            session.lifecycleMutex.withLock {
                val sdkClient = session.client ?: return@withLock
                val connectedConfig = session.connectedConfig ?: return@withLock
                statusStore.update(config.id, McpStatus.Connecting)
                try {
                    val syncedConfig = syncTools(session, sdkClient, session.config)
                    session.config = syncedConfig
                    if (hasSameConnectionParameters(connectedConfig, syncedConfig)) {
                        session.connectedConfig = syncedConfig
                        statusStore.update(config.id, McpStatus.Connected)
                    } else {
                        reconnectConfig = syncedConfig
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val receipt = McpDiagnostic.capture(e, McpPhase.LIST_TOOLS, config.transportKind)
                    statusStore.fail(config.id, receipt, oauthCoordinator.needsAuthorization(config, e, receipt))
                }
            }
        }
        reconnectConfig?.let { addClient(it) }
    }

    private suspend fun syncTools(
        session: McpSession,
        sdkClient: Client,
        connectionConfig: McpServerConfig,
    ): McpServerConfig {
        val serverTools = sdkClient.listTools().tools
        Log.i(TAG, "Synced ${serverTools.size} tools from ${connectionConfig.id}")
        var updatedConfig = connectionConfig
        settingsStore.update { old ->
            old.copy(
                mcpServers = old.mcpServers.map { storedConfig ->
                    if (storedConfig.id != connectionConfig.id) return@map storedConfig
                    val tools = mergeTools(storedConfig.commonOptions.tools, serverTools)
                    storedConfig.clone(commonOptions = storedConfig.commonOptions.copy(tools = tools))
                        .also { updatedConfig = it }
                }
            )
        }
        session.config = updatedConfig
        return updatedConfig
    }

    private fun installTransportCallbacks(
        config: McpServerConfig,
        sdkClient: Client,
        transport: AbstractTransport,
    ) {
        transport.onClose {
            Log.i(TAG, "Transport closed for ${config.id}")
            requestReconnect(config.id, sdkClient)
        }
        transport.onError { error ->
            Log.e(TAG, "Transport error for ${config.id} (${error.javaClass.simpleName})")
            if (!isSseStreamGiveUpError(error)) requestReconnect(config.id, sdkClient)
        }
    }

    /** 合并重复的 onError/onClose 通知，并保证每个 Session 最多只有一个重连任务。 */
    private fun requestReconnect(
        configId: Uuid,
        sourceClient: Client?,
        retryAfterFailure: Boolean = false,
    ) {
        appScope.launch {
            val session = sessions[configId] ?: return@launch
            session.lifecycleMutex.withLock {
                if (sessions[configId] !== session) return@withLock
                if (sourceClient != null && session.client !== sourceClient) return@withLock
                if (!retryAfterFailure && statusStore.status.value[configId] != McpStatus.Connected) {
                    return@withLock
                }
                if (session.reconnectJob?.isActive == true) return@withLock

                val attempt = session.reconnectAttempt + 1
                if (attempt > MAX_RECONNECT_ATTEMPTS) {
                    val failedClient = session.client
                    session.client = null
                    session.connectedConfig = null
                    failedClient?.let { closeClient(it) }
                    val last = statusStore.lastDiagnostics.value[configId]
                    statusStore.update(configId, McpStatus.Error("连接断开，已达最大重连次数", last?.safeText()))
                    return@withLock
                }

                session.reconnectAttempt = attempt
                statusStore.update(configId, McpStatus.Reconnecting(attempt, MAX_RECONNECT_ATTEMPTS))
                session.reconnectJob = appScope.launch {
                    reconnectAfterDelay(session, calculateBackoffDelay(attempt))
                }
            }
        }
    }

    private suspend fun reconnectAfterDelay(session: McpSession, delayMs: Long) {
        val runningJob = currentCoroutineContext().job
        var retry = false
        try {
            delay(delayMs)
            val latestConfig = settingsStore.settingsFlow.value.mcpServers.find {
                it.id == session.config.id &&
                    it.commonOptions.enable &&
                    it.commonOptions.name.isNotBlank()
            } ?: return
            session.config = latestConfig
            retry = connectSession(
                session = session,
                requestedConfig = latestConfig,
                cancelPendingReconnect = false,
                forceReconnect = true,
            ) == ConnectResult.Failed
        } catch (e: CancellationException) {
            throw e
        } finally {
            withContext(NonCancellable) {
                session.lifecycleMutex.withLock {
                    if (session.reconnectJob === runningJob) session.reconnectJob = null
                }
            }
        }

        if (retry) requestReconnect(session.config.id, sourceClient = null, retryAfterFailure = true)
    }

    private suspend fun closeSession(session: McpSession) = withContext(Dispatchers.IO) {
        session.lifecycleMutex.withLock {
            session.reconnectJob?.cancel()
            session.reconnectJob = null
            session.reconnectAttempt = 0
            val sdkClient = session.client
            session.client = null
            session.connectedConfig = null
            sdkClient?.let { closeClient(it) }
        }
    }

    private suspend fun closeClient(client: Client) {
        runCatching { client.close() }
            .onFailure { Log.w(TAG, "Failed to close MCP client (${it.javaClass.simpleName})") }
    }

    private fun createSdkClient(config: McpServerConfig): Client = Client(
        clientInfo = Implementation(name = config.commonOptions.name, version = "1.0")
    )

    private fun createTransport(config: McpServerConfig, trace: McpSetupTrace): AbstractTransport = when (config) {
        is McpServerConfig.SseTransportServer -> SseClientTransport(
            urlString = config.url,
            client = httpClient,
            requestBuilder = { trace.attach(this); appendResolvedHeaders(config) },
        )

        is McpServerConfig.StreamableHTTPServer -> StreamableHttpClientTransport(
            url = config.url,
            client = httpClient,
            requestBuilder = { trace.attach(this); appendResolvedHeaders(config) },
        )
    }

    private fun HttpRequestBuilder.appendResolvedHeaders(config: McpServerConfig) {
        headers.appendAll(StringValues.build {
            val runtimeHeaders = runtimeHeadersProvider.headersFor(config)
            val runtimeNames = runtimeHeaders.map { it.first.lowercase() }.toSet()
            config.resolvedHeaders()
                .filterNot { it.first.lowercase() in runtimeNames }
                .forEach { (name, value) -> append(name, value) }
            runtimeHeaders.forEach { (name, value) -> append(name, value) }
        })
    }

    private fun calculateBackoffDelay(attempt: Int): Long {
        val exponentialDelay = BASE_RECONNECT_DELAY_MS * (1L shl (attempt - 1).coerceAtMost(10))
        return exponentialDelay.coerceAtMost(MAX_RECONNECT_DELAY_MS)
    }

    private fun isSseStreamGiveUpError(error: Throwable): Boolean {
        val message = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
        return message.contains("Maximum reconnection attempts exceeded", ignoreCase = true)
    }
}

/** 只包含会影响实际连接的字段；工具开关和 Schema 变化不会触发重连。 */
internal data class McpConnectionKey(
    val transportType: String,
    val serverUrl: String,
    val clientName: String,
    val headers: List<Pair<String, String>>,
)

internal fun McpServerConfig.connectionKey(): McpConnectionKey = McpConnectionKey(
    transportType = when (this) {
        is McpServerConfig.SseTransportServer -> "sse"
        is McpServerConfig.StreamableHTTPServer -> "streamable_http"
    },
    serverUrl = serverUrl,
    clientName = commonOptions.name,
    headers = resolvedHeaders(),
)

private fun hasSameConnectionParameters(
    left: McpServerConfig?,
    right: McpServerConfig?,
): Boolean = left != null && right != null && left.connectionKey() == right.connectionKey()

private fun McpServerConfig.resolvedHeaders(): List<Pair<String, String>> {
    // 设置页“添加请求头”后未填写会留下空名称，OkHttp 会直接抛出 "name is empty"
    val base = commonOptions.headers.filter { it.first.isNotBlank() }
    val token = commonOptions.oauth?.takeIf { it.enabled }?.accessToken
    val hasAuthorization = base.any { it.first.equals("Authorization", ignoreCase = true) }
    return if (!token.isNullOrBlank() && !hasAuthorization) {
        base + ("Authorization" to "Bearer $token")
    } else {
        base
    }
}

private fun mergeTools(storedTools: List<McpTool>, serverTools: List<Tool>): List<McpTool> {
    val toolsByName = storedTools.associateBy { it.name }
    return serverTools.map { serverTool ->
        val readOnly = serverTool.annotations?.readOnlyHint == true
        val schema = serverTool.inputSchema.toSchema()
        val previous = toolsByName[serverTool.name]
        previous?.copy(
            description = serverTool.description,
            inputSchema = schema,
            serverDeclaredReadOnly = readOnly,
            fixedReadOptIn = previous.fixedReadOptIn.takeIf {
                readOnly && previous.serverDeclaredReadOnly &&
                    previous.description == serverTool.description && previous.inputSchema == schema
            },
        ) ?: McpTool(
            name = serverTool.name,
            description = serverTool.description,
            enable = true,
            inputSchema = schema,
            serverDeclaredReadOnly = readOnly,
        )
    }
}
