package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.SUPPORTED_CONTEXT_TOKEN_BUDGET_OVERRIDES
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import java.io.File
import java.util.UUID
import kotlin.uuid.Uuid

@Serializable
internal data class SafeSettingsChange(
    val actor: String,
    val before: JsonObject,
    val after: JsonObject,
)

private data class SafeSettingSpec(
    val key: String,
    val description: String,
)

private val SAFE_SETTING_SPECS = listOf(
    SafeSettingSpec("app.enableAutoTitle", "Automatically generate conversation titles."),
    SafeSettingSpec("app.enableSuggestion", "Generate reply suggestions after assistant turns."),
    SafeSettingSpec("app.enableAutoCompress", "Automatically compact long chat context."),
    SafeSettingSpec("app.autoCompressThreshold", "Context-window fraction that triggers auto compression."),
    SafeSettingSpec("app.autoCompressTokenThreshold", "Raw hot-history token threshold for checkpoint compression."),
    SafeSettingSpec("app.translateTargetLanguage", "BCP-47 translation target language."),
    SafeSettingSpec("assistant.name", "Current assistant display name."),
    SafeSettingSpec("assistant.systemPrompt", "Current assistant system prompt."),
    SafeSettingSpec("assistant.messageTemplate", "Current assistant user-message template."),
    SafeSettingSpec("assistant.useAssistantAvatar", "Show the assistant avatar instead of the model avatar."),
    SafeSettingSpec("assistant.temperature", "Sampling temperature; null means provider/model default."),
    SafeSettingSpec("assistant.topP", "Top-p sampling; null means provider/model default."),
    SafeSettingSpec("assistant.contextMessageLimit", "Legacy message-count context safety limit; 0 means unlimited."),
    SafeSettingSpec("assistant.contextTokenBudgetOverride", "Explicit context token budget override; null means Auto."),
    SafeSettingSpec("assistant.contextRecallTokenBudget", "Token budget for recalled memory/context."),
    SafeSettingSpec("assistant.contextMinimumRecentTurns", "Minimum recent turns kept hot in context."),
    SafeSettingSpec("assistant.streamOutput", "Stream model output."),
    SafeSettingSpec("assistant.enableMemory", "Enable the assistant memory system."),
    SafeSettingSpec("assistant.useGlobalMemory", "Use shared global memory instead of assistant-isolated memory."),
    SafeSettingSpec("assistant.autoConsolidateMemory", "Automatically consolidate memory after chat activity."),
    SafeSettingSpec("assistant.enableRecentChatsReference", "Enable passive recent-chat reference behavior."),
    SafeSettingSpec("assistant.reasoningLevel", "Default reasoning level for this assistant."),
    SafeSettingSpec("assistant.maxTokens", "Maximum output tokens; null means model default."),
    SafeSettingSpec("assistant.enableWebSearch", "Allow the assistant's web-search capability."),
    SafeSettingSpec("assistant.useGradientBackground", "Use the assistant chat gradient background."),
    SafeSettingSpec("assistant.backgroundOpacity", "Assistant chat background opacity from 0 to 1."),
    SafeSettingSpec("assistant.enableTimeReminder", "Inject elapsed-time reminders."),
    SafeSettingSpec("assistant.timeReminderIntervalMinutes", "Elapsed-time reminder interval in minutes."),
    SafeSettingSpec("assistant.allowConversationSystemPrompt", "Allow a conversation-level system prompt override."),
    SafeSettingSpec("assistant.modeInjectionIds", "Selected prompt-injection IDs for this assistant."),
    SafeSettingSpec("assistant.lorebookIds", "Selected lorebook IDs for this assistant."),
)

internal fun infosetSettingsTool(
    actor: Uuid,
    store: SettingsStore,
    home: DaddyHomeRepository,
    directory: File,
) = Tool(
    name = "infoset_settings",
    description = """
        Search, read, export and update a safe allowlist of InfoSET app/assistant settings.
        Secrets are intentionally excluded: provider API keys, OAuth credentials, Vault grants, WebDAV/S3 credentials,
        custom headers/bodies and other credential-bearing configuration are never returned or accepted.
        catalog also lists prompt-injection and lorebook IDs/names so selected IDs can be maintained safely.
        update/import return an encrypted local rollback receipt; rollback refuses if safe settings changed later.
    """.trimIndent().replace("\n", " "),
    needsApproval = {
        it.jsonObject["action"]?.jsonPrimitive?.contentOrNull in setOf("update", "import", "rollback")
    },
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("enum", JsonArray(listOf(
                        "search",
                        "read",
                        "catalog",
                        "export",
                        "update",
                        "import",
                        "rollback"
                    ).map(::JsonPrimitive)))
                })
                put("query", buildJsonObject { put("type", "string") })
                put("keys", buildJsonObject {
                    put("type", "array")
                    put("items", buildJsonObject { put("type", "string") })
                })
                put("patch", buildJsonObject { put("type", "object") })
                put("document", buildJsonObject { put("type", "object") })
                put("receipt", buildJsonObject { put("type", "string") })
            },
            required = listOf("action"),
        )
    },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        val snapshots = EncryptedSnapshotStore(directory, SafeSettingsChange.serializer())

        fun assistant(settings: Settings): Assistant =
            settings.assistants.firstOrNull { it.id == actor }
                ?: error("Current assistant is missing from settings")

        fun nullableFloat(value: JsonElement, key: String): Float? =
            if (value == JsonNull) {
                null
            } else {
                value.jsonPrimitive.doubleOrNull?.toFloat()
                    ?: error("$key must be a number or null")
            }

        fun nullableInt(value: JsonElement, key: String): Int? =
            if (value == JsonNull) {
                null
            } else {
                value.jsonPrimitive.intOrNull
                    ?: error("$key must be an integer or null")
            }

        fun snapshot(settings: Settings): JsonObject {
            val a = assistant(settings)
            return buildJsonObject {
                put("app.enableAutoTitle", settings.enableAutoTitle)
                put("app.enableSuggestion", settings.enableSuggestion)
                put("app.enableAutoCompress", settings.enableAutoCompress)
                put("app.autoCompressThreshold", settings.autoCompressThreshold)
                put("app.autoCompressTokenThreshold", settings.autoCompressTokenThreshold)
                put("app.translateTargetLanguage", settings.translateTargetLanguage)

                put("assistant.name", a.name)
                put("assistant.systemPrompt", a.systemPrompt)
                put("assistant.messageTemplate", a.messageTemplate)
                put("assistant.useAssistantAvatar", a.useAssistantAvatar)
                put("assistant.temperature", a.temperature?.let(::JsonPrimitive) ?: JsonNull)
                put("assistant.topP", a.topP?.let(::JsonPrimitive) ?: JsonNull)
                put("assistant.contextMessageLimit", a.contextMessageLimit)
                put(
                    "assistant.contextTokenBudgetOverride",
                    a.contextTokenBudgetOverride?.let(::JsonPrimitive) ?: JsonNull
                )
                put("assistant.contextRecallTokenBudget", a.contextRecallTokenBudget)
                put("assistant.contextMinimumRecentTurns", a.contextMinimumRecentTurns)
                put("assistant.streamOutput", a.streamOutput)
                put("assistant.enableMemory", a.enableMemory)
                put("assistant.useGlobalMemory", a.useGlobalMemory)
                put("assistant.autoConsolidateMemory", a.autoConsolidateMemory)
                put("assistant.enableRecentChatsReference", a.enableRecentChatsReference)
                put("assistant.reasoningLevel", a.reasoningLevel.name)
                put("assistant.maxTokens", a.maxTokens?.let(::JsonPrimitive) ?: JsonNull)
                put("assistant.enableWebSearch", a.enableWebSearch)
                put("assistant.useGradientBackground", a.useGradientBackground)
                put("assistant.backgroundOpacity", a.backgroundOpacity)
                put("assistant.enableTimeReminder", a.enableTimeReminder)
                put("assistant.timeReminderIntervalMinutes", a.timeReminderIntervalMinutes)
                put("assistant.allowConversationSystemPrompt", a.allowConversationSystemPrompt)
                put(
                    "assistant.modeInjectionIds",
                    JsonArray(a.modeInjectionIds.map { JsonPrimitive(it.toString()) }.sortedBy { it.content })
                )
                put(
                    "assistant.lorebookIds",
                    JsonArray(a.lorebookIds.map { JsonPrimitive(it.toString()) }.sortedBy { it.content })
                )
            }
        }

        fun validatePatch(settings: Settings, patch: JsonObject) {
            val allowed = SAFE_SETTING_SPECS.mapTo(hashSetOf()) { it.key }
            require(patch.keys.all { it in allowed }) {
                "Patch contains a setting outside the safe allowlist"
            }
            patch["app.autoCompressThreshold"]?.jsonPrimitive?.doubleOrNull?.let {
                require(it in 0.1..1.0) { "app.autoCompressThreshold must be between 0.1 and 1.0" }
            }
            patch["app.autoCompressTokenThreshold"]?.jsonPrimitive?.intOrNull?.let {
                require(it in 1_000..2_000_000) { "app.autoCompressTokenThreshold is out of range" }
            }
            patch["app.translateTargetLanguage"]?.jsonPrimitive?.contentOrNull?.let {
                require(it.isNotBlank() && it.length <= 64) { "Invalid translation language" }
            }
            patch["assistant.name"]?.jsonPrimitive?.contentOrNull?.let {
                require(it.length <= 200 && it.none { ch -> ch.isISOControl() }) { "Invalid assistant name" }
            }
            patch["assistant.systemPrompt"]?.jsonPrimitive?.contentOrNull?.let {
                require(it.length <= 200_000) { "System prompt is too large" }
            }
            patch["assistant.messageTemplate"]?.jsonPrimitive?.contentOrNull?.let {
                require(it.length <= 50_000) { "Message template is too large" }
            }
            for (key in listOf("assistant.temperature", "assistant.topP")) {
                patch[key]?.takeUnless { it == JsonNull }?.jsonPrimitive?.doubleOrNull?.let {
                    require(it in 0.0..2.0) { "$key is out of range" }
                }
            }
            patch["assistant.contextMessageLimit"]?.jsonPrimitive?.intOrNull?.let {
                require(it in 0..100_000) { "assistant.contextMessageLimit is out of range" }
            }
            patch["assistant.contextTokenBudgetOverride"]?.let { element ->
                val value = nullableInt(element, "assistant.contextTokenBudgetOverride")
                require(value == null || value in 1_000..16_000_000)
            }
            patch["assistant.contextRecallTokenBudget"]?.jsonPrimitive?.intOrNull?.let {
                require(it in 0..100_000) { "assistant.contextRecallTokenBudget is out of range" }
            }
            patch["assistant.contextMinimumRecentTurns"]?.jsonPrimitive?.intOrNull?.let {
                require(it in 0..1_000) { "assistant.contextMinimumRecentTurns is out of range" }
            }
            patch["assistant.maxTokens"]?.let { element ->
                nullableInt(element, "assistant.maxTokens")?.let {
                    require(it in 1..2_000_000) { "assistant.maxTokens is out of range" }
                }
            }
            patch["assistant.backgroundOpacity"]?.jsonPrimitive?.doubleOrNull?.let {
                require(it in 0.0..1.0) { "assistant.backgroundOpacity must be between 0 and 1" }
            }
            patch["assistant.timeReminderIntervalMinutes"]?.jsonPrimitive?.intOrNull?.let {
                require(it in 1..100_800) { "assistant.timeReminderIntervalMinutes is out of range" }
            }
            patch["assistant.reasoningLevel"]?.jsonPrimitive?.contentOrNull?.let { ReasoningLevel.valueOf(it) }
            patch["assistant.modeInjectionIds"]?.jsonArray?.let { ids ->
                val available = settings.modeInjections.mapTo(hashSetOf()) { it.id.toString() }
                require(ids.all { it.jsonPrimitive.content in available }) { "Unknown prompt-injection id" }
            }
            patch["assistant.lorebookIds"]?.jsonArray?.let { ids ->
                val available = settings.lorebooks.mapTo(hashSetOf()) { it.id.toString() }
                require(ids.all { it.jsonPrimitive.content in available }) { "Unknown lorebook id" }
            }
        }

        fun applyPatch(settings: Settings, patch: JsonObject): Settings {
            validatePatch(settings, patch)
            val current = assistant(settings)
            fun bool(key: String, fallback: Boolean) =
                patch[key]?.let { value ->
                    value.jsonPrimitive.booleanOrNull ?: error("$key must be a boolean")
                } ?: fallback
            fun int(key: String, fallback: Int) =
                patch[key]?.let { value ->
                    value.jsonPrimitive.intOrNull ?: error("$key must be an integer")
                } ?: fallback
            fun float(key: String, fallback: Float) =
                patch[key]?.let { value ->
                    value.jsonPrimitive.floatOrNull ?: error("$key must be a number")
                } ?: fallback
            fun string(key: String, fallback: String) =
                patch[key]?.let { value ->
                    val primitive = value.jsonPrimitive
                    require(primitive.isString) { "$key must be a string" }
                    primitive.content
                } ?: fallback

            val updatedAssistant = current.copy(
                name = string("assistant.name", current.name),
                systemPrompt = string("assistant.systemPrompt", current.systemPrompt),
                messageTemplate = string("assistant.messageTemplate", current.messageTemplate),
                useAssistantAvatar = bool("assistant.useAssistantAvatar", current.useAssistantAvatar),
                temperature = if ("assistant.temperature" in patch) {
                    nullableFloat(patch.getValue("assistant.temperature"), "assistant.temperature")
                } else {
                    current.temperature
                },
                topP = if ("assistant.topP" in patch) {
                    nullableFloat(patch.getValue("assistant.topP"), "assistant.topP")
                } else {
                    current.topP
                },
                contextMessageLimit = int("assistant.contextMessageLimit", current.contextMessageLimit),
                contextTokenBudgetOverride = if ("assistant.contextTokenBudgetOverride" in patch) {
                    nullableInt(
                        patch.getValue("assistant.contextTokenBudgetOverride"),
                        "assistant.contextTokenBudgetOverride",
                    )
                } else {
                    current.contextTokenBudgetOverride
                },
                contextRecallTokenBudget = int("assistant.contextRecallTokenBudget", current.contextRecallTokenBudget),
                contextMinimumRecentTurns = int(
                    "assistant.contextMinimumRecentTurns",
                    current.contextMinimumRecentTurns
                ),
                streamOutput = bool("assistant.streamOutput", current.streamOutput),
                enableMemory = bool("assistant.enableMemory", current.enableMemory),
                useGlobalMemory = bool("assistant.useGlobalMemory", current.useGlobalMemory),
                autoConsolidateMemory = bool("assistant.autoConsolidateMemory", current.autoConsolidateMemory),
                enableRecentChatsReference = bool(
                    "assistant.enableRecentChatsReference",
                    current.enableRecentChatsReference
                ),
                reasoningLevel = patch["assistant.reasoningLevel"]?.jsonPrimitive?.contentOrNull
                    ?.let { ReasoningLevel.valueOf(it) } ?: current.reasoningLevel,
                maxTokens = if ("assistant.maxTokens" in patch) {
                    nullableInt(patch.getValue("assistant.maxTokens"), "assistant.maxTokens")
                } else {
                    current.maxTokens
                },
                enableWebSearch = bool("assistant.enableWebSearch", current.enableWebSearch),
                useGradientBackground = bool("assistant.useGradientBackground", current.useGradientBackground),
                backgroundOpacity = float("assistant.backgroundOpacity", current.backgroundOpacity),
                enableTimeReminder = bool("assistant.enableTimeReminder", current.enableTimeReminder),
                timeReminderIntervalMinutes = int(
                    "assistant.timeReminderIntervalMinutes",
                    current.timeReminderIntervalMinutes
                ),
                allowConversationSystemPrompt = bool(
                    "assistant.allowConversationSystemPrompt",
                    current.allowConversationSystemPrompt,
                ),
                modeInjectionIds = patch["assistant.modeInjectionIds"]?.jsonArray
                    ?.map { Uuid.parse(it.jsonPrimitive.content) }?.toSet() ?: current.modeInjectionIds,
                lorebookIds = patch["assistant.lorebookIds"]?.jsonArray
                    ?.map { Uuid.parse(it.jsonPrimitive.content) }?.toSet() ?: current.lorebookIds,
            )

            return settings.copy(
                enableAutoTitle = bool("app.enableAutoTitle", settings.enableAutoTitle),
                enableSuggestion = bool("app.enableSuggestion", settings.enableSuggestion),
                enableAutoCompress = bool("app.enableAutoCompress", settings.enableAutoCompress),
                autoCompressThreshold = float(
                    "app.autoCompressThreshold",
                    settings.autoCompressThreshold,
                ),
                autoCompressTokenThreshold = int(
                    "app.autoCompressTokenThreshold",
                    settings.autoCompressTokenThreshold,
                ),
                translateTargetLanguage = string(
                    "app.translateTargetLanguage",
                    settings.translateTargetLanguage,
                ),
                assistants = settings.assistants.map {
                    if (it.id == actor) updatedAssistant else it
                },
            )
        }

        fun document(values: JsonObject) = buildJsonObject {
            put("format", "infoset-safe-settings-v1")
            put("actor", actor.toString())
            put("values", values)
        }

        val output = when (action) {
            "search" -> {
                val query = args["query"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val values = snapshot(store.awaitLoaded())
                val matches = SAFE_SETTING_SPECS.filter {
                    query.isBlank() || it.key.contains(query, true) || it.description.contains(query, true)
                }
                buildJsonObject {
                    put("settings", buildJsonArray {
                        matches.forEach { spec ->
                            add(buildJsonObject {
                                put("key", spec.key)
                                put("description", spec.description)
                                put("value", values.getValue(spec.key))
                            })
                        }
                    })
                }
            }

            "read" -> {
                val values = snapshot(store.awaitLoaded())
                val keys = args["keys"]?.jsonArray?.map { it.jsonPrimitive.content }
                    ?: SAFE_SETTING_SPECS.map { it.key }
                require(keys.all { key -> SAFE_SETTING_SPECS.any { it.key == key } }) {
                    "Unknown safe setting key"
                }
                buildJsonObject {
                    put("values", buildJsonObject {
                        keys.distinct().forEach { key -> put(key, values.getValue(key)) }
                    })
                }
            }

            "catalog" -> {
                val settings = store.awaitLoaded()
                buildJsonObject {
                    put("modeInjections", buildJsonArray {
                        settings.modeInjections.forEach { injection ->
                            add(buildJsonObject {
                                put("id", injection.id.toString())
                                put("name", injection.name)
                                put("enabled", injection.enabled)
                            })
                        }
                    })
                    put("lorebooks", buildJsonArray {
                        settings.lorebooks.forEach { lorebook ->
                            add(buildJsonObject {
                                put("id", lorebook.id.toString())
                                put("name", lorebook.name)
                                put("enabled", lorebook.enabled)
                            })
                        }
                    })
                }
            }

            "export" -> document(snapshot(store.awaitLoaded()))

            "update", "import" -> {
                home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                val patch = if (action == "update") {
                    args.getValue("patch").jsonObject
                } else {
                    val doc = args.getValue("document").jsonObject
                    require(doc["format"] == JsonPrimitive("infoset-safe-settings-v1"))
                    require(doc["actor"] == JsonPrimitive(actor.toString())) {
                        "Settings document belongs to another assistant"
                    }
                    doc.getValue("values").jsonObject
                }
                var receipt: String? = null
                store.update { current ->
                    val before = snapshot(current)
                    val next = applyPatch(current, patch)
                    val after = snapshot(next)
                    if (after == before) return@update current
                    val id = UUID.randomUUID()
                    snapshots.write(id, SafeSettingsChange(actor.toString(), before, after))
                    receipt = id.toString()
                    next
                }
                home.recordAudit(
                    action = "INFOSET_SETTINGS_CHANGE",
                    capability = DaddyCapability.SETTINGS_WRITE,
                    sourceRef = actor.toString(),
                    targetRef = receipt,
                    result = "SUCCEEDED",
                    detail = action,
                    executionSource = "CHAT_TOOL",
                )
                buildJsonObject {
                    receipt?.let { put("receipt", it) }
                    put("document", document(snapshot(store.awaitLoaded())))
                }
            }

            "rollback" -> {
                home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                val id = UUID.fromString(args.getValue("receipt").jsonPrimitive.content)
                val change = snapshots.read(id)
                require(change.actor == actor.toString()) { "Settings receipt belongs to another assistant" }
                store.update { current ->
                    check(snapshot(current) == change.after) { "Safe settings changed after this receipt" }
                    applyPatch(current, change.before)
                }
                home.recordAudit(
                    action = "INFOSET_SETTINGS_ROLLBACK",
                    capability = DaddyCapability.SETTINGS_WRITE,
                    sourceRef = actor.toString(),
                    targetRef = id.toString(),
                    result = "SUCCEEDED",
                    executionSource = "CHAT_TOOL",
                )
                buildJsonObject {
                    put("receipt", id.toString())
                    put("document", document(snapshot(store.awaitLoaded())))
                }
            }

            else -> error("Unsupported settings action")
        }

        listOf(UIMessagePart.Text(output.toString()))
    },
)
