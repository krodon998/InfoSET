package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.model.favoriteMessage
import me.rerere.rikkahub.data.db.entity.FavoriteEntity
import me.rerere.rikkahub.data.model.FavoriteType
import me.rerere.rikkahub.data.model.NodeFavoriteTarget
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.data.repository.NodeFavoriteAdapter
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import kotlin.uuid.Uuid

@Serializable
internal data class FavoriteChange(
    val actor: String,
    val before: List<FavoriteEntity>,
    val after: List<FavoriteEntity>? = null,
)

internal fun favoriteTool(
    actor: Uuid,
    favorites: FavoriteRepository,
    conversations: ConversationRepository,
    home: DaddyHomeRepository,
    directory: File,
) = Tool(
    name = "infoset_favorites",
    description = """
        Search and maintain this assistant's saved chat favorites using the same FavoriteRepository as the UI.
        list/search/export only return favorites whose referenced conversation belongs to this assistant.
        add accepts an optional messageId to pin a visible version of the given node.
        remove and import are versioned with encrypted local receipts.
        import supports merge or replace. rollback refuses when favorites changed after the receipt.
    """.trimIndent().replace("\n", " "),
    needsApproval = {
        it.jsonObject["action"]?.jsonPrimitive?.contentOrNull in setOf("remove", "import", "rollback")
    },
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("enum", JsonArray(listOf(
                        "list", "search", "add", "remove", "export", "import", "rollback"
                    ).map(::JsonPrimitive)))
                })
                for (key in listOf("query", "conversationId", "nodeId", "messageId", "refKey", "receipt")) {
                    put(key, buildJsonObject { put("type", "string") })
                }
                put("limit", buildJsonObject { put("type", "integer"); put("minimum", 1); put("maximum", 100) })
                put("mode", buildJsonObject {
                    put("type", "string")
                    put("enum", JsonArray(listOf("merge", "replace").map(::JsonPrimitive)))
                })
                put("document", buildJsonObject { put("type", "object") })
            },
            required = listOf("action"),
        )
    },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        val snapshots = EncryptedSnapshotStore(directory, FavoriteChange.serializer())

        suspend fun owned(entity: FavoriteEntity): Boolean {
            val ref = NodeFavoriteAdapter.decodeRef(entity) ?: return false
            val conversation = conversations.getConversationById(ref.conversationId) ?: return false
            return conversation.assistantId == actor
        }

        suspend fun current(): List<FavoriteEntity> {
            val result = mutableListOf<FavoriteEntity>()
            for (entity in favorites.listByType(FavoriteType.NODE).first()) {
                if (owned(entity)) result += entity
            }
            return result.sortedBy { it.refKey }
        }

        suspend fun requireTarget(entity: FavoriteEntity) {
            val ref = requireNotNull(NodeFavoriteAdapter.decodeRef(entity)) { "Favorite is not a node favorite" }
            val conversation = requireNotNull(conversations.getConversationById(ref.conversationId)) {
                "Favorite conversation no longer exists"
            }
            require(conversation.assistantId == actor) { "Favorite belongs to another assistant" }
            val node = conversation.messageNodes.firstOrNull { it.id == ref.nodeId }
                ?: error("Favorite message node no longer exists")
            val message = requireNotNull(node.messages.favoriteMessage(node.selectIndex, ref.messageId)) {
                "Favorite message version no longer exists"
            }
            require(!message.isPermanentlyDeleted) { "Favorite target is permanently deleted" }
        }

        suspend fun replaceOwn(desired: List<FavoriteEntity>) {
            require(desired.map { it.refKey }.distinct().size == desired.size)
            for (entity in desired) requireTarget(entity)
            for (entity in current()) favorites.deleteByRefKey(entity.refKey)
            for (entity in desired) favorites.upsert(entity)
        }

        suspend fun mutate(block: suspend () -> Unit): Pair<String?, List<FavoriteEntity>> {
            val before = current()
            val id = UUID.randomUUID()
            snapshots.write(id, FavoriteChange(actor.toString(), before))
            try {
                block()
                val after = current()
                if (after == before) {
                    snapshots.discard(id)
                    return null to after
                }
                snapshots.write(id, FavoriteChange(actor.toString(), before, after))
                home.recordAudit(
                    action = "FAVORITES_CHANGE",
                    capability = DaddyCapability.FAVORITES_WRITE,
                    sourceRef = actor.toString(),
                    targetRef = id.toString(),
                    result = "SUCCEEDED",
                    detail = "before=${before.size} after=${after.size}",
                    executionSource = "CHAT_TOOL",
                )
                return id.toString() to after
            } catch (failure: Throwable) {
                try {
                    replaceOwn(before)
                    snapshots.discard(id)
                } catch (_: Throwable) {
                    // Preserve the before snapshot if automatic restoration also fails.
                }
                throw failure
            }
        }

        fun item(entity: FavoriteEntity): JsonObject {
            val ref = requireNotNull(NodeFavoriteAdapter.decodeRef(entity))
            val meta = NodeFavoriteAdapter.decodeMeta(entity)
            return buildJsonObject {
                put("id", entity.id)
                put("refKey", entity.refKey)
                put("conversationId", ref.conversationId.toString())
                put("nodeId", ref.nodeId.toString())
                ref.messageId?.let { put("messageId", it.toString()) }
                put("title", meta?.title)
                put("preview", meta?.previewText)
                put("createdAt", entity.createdAt)
                put("updatedAt", entity.updatedAt)
            }
        }

        fun document(rows: List<FavoriteEntity>) = buildJsonObject {
            put("format", "infoset-favorites-v1")
            put("favorites", Json.encodeToJsonElement(ListSerializer(FavoriteEntity.serializer()), rows))
        }

        val output = when (action) {
            "list", "search" -> {
                home.requireCapability(DaddyCapability.ARCHIVE_READ)
                val query = args["query"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val limit = args["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 100) ?: 50
                val rows = current().filter { entity ->
                    if (action == "list" || query.isEmpty()) true
                    else {
                        val meta = NodeFavoriteAdapter.decodeMeta(entity)
                        entity.refKey.contains(query, true) ||
                            meta?.title?.contains(query, true) == true ||
                            meta?.previewText?.contains(query, true) == true
                    }
                }.take(limit)
                buildJsonObject {
                    put("count", rows.size)
                    put("favorites", buildJsonArray { rows.forEach { add(item(it)) } })
                }
            }

            "export" -> {
                home.requireCapability(DaddyCapability.ARCHIVE_READ)
                document(current())
            }

            "add" -> {
                home.requireCapability(DaddyCapability.FAVORITES_WRITE)
                val conversationId = Uuid.parse(args.getValue("conversationId").jsonPrimitive.content)
                val nodeId = Uuid.parse(args.getValue("nodeId").jsonPrimitive.content)
                val conversation = requireNotNull(conversations.getConversationById(conversationId)) {
                    "Conversation not found"
                }
                require(conversation.assistantId == actor) { "Conversation belongs to another assistant" }
                val node = conversation.messageNodes.firstOrNull { it.id == nodeId } ?: error("Message node not found")
                val messageId = args["messageId"]?.jsonPrimitive?.contentOrNull?.let { Uuid.parse(it) }
                val version = requireNotNull(node.messages.favoriteMessage(node.selectIndex, messageId)) {
                    "Message version not found in this node"
                }
                require(!version.isPermanentlyDeleted && !version.isHiddenFromTimeline) {
                    "Only visible messages can be favorited"
                }
                val (receipt, after) = mutate {
                    favorites.addNodeFavorite(
                        NodeFavoriteTarget(conversationId, conversation.title, nodeId, node, messageId)
                    )
                }
                buildJsonObject {
                    receipt?.let { put("receipt", it) }
                    put("favorites", buildJsonArray { after.forEach { add(item(it)) } })
                }
            }

            "remove" -> {
                home.requireCapability(DaddyCapability.FAVORITES_WRITE)
                val key = args["refKey"]?.jsonPrimitive?.contentOrNull ?: run {
                    val conversationId = args.getValue("conversationId").jsonPrimitive.content
                    val nodeId = args.getValue("nodeId").jsonPrimitive.content
                    NodeFavoriteAdapter.buildRefKey(conversationId, nodeId)
                }
                val entity = requireNotNull(favorites.getByRefKey(key)) { "Favorite not found" }
                require(owned(entity)) { "Favorite belongs to another assistant" }
                val (receipt, after) = mutate { favorites.deleteByRefKey(key) }
                buildJsonObject {
                    receipt?.let { put("receipt", it) }
                    put("removed", key)
                    put("favorites", buildJsonArray { after.forEach { add(item(it)) } })
                }
            }

            "import" -> {
                home.requireCapability(DaddyCapability.FAVORITES_WRITE)
                val doc = args.getValue("document").jsonObject
                require(doc["format"] == JsonPrimitive("infoset-favorites-v1"))
                val imported = Json.decodeFromJsonElement(
                    ListSerializer(FavoriteEntity.serializer()),
                    doc.getValue("favorites"),
                )
                for (entity in imported) requireTarget(entity)
                val desired = when (args["mode"]?.jsonPrimitive?.contentOrNull ?: "merge") {
                    "replace" -> imported
                    "merge" -> (current() + imported).associateBy { it.refKey }.values.toList()
                    else -> error("Unsupported import mode")
                }
                val (receipt, after) = mutate { replaceOwn(desired) }
                buildJsonObject {
                    receipt?.let { put("receipt", it) }
                    put("imported", imported.size)
                    put("favorites", buildJsonArray { after.forEach { add(item(it)) } })
                }
            }

            "rollback" -> {
                home.requireCapability(DaddyCapability.FAVORITES_WRITE)
                val id = UUID.fromString(args.getValue("receipt").jsonPrimitive.content)
                val change = snapshots.read(id)
                require(change.actor == actor.toString()) { "Favorite receipt belongs to another assistant" }
                val after = requireNotNull(change.after) { "Favorite change did not complete" }
                check(current() == after) { "Favorites changed after this receipt" }
                replaceOwn(change.before)
                home.recordAudit(
                    action = "FAVORITES_ROLLBACK",
                    capability = DaddyCapability.FAVORITES_WRITE,
                    sourceRef = actor.toString(),
                    targetRef = id.toString(),
                    result = "SUCCEEDED",
                    executionSource = "CHAT_TOOL",
                )
                val restored = current()
                buildJsonObject {
                    put("receipt", id.toString())
                    put("favorites", buildJsonArray { restored.forEach { add(item(it)) } })
                }
            }

            else -> error("Unsupported favorite action")
        }

        listOf(UIMessagePart.Text(output.toString()))
    },
)
