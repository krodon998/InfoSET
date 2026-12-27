package me.rerere.rikkahub.ui.context

import androidx.navigation3.runtime.NavKey
import me.rerere.rikkahub.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NavigatorTest {
    @Test
    fun branchChatKeysAreFreshWhenReturningToTheSameDestination() {
        val first = Screen.Chat("chat", nodeId = "node", branchOffset = 143)
        val returning = Screen.Chat("chat", nodeId = "node", branchOffset = 143)

        assertNotEquals(first, returning)
    }

    @Test
    fun readingAHitKeepsSearchAndTheOriginalChatOnTheStack() {
        val chat = Screen.Chat("live")
        val stack = mutableListOf<NavKey>(Screen.SoftwareHome, chat, Screen.ChatSettings("owner"), Screen.MessageSearch(initialQuery = "原关键词"))
        val nav = Navigator(stack)
        val reader = Screen.HistoryReader("old", "窗口", "node", "message")
        nav.navigate(reader)
        nav.popBackStack()
        assertEquals(Screen.MessageSearch(initialQuery = "原关键词"), stack.last())
        nav.navigate(reader)
        nav.returnToCurrentChat()
        assertEquals(listOf(Screen.SoftwareHome, chat), stack)
    }

    @Test
    fun ordinaryChatKeysKeepStableValueEquality() {
        assertEquals(Screen.Chat("chat"), Screen.Chat("chat"))
    }

    @Test
    fun openChatUsesTheDedicatedSoftwareAxisWithoutMutatingTheCurrentStack() {
        val memoryStack = mutableListOf<NavKey>(
            Screen.SoftwareHome,
            Screen.AssistantMemory("assistant"),
            Screen.History,
        )
        var opened: Screen.Chat? = null
        val navigator = Navigator(
            backStack = memoryStack,
            onOriginPopped = {},
            onSurfaceBack = { false },
            onOpenChatSurface = { chat -> opened = chat; true },
        )
        val target = Screen.Chat("chat", messageId = "message")

        navigator.openChatSurface(target)

        assertEquals(target, opened)
        assertEquals(
            listOf(Screen.SoftwareHome, Screen.AssistantMemory("assistant"), Screen.History),
            memoryStack,
        )
    }

    @Test
    fun replaceAppSurfaceKeepsLockScreenAndDesktop() {
        val stack = mutableListOf<NavKey>(
            Screen.LockScreen,
            Screen.Desktop,
            Screen.Chat("first"),
            Screen.History,
        )

        Navigator(stack).replaceAppSurface(Screen.Chat("second"))

        assertEquals(
            listOf(Screen.LockScreen, Screen.Desktop, Screen.Chat("second")),
            stack,
        )
    }

    @Test
    fun replaceAppSurfaceRetainsLegacyRootBehaviorWithoutDesktop() {
        val stack = mutableListOf<NavKey>(Screen.Setting)

        Navigator(stack).replaceAppSurface(Screen.Chat("chat"))

        assertEquals(listOf(Screen.Chat("chat")), stack)
    }

    @Test
    fun switchingRoomsKeepsOnlyOneEntryAboveEachSoftwareOrigin() {
        for (origin in listOf(
            listOf(Screen.LockScreen, Screen.SoftwareHome),
            listOf(Screen.SoftwareHome, Screen.SetArmillary),
            listOf(Screen.SoftwareHome, Screen.CrossAppRoute("source")),
        )) {
            val stack = mutableListOf<NavKey>().apply { addAll(origin) }
            val navigator = Navigator(stack)
            navigator.navigate(Screen.Habitat)
            repeat(5) {
                navigator.switchHabitatRoom(Screen.DaddyHome)
                assertEquals(origin + Screen.DaddyHome, stack)
                navigator.switchHabitatRoom(Screen.Habitat)
                assertEquals(origin + Screen.Habitat, stack)
            }
            navigator.popBackStack()
            assertEquals(origin, stack)
        }
    }

    @Test
    fun switchingRoomsCollapsesRestoredVisitsWithoutRemovingTheSource() {
        val stack = mutableListOf<NavKey>(Screen.SoftwareHome, Screen.SetArmillary,
            Screen.SetCore, Screen.Habitat, Screen.DaddyHome)
        Navigator(stack).switchHabitatRoom(Screen.Habitat)
        assertEquals(listOf(Screen.SoftwareHome, Screen.SetArmillary, Screen.Habitat), stack)
    }

    @Test
    fun crossAppBackReportsTheExactPoppedOrigin() {
        val stack = mutableListOf<NavKey>(
            Screen.Desktop,
            Screen.ObjectReferences(),
            Screen.CrossAppRoute("root"),
            Screen.CrossAppRoute("child"),
        )
        val popped = mutableListOf<String>()
        val navigator = Navigator(stack, popped::add)

        navigator.popBackStack()
        navigator.popBackStack()

        assertEquals(listOf("child", "root"), popped)
        assertEquals(listOf(Screen.Desktop, Screen.ObjectReferences()), stack)
    }

    @Test
    fun stackReplacementCompletesEveryRemovedCrossAppOrigin() {
        val stack = mutableListOf<NavKey>(
            Screen.LockScreen,
            Screen.Desktop,
            Screen.ObjectReferences(),
            Screen.CrossAppRoute("root"),
            Screen.CrossAppRoute("child"),
        )
        val popped = mutableListOf<String>()
        val navigator = Navigator(stack, popped::add)

        navigator.replaceAppSurface(Screen.Setting)

        assertEquals(listOf("child", "root"), popped)
        assertEquals(listOf(Screen.LockScreen, Screen.Desktop, Screen.Setting), stack)
    }
}
