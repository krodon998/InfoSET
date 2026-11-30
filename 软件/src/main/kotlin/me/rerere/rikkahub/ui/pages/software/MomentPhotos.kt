package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import java.io.File
import me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity
import me.rerere.rikkahub.data.db.entity.ManagedFileEntity
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.ui.pages.software.visual.PhotoUi

// Only the user-curated sticker collection is selectable here. Restored rows cannot
// name arbitrary local files, other collections, remote URLs, or content providers.
private val photoPath = Regex("""stickers/[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}\.[a-zA-Z0-9]{1,8}""")

internal fun ManagedFileEntity.isMomentPhoto() =
    folder == FileFolders.STICKERS && mimeType.startsWith("image/") && photoPath.matches(relativePath)

internal fun List<DynamicPostObjectEntity>.momentPhotos() = sortedBy { it.position }
    .filter { it.kind == "PHOTO" }
    .map { PhotoUi(id = it.id, uri = it.ref.takeIf(photoPath::matches)) }

internal fun localMomentPhoto(root: File, item: ManagedFileEntity): File? {
    if (!item.isMomentPhoto()) return null
    val file = File(root, item.relativePath)
    return file.takeIf { it.canonicalFile == File(root.canonicalFile, item.relativePath) && it.isFile && it.canRead() }
}

@Composable
internal fun MomentPhotoPicker(files: FilesManager, path: String?, enabled: Boolean, select: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    QuietAction(if (path == null) "从表情图库选图" else "更换图片", { open = true }, enabled = enabled)
    if (path != null) QuietAction("移除已选图片", { select(null) }, enabled = enabled)
    if (!open) return
    val rows by remember(files) { files.observe(FileFolders.STICKERS) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val images = rows.filter { it.isMomentPhoto() }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("选择一张图片") },
        text = {
            if (images.isEmpty()) Text("表情图库还没有可用图片。")
            else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(images, key = { it.relativePath }) { image ->
                    QuietAction(image.displayName, { select(image.relativePath); open = false })
                }
            }
        },
        confirmButton = { QuietAction("关闭", { open = false }) },
    )
}
