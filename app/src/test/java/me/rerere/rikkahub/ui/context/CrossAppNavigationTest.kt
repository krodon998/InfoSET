package me.rerere.rikkahub.ui.context

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.entity.NavigationOriginEntity
import me.rerere.rikkahub.data.db.entity.NavigationOriginStatuses
import me.rerere.rikkahub.data.repository.NavigationOriginRecord
import me.rerere.rikkahub.data.repository.NavigationSourceState
import me.rerere.rikkahub.data.repository.NavigationTarget
import org.junit.Assert.assertEquals
import org.junit.Test

class CrossAppNavigationTest {
    private val json = Json

    @Test
    fun rebuildRestoresRootSourceAndEveryNestedDestinationInOrder() {
        val source = NavigationRoutes.objectReferences()
        val letter = NavigationTarget("infoset.mailbox", NavigationRoutes.MAILBOX_LETTER, "letter", "l1")
        val photo = NavigationTarget("infoset.photos", NavigationRoutes.OBJECT_DETAIL, "photo", "p1")
        val root = record("root", null, source, letter)
        val child = record("child", "root", letter, photo)
        val current = mutableListOf<NavKey>(Screen.LockScreen, Screen.Desktop, Screen.CrossAppRoute("child"))

        assertEquals(
            listOf(
                Screen.LockScreen,
                Screen.Desktop,
                Screen.ObjectReferences("root"),
                Screen.CrossAppRoute("root", "child"),
                Screen.CrossAppRoute("child"),
            ),
            rebuiltCrossAppStack(current, listOf(root, child)),
        )
    }

    @Test
    fun restoresObjectRouteInsideSoftwareMode() {
        val target = NavigationTarget("infoset.photos", NavigationRoutes.OBJECT_DETAIL, "photo", "p1")
        val source = NavigationRoutes.objectReferences(listOf(Screen.LockScreen, Screen.SoftwareHome, Screen.Setting))
        val root = record("root", null, source, target)
        val shell = listOf<NavKey>(Screen.LockScreen, Screen.SoftwareHome)

        assertEquals(
            shell + listOf(Screen.Setting, Screen.CrossAppRoute("root")),
            rebuiltCrossAppStack(shell, listOf(root)),
        )
        val stack = (shell + Screen.Chat("old")).toMutableList()
        Navigator(stack).replaceAppSurface(Screen.Chat("new"))
        assertEquals(shell + Screen.Chat("new"), stack)
    }

    @Test
    fun restoredChildStateBelongsToTheExactSourceAndActor() {
        val source = NavigationRoutes.objectReferences()
        val letter = NavigationTarget("infoset.mailbox", NavigationRoutes.MAILBOX_LETTER, "letter", "synthetic-a")
        val parent = record("parent", null, source, letter)
        val child = record("child", "parent", letter, source)
        assertEquals(true, parent.isSourceOf(child))
        assertEquals(false, parent.isSourceOf(child.copy(entity = child.entity.copy(parentOriginId = "sibling"))))
        assertEquals(false, parent.isSourceOf(child.copy(entity = child.entity.copy(actorId = "other"))))
        assertEquals(false, parent.isSourceOf(child.copy(source = letter.copy(objectId = "synthetic-b"))))
    }

    private fun record(
        id: String,
        parentId: String?,
        source: NavigationTarget,
        destination: NavigationTarget,
    ): NavigationOriginRecord {
        val state = NavigationSourceState(anchor = "anchor-$id")
        return NavigationOriginRecord(
            entity = NavigationOriginEntity(
                id = id,
                actorId = "user:self",
                parentOriginId = parentId,
                sourceTargetJson = json.encodeToString(source),
                sourceStateJson = json.encodeToString(state),
                destinationTargetJson = json.encodeToString(destination),
                status = NavigationOriginStatuses.ACTIVE,
                createdAt = 1,
                updatedAt = 1,
            ),
            source = source,
            sourceState = state,
            destination = destination,
        )
    }
}
