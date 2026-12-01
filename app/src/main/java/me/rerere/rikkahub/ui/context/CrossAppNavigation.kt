package me.rerere.rikkahub.ui.context

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.repository.InfoSetObjectTypes
import me.rerere.rikkahub.data.repository.NavigationOriginRecord
import me.rerere.rikkahub.data.repository.NavigationTarget
import me.rerere.rikkahub.data.repository.ObjectRef
import me.rerere.rikkahub.utils.JsonInstant

private const val SOURCE_STACK_ARGUMENT = "source_stack"

@Serializable
data class NavigationScreenSnapshot(
    val route: String,
    val arguments: Map<String, String> = emptyMap(),
)

object NavigationRoutes {
    const val SETTINGS_APP = "infoset.settings"
    const val OBJECT_REFERENCES = "object_references"
    const val MAILBOX_LETTER = "mailbox_letter"
    const val OBJECT_DETAIL = "object_detail"
    const val HABITAT_OBJECT = "habitat_object"

    fun habitatObject(objectId: String, sourceStack: List<NavKey> = emptyList()) = NavigationTarget(
        appId = "infoset.habitat",
        route = HABITAT_OBJECT,
        objectType = "room_object",
        objectId = objectId,
        arguments = sourceStack.takeIf { it.isNotEmpty() }?.let {
            mapOf(SOURCE_STACK_ARGUMENT to JsonInstant.encodeToString(safeSourceStack(it)))
        }.orEmpty(),
    )

    fun objectReferences(sourceStack: List<NavKey> = emptyList()) = NavigationTarget(
        appId = SETTINGS_APP,
        route = OBJECT_REFERENCES,
        arguments = sourceStack.takeIf { it.isNotEmpty() }?.let {
            mapOf(SOURCE_STACK_ARGUMENT to JsonInstant.encodeToString(safeSourceStack(it)))
        }.orEmpty(),
    )

    fun destination(ref: ObjectRef): NavigationTarget = when {
        ref.sourceAppId == InfoSetObjectTypes.MAILBOX_APP &&
            ref.objectType == InfoSetObjectTypes.MAILBOX_LETTER -> NavigationTarget(
            appId = ref.sourceAppId,
            route = MAILBOX_LETTER,
            objectType = ref.objectType,
            objectId = ref.objectId,
        )
        else -> NavigationTarget(
            appId = ref.sourceAppId,
            route = OBJECT_DETAIL,
            objectType = ref.objectType,
            objectId = ref.objectId,
        )
    }
}

/** Rebuilds the visible stack from the durable root-to-leaf path. */
fun rebuiltCrossAppStack(
    current: List<NavKey>,
    path: List<NavigationOriginRecord>,
): List<NavKey> {
    if (path.isEmpty()) return current
    val expectedIds = path.map { it.entity.id }
    val currentIds = current.filterIsInstance<Screen.CrossAppRoute>().map { it.originId }
    if (currentIds.takeLast(expectedIds.size) == expectedIds) return current
    val rootIndex = current.indexOfLast { it.isPresentationRoot() }
    val shell = if (rootIndex >= 0) current.take(rootIndex + 1) else emptyList()
    val sourceStack = restoredSourceStack(path.first()) ?: return current
    return buildList {
        addAll(shell)
        addAll(sourceStack)
        path.forEachIndexed { index, record ->
            add(
                Screen.CrossAppRoute(
                    originId = record.entity.id,
                    restoreFromChildOriginId = path.getOrNull(index + 1)?.entity?.id,
                )
            )
        }
    }
}

private fun safeSourceStack(stack: List<NavKey>): List<NavigationScreenSnapshot> {
    val rootIndex = stack.indexOfLast { it.isPresentationRoot() }
    return stack.drop(if (rootIndex >= 0) rootIndex + 1 else 0).mapNotNull { screen ->
        when (screen) {
            Screen.Setting -> NavigationScreenSnapshot("setting")
            is Screen.InfoOsSetting -> NavigationScreenSnapshot(
                "info_os_setting",
                mapOf("section" to screen.section, "detail" to screen.detail),
            )
            is Screen.ObjectReferences -> NavigationScreenSnapshot("object_references")
            Screen.Mailbox -> NavigationScreenSnapshot("mailbox")
            Screen.Habitat -> NavigationScreenSnapshot("habitat")
            is Screen.Chat -> NavigationScreenSnapshot(
                "chat",
                buildMap {
                    put("id", screen.id)
                    screen.nodeId?.let { put("node_id", it) }
                    screen.messageId?.let { put("message_id", it) }
                    screen.partId?.let { put("part_id", it) }
                },
            )
            else -> null
        }
    }
}

private fun restoredSourceStack(root: NavigationOriginRecord): List<Screen>? {
    val encoded = root.source.arguments[SOURCE_STACK_ARGUMENT]
    val snapshots = encoded?.let {
        runCatching { JsonInstant.decodeFromString<List<NavigationScreenSnapshot>>(it) }.getOrNull()
    }.orEmpty().ifEmpty {
        when (root.source.route) {
            NavigationRoutes.OBJECT_REFERENCES -> listOf(NavigationScreenSnapshot("object_references"))
            NavigationRoutes.HABITAT_OBJECT -> listOf(NavigationScreenSnapshot("habitat"))
            else -> return null
        }
    }
    return snapshots.mapNotNull { snapshot ->
        when (snapshot.route) {
            "setting" -> Screen.Setting
            "info_os_setting" -> Screen.InfoOsSetting(
                section = snapshot.arguments["section"].orEmpty(),
                detail = snapshot.arguments["detail"].orEmpty(),
            )
            "object_references" -> Screen.ObjectReferences(root.entity.id)
            "mailbox" -> Screen.Mailbox
            "habitat" -> Screen.Habitat
            "chat" -> snapshot.arguments["id"]?.let { id ->
                Screen.Chat(
                    id = id,
                    nodeId = snapshot.arguments["node_id"],
                    messageId = snapshot.arguments["message_id"],
                    partId = snapshot.arguments["part_id"],
                )
            }
            else -> null
        }
    }.takeIf { it.isNotEmpty() }
}

internal fun NavigationOriginRecord.isSourceOf(child: NavigationOriginRecord): Boolean =
    child.entity.parentOriginId == entity.id &&
        child.entity.actorId == entity.actorId &&
        child.source == destination
