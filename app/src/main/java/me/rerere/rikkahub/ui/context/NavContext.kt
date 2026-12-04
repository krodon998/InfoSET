package me.rerere.rikkahub.ui.context

import androidx.compose.runtime.compositionLocalOf
import androidx.navigation3.runtime.NavKey
import me.rerere.rikkahub.Screen

internal fun NavKey?.isPresentationRoot() = this == Screen.Desktop || this == Screen.SoftwareHome

class Navigator(
    private val backStack: MutableList<NavKey>,
    private val onOriginPopped: (String) -> Unit,
    private val onSurfaceBack: () -> Boolean,
    private val onOpenChatSurface: ((Screen.Chat) -> Boolean)? = null,
) {
    constructor(backStack: MutableList<NavKey>, onOriginPopped: (String) -> Unit = {}) :
        this(backStack, onOriginPopped, { false }, null)

    fun navigate(screen: Screen, builder: NavigateOptionsBuilder.() -> Unit = {}) {
        val options = NavigateOptionsBuilder().apply(builder)

        options.popUpToScreen?.let { target ->
            val targetIndex = backStack.indexOfLast { it == target }
            if (targetIndex != -1) {
                val removeFromIndex = if (options.popUpToInclusive) targetIndex else targetIndex + 1
                repeat(backStack.size - removeFromIndex) {
                    removeLastAndCompleteOrigin()
                }
            }
        }

        if (options.launchSingleTop && backStack.lastOrNull() == screen) {
            return
        }

        backStack.add(screen)
    }

    fun clearAndNavigate(screen: Screen) {
        while (backStack.isNotEmpty()) removeLastAndCompleteOrigin()
        backStack.add(screen)
    }

    /**
     * Replace the current InfoSET app surface while keeping the shell beneath it.
     *
     * RikkaHub used to treat chat as the root destination. Inside InfoSET, clearing the whole
     * stack would also discard Desktop and make an opened conversation unable to return home.
     */
    fun replaceAppSurface(screen: Screen) {
        val rootIndex = backStack.indexOfLast { it.isPresentationRoot() }
        if (rootIndex == -1) {
            clearAndNavigate(screen)
            return
        }
        repeat(backStack.size - rootIndex - 1) {
            removeLastAndCompleteOrigin()
        }
        backStack.add(screen)
    }

    /** Open chat through the dedicated SET chat axis when the shell provides one. */
    fun openChatSurface(chat: Screen.Chat) {
        if (onOpenChatSurface?.invoke(chat) == true) return
        replaceAppSurface(chat)
    }

    /** Habitat and the machine room share one place in the software back stack. */
    fun switchHabitatRoom(target: Screen) {
        require(target == Screen.Habitat || target == Screen.DaddyHome)
        fun isRoom(key: NavKey?) = key == Screen.Habitat || key == Screen.DaddyHome || key == Screen.SetCore

        if (Screen.SoftwareHome !in backStack || !isRoom(backStack.lastOrNull())) {
            navigate(target) { launchSingleTop = true }
            return
        }
        // A restored stack can contain several visits from before the two rooms switched in place.
        val firstRoom = backStack.indexOfLast { !isRoom(it) } + 1
        while (backStack.lastIndex > firstRoom) backStack.removeAt(backStack.lastIndex)
        if (backStack[firstRoom] != target) backStack[firstRoom] = target
    }

    fun switchChatBranch(sourceId: String, target: Screen.Chat): Boolean {
        if ((backStack.lastOrNull() as? Screen.Chat)?.id != sourceId) return false
        backStack[backStack.lastIndex] = target
        return true
    }

    fun returnToCurrentChat() {
        val index = backStack.indexOfLast { it is Screen.Chat }
        if (index >= 0) while (backStack.lastIndex > index) removeLastAndCompleteOrigin()
    }

    fun popBackStack() {
        if (onSurfaceBack()) return
        if (backStack.size > 1) {
            removeLastAndCompleteOrigin()
        }
    }

    fun navigateCrossApp(originId: String) {
        navigate(Screen.CrossAppRoute(originId = originId))
    }

    fun backStackSnapshot(): List<NavKey> = backStack.toList()

    private fun removeLastAndCompleteOrigin(): NavKey? = backStack.removeLastOrNull().also { removed ->
        if (removed is Screen.CrossAppRoute) onOriginPopped(removed.originId)
    }
}

class NavigateOptionsBuilder {
    internal var popUpToScreen: Screen? = null
    internal var popUpToInclusive: Boolean = false
    var launchSingleTop: Boolean = false

    fun popUpTo(screen: Screen, builder: PopUpToBuilder.() -> Unit = {}) {
        val options = PopUpToBuilder().apply(builder)
        popUpToScreen = screen
        popUpToInclusive = options.inclusive
    }
}

class PopUpToBuilder {
    var inclusive: Boolean = false
}

val LocalNavController = compositionLocalOf<Navigator> {
    error("No Navigator provided")
}
