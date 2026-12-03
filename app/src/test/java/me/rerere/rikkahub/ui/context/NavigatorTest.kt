package me.rerere.rikkahub.ui.context

import androidx.navigation3.runtime.NavKey
import me.rerere.rikkahub.Screen
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigatorTest {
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
