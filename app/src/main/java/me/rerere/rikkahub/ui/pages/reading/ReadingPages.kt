package me.rerere.rikkahub.ui.pages.reading

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.repository.ReadingRepository
import me.rerere.rikkahub.ui.components.ai.GlassSurface
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import org.koin.compose.koinInject

@Composable
fun ReadingShelfPage(
    onOpenBook: (String, Int, String?, Int?) -> Unit,
    onOpenSettings: () -> Unit,
    repository: ReadingRepository = koinInject(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val actor = LocalSettings.current.getCurrentAssistant().id.toString()
    val notice = remember { androidx.compose.material3.SnackbarHostState() }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    val result = runCatching {
                        withContext(Dispatchers.IO) {
                            val resolver = context.contentResolver
                            val name =
                                resolver
                                    .query(
                                        uri,
                                        arrayOf(OpenableColumns.DISPLAY_NAME),
                                        null,
                                        null,
                                        null,
                                    )
                                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
                                    ?: uri.lastPathSegment
                                    ?: "书籍"
                            val bytes =
                                requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
                            repository.importLocal(uri.toString(), name, bytes)
                        }
                    }
                    notice.showSnackbar(
                        result.fold(
                            { "已放进书架 · " + it.title },
                            { "迁入失败 · " + (it.message ?: "未知错误") },
                        )
                    )
                }
        }
    SoftwareVisualHost {
        val surface = rememberHazeState()
        val env = Infoset.env
        val p = Infoset.palette
        val optics = !env.lowGpu && !env.thermalSevere && !env.reducedMotion
        val underlay = if (optics) Modifier.hazeSource(state = surface) else Modifier
        val lens =
            if (optics)
                Modifier.chatSurfaceGlass(
                    surface,
                    p.sheet,
                    RoundedCornerShape(32.dp),
                    GlassSurface.Rail,
                )
            else Modifier.background(p.sheet)
        ShelfScene(
            repository,
            actor,
            notice,
            onOpenBook,
            onOpenSettings,
            pickFile = {
                picker.launch(
                    arrayOf(
                        "text/*",
                        "application/pdf",
                        "application/epub+zip",
                        "application/octet-stream",
                    )
                )
            },
            back = { BackButton() },
            source = underlay,
            lens = lens,
            rail = { m ->
                Image(
                    painterResource(R.drawable.reading_optical_rail),
                    null,
                    m,
                    contentScale = ContentScale.FillBounds,
                )
            },
        )
    }
}
