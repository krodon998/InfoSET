package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class EdgeChange(val library: String, val actor: String, val key: String, val before: GraphEdgeStyle?, val after: GraphEdgeStyle?)

internal fun graphEdgeTool(assistant: Assistant, atoms: AtomicMemoryRepository, store: SettingsStore,
                           home: DaddyHomeRepository, directory: File) = Tool(
    name = "memory_graph_edge",
    description = "检查星图节点、关系及证据，调整连线权重、置顶或撤销。Read a source atom first. Supply target to inspect an edge from either direction. Use memory_atom_write and memory_galaxy_transfer for relationship membership and regrouping.",
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("read","update","rollback").map(::JsonPrimitive))) })
        for (key in listOf("source","target","receipt")) put(key, buildJsonObject { put("type","string") })
        put("weight", buildJsonObject { put("type","number"); put("minimum",0); put("maximum",1) })
        put("pinned", buildJsonObject { put("type","boolean") })
    }, listOf("action","source")) },
    execute = { raw ->
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        require(action in setOf("read","update","rollback"))
        val library = assistant.memoryId
        val actor = assistant.id.toString()
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.MEMORY_READ)
        val source = requireNotNull(atoms.getAtom(library, args.getValue("source").jsonPrimitive.content))
        check(source.state != MemoryAtomState.TOMBSTONED)
        val target = args["target"]?.jsonPrimitive?.content?.let { requireNotNull(atoms.getAtom(library, it)) }
        val key = target?.let {
            check(it.state != MemoryAtomState.TOMBSTONED && (it.id in source.relations || source.id in it.relations))
            graphEdgeKey(source.id, it.id)
        }
        val saved = EncryptedSnapshotStore(directory, EdgeChange.serializer())
        var receipt: String? = null
        if (action != "read") {
            requireNotNull(key)
            home.requireCapability(DaddyCapability.MEMORY_WRITE)
            val undo = if (action == "rollback") saved.read(UUID.fromString(args.getValue("receipt").jsonPrimitive.content))
                .also { require(it.actor == actor && it.library == library && it.key == key) } else null
            store.update { settings ->
                val before = settings.graphEdgeStyles[library]?.get(key)
                val after = if (undo != null) {
                    check(undo.after == before) { "该关系已变化" }
                    undo.before
                } else {
                    val previous = before ?: GraphEdgeStyle()
                    GraphEdgeStyle(args["weight"]?.jsonPrimitive?.float ?: previous.weight,
                        args["pinned"]?.jsonPrimitive?.boolean ?: previous.pinned).takeUnless { it == GraphEdgeStyle() }
                }
                if (before == after) settings else {
                    val id = UUID.randomUUID()
                    saved.write(id, EdgeChange(library, actor, key, before, after))
                    receipt = id.toString()
                    settings.withGraphEdgeStyle(library, key, after)
                }
            }
            receipt?.let { home.recordAudit("GRAPH_EDGE_STYLE", DaddyCapability.MEMORY_WRITE, library, it, "SUCCEEDED", executionSource = "CHAT_TOOL") }
        }
        val style = key?.let { store.awaitLoaded().graphEdgeStyles[library]?.get(it) ?: GraphEdgeStyle() }
        listOf(UIMessagePart.Text(buildJsonObject {
            put("source", source.id); put("statement", source.statement); put("sourceRef", source.sourceRef)
            put("relations", JsonArray(source.relations.map(::JsonPrimitive)))
            if (target != null && style != null) {
                put("target", target.id); put("weight", style.weight); put("pinned", style.pinned)
            }
            put("receipt", receipt)
        }.toString()))
    },
)
