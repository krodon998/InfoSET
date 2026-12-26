package me.rerere.rikkahub.ui.pages.software

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.ui.components.ui.VideoPlayerDialog
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import java.io.File

@Composable
internal fun MomentVideoPicker(files: FilesManager, vm: SoftwareHomeVM, selected: Boolean) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        vm.importVideo(uri, files)
    }
    val enabled = !vm.publishing && !vm.importingVideo
    QuietAction(if (vm.importingVideo) "正在导入视频…" else if (selected) "更换视频" else "添加视频",
        { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }, enabled = enabled)
    if (selected) QuietAction("移除已选视频", { vm.selectVideo(null) }, enabled = enabled)
    if (vm.videoImportFailed) IText("视频未导入。请选择 64 MiB 以内的 H.264 SDR MP4。", Infoset.type.bodySmall)
}

@Composable
internal fun MomentVideoMember(member: DynamicPostObjectEntity, vm: MomentDetailVM, files: FilesManager) {
    val row by remember(files, member.ref) { files.observeByRelativePath(member.ref) }.collectAsStateWithLifecycle(null)
    var available by remember(member.id, row) { mutableStateOf(false) }
    var playing by remember(member.id, row) { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(member.id, row) { available = row != null && vm.videoFile(member.id, files) != null }
    if (available) QuietAction("播放视频", {
        scope.launch {
            playing = vm.videoFile(member.id, files)
            available = playing != null
        }
    }) else IText("视频暂不可用", Infoset.type.bodySmall)
    playing?.let { VideoPlayerDialog(file = it, onDismissRequest = { playing = null }, allowExternalPlayback = false) }
}
