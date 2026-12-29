package me.rerere.rikkahub.ui.software

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.backup.BackupVM
import me.rerere.rikkahub.ui.pages.backup.tabs.ImportExportTab
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.ui.toast.rememberToasterState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.androidx.compose.koinViewModel
import java.io.File

@RunWith(AndroidJUnit4::class)
class MigrationPreparationEntryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun actualLocalBackupTabShowsDistinctInventoryOnlyPreparation() {
        compose.setContent {
            CompositionLocalProvider(LocalToaster provides rememberToasterState()) {
                InfosetVisualTheme(night = true) {
                    val vm: BackupVM = koinViewModel()
                    ImportExportTab(vm, onShowRestartDialog = {})
                }
            }
        }
        val entry = compose.onNodeWithText("加密搬家准备包")
        entry.performScrollTo().assertIsDisplayed()
        val output = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "v1253-preflight-entry.png")
        // Screenshot only the entry. Never capture the secure passphrase dialog.
        output.outputStream().use { stream ->
            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, stream))
        }
        entry.performClick()
        compose.onNodeWithText("独立搬家准备包").assertExists()
        compose.onNodeWithText("此操作不打开或导出任何主体的私密日记或密封信件", substring = true).assertExists()
        compose.onNodeWithText("生成准备包").assertIsEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("独立搬家准备包").assertDoesNotExist()
    }
}
