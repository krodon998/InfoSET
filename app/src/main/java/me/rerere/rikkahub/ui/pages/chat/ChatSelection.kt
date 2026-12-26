package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import androidx.compose.ui.res.stringResource
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.rikkahub.R
import kotlin.uuid.Uuid

/**
 * 消息多选（导出 / 隐藏 / 永久删除）的状态。放在外面是为了让顶栏菜单也能直接进入多选。
 */
@Stable
class ChatSelectionState {
    var selecting by mutableStateOf(false)
    val selectedItems = mutableStateListOf<Uuid>()

    fun start(ids: List<Uuid>) {
        selectedItems.clear()
        selectedItems.addAll(ids)
        selecting = true
    }

    fun cancel() {
        selecting = false
        selectedItems.clear()
    }

    fun isAllSelected(ids: List<Uuid>): Boolean =
        selectedItems.isNotEmpty() && ids.all { it in selectedItems }

    // 全部选中时清空，否则补齐成全选
    fun toggleAll(ids: List<Uuid>) {
        val allSelected = isAllSelected(ids)
        selectedItems.clear()
        if (!allSelected) {
            selectedItems.addAll(ids)
        }
    }
}

@Composable
fun rememberChatSelectionState(): ChatSelectionState = remember { ChatSelectionState() }

/**
 * 多选时浮在底部的工具栏：取消、全选/取消全选、确认。
 */
@Composable
internal fun ChatSelectionToolbar(
    state: ChatSelectionState,
    allIds: List<Uuid>,
    onConfirm: () -> Unit,
    backdrop: dev.chrisbanes.haze.HazeState,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = state.selecting,
        modifier = modifier,
        enter = slideInVertically(
            initialOffsetY = { it * 2 },
        ),
        exit = slideOutVertically(
            targetOffsetY = { it * 2 },
        ),
    ) {
        val software = LocalSoftwareSurface.current
        val shape = RoundedCornerShape(25.dp)
        Surface(
            modifier = if (software) Modifier.clip(shape).chatSurfaceGlass(backdrop, Infoset.palette.paper, shape) else Modifier,
            shape = shape,
            color = if (software) Infoset.palette.paper.copy(alpha = .24f) else MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, if (software) Infoset.palette.line2 else MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = state::cancel) {
                    Icon(HugeIcons.Cancel01, stringResource(R.string.cancel))
                }
                Text(stringResource(R.string.history_page_selected_count, state.selectedItems.size),
                    style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = { state.toggleAll(allIds) }) {
                    Text(stringResource(if (state.isAllSelected(allIds)) R.string.chat_page_deselect_all else R.string.chat_page_select_all))
                }
                TextButton(onClick = onConfirm, enabled = state.selectedItems.isNotEmpty()) {
                    Text("导出 / 删除")
                }
            }
        }
    }
}
