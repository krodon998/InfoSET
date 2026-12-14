package me.rerere.rikkahub.ui.pages.software

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity
import me.rerere.rikkahub.data.db.entity.ManagedFileEntity
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.LocalPhotoPainter
import me.rerere.rikkahub.ui.pages.software.visual.PhotoUi
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction

// Only the user-selected moment image collection is selectable here. Restored rows cannot
// name arbitrary local files, other collections, remote URLs, or content providers.
internal val LocalMomentFiles = androidx.compose.runtime.staticCompositionLocalOf {
    org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<FilesManager>()
}

private val photoPath =
    Regex("""moment_images/[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}\.[a-zA-Z0-9]{1,8}""")

internal fun ManagedFileEntity.isMomentPhoto() =
    folder == FileFolders.MOMENT_IMAGES && mimeType.startsWith("image/") && photoPath.matches(relativePath)

internal fun List<DynamicPostObjectEntity>.momentPhotos() = sortedBy { it.position }
    .filter { it.kind == "PHOTO" }
    .map { PhotoUi(id = it.id, uri = it.ref.takeIf(photoPath::matches)) }

@Composable
internal fun MomentPhotoPicker(files: FilesManager, path: String?, enabled: Boolean, select: (String?) -> Unit) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    QuietAction(if (path == null) "添加图片" else "更换图片", { open = true }, enabled = enabled)
    if (path != null) QuietAction("移除已选图片", { select(null) }, enabled = enabled)
    if (!open) return
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var importFailed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                importing = true
                importFailed = false
                try {
                    require(uri.scheme == "content")
                    val mime = files.getFileMimeType(uri)
                    val extension = when (mime) {
                        "image/png" -> "png"
                        "image/jpeg" -> "jpg"
                        "image/webp" -> "webp"
                        "image/gif" -> "gif"
                        else -> error("Unsupported image")
                    }
                    val image = files.saveManagedFromUri(FileFolders.MOMENT_IMAGES, uri, "此刻图片.$extension", mime)
                    select(image.relativePath)
                    open = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    importFailed = true
                } finally {
                    importing = false
                }
            }
        }
    }
    val rows by remember(
        files
    ) { files.observe(FileFolders.MOMENT_IMAGES) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val images = rows.filter { it.isMomentPhoto() }
    var deleting by remember { mutableStateOf<ManagedFileEntity?>(null) }
    var deleteFailed by remember { mutableStateOf(false) }
    val pending = deleting
    if (pending != null) {
        AlertDialog(
            containerColor = Infoset.palette.paper,
            onDismissRequest = { deleting = null },
            title = { IText("从此刻图库删除原图？", Infoset.type.title) },
            text = { IText("引用这张图的动态会保留图片占位。设备相册中的文件不受影响。", Infoset.type.body) },
            confirmButton = {
                QuietAction("删除图库原图", {
                    deleting = null
                    scope.launch {
                        deleteFailed = false
                        try {
                            check(files.removeMomentImage(pending))
                            if (path == pending.relativePath) select(null)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            deleteFailed = true
                        }
                    }
                })
            },
            dismissButton = { QuietAction("取消", { deleting = null }) },
        )
        return
    }
    val painter = LocalPhotoPainter.current
    AlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = { if (!importing) open = false },
        title = { IText("选择一张图片", Infoset.type.title) },
        text = {
            Column {
                QuietAction(if (importing) "导入中…" else "从设备导入到此刻图库", {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }, enabled = !importing)
                if (importFailed) IText("图片未导入。请选择可读取的 PNG、JPEG、WebP 或 GIF。", Infoset.type.bodySmall)
                if (deleteFailed) IText("原图未能删除，请重试。", Infoset.type.bodySmall)
                if (images.isEmpty()) {
                    IText("此刻图库还没有图片。", Infoset.type.bodySmall)
                } else {
                    FadingColumn(Modifier.heightIn(max = 360.dp)) {
                        items(images, key = { it.relativePath }) { image ->
                            QuietAction(image.displayName, {
                                select(image.relativePath)
                                open = false
                            }, enabled = !importing) {
                                painter.Paint(
                                    PhotoUi(image.relativePath, uri = image.relativePath),
                                    Modifier.size(44.dp)
                                )
                            }
                            QuietAction("删除这张图库原图…", { deleting = image }, enabled = !importing)
                        }
                    }
                }
            }
        },
        confirmButton = { QuietAction("关闭", { open = false }, enabled = !importing) },
    )
}
