package me.rerere.rikkahub.ui.software

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.ui.context.LocalSettings
import org.koin.core.context.GlobalContext

internal fun ComposeContentTestRule.setJourneyContent(content: @Composable () -> Unit) {
    val settings = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded() }
    setContent { CompositionLocalProvider(LocalSettings provides settings, content = content) }
}
