package me.rerere.rikkahub.ui.pages.software

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.pages.software.visual.CommentUi
import me.rerere.rikkahub.ui.pages.software.visual.DetailComposerState
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.MomentDetailScreen
import me.rerere.rikkahub.ui.pages.software.visual.MomentUi
import me.rerere.rikkahub.ui.pages.software.visual.ObjectSource
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/*
 * 此刻 detail over the real DynamicPostRepository (comments, replies, counts) — the VM is
 * shared with other entry points.
 */

@Composable
fun MomentDetailPage(
    postId: String,
    authorLabel: String,
    onBack: () -> Unit,
    vm: MomentDetailVM = koinViewModel(key = postId) { parametersOf(postId) },
    onOpenTask: (String) -> Unit = {},
    source: String = ObjectSource.TIMELINE,
    backLabel: String = "此间",
    onShareToChat: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val statusInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navInset = with(density) {
        maxOf(
            WindowInsets.navigationBars.getBottom(this).toDp() + LocalSoftwareDockInset.current,
            WindowInsets.ime.getBottom(this).toDp(),
        )
    }
    val list = rememberLazyListState()
    val state by vm.detail.collectAsStateWithLifecycle()
    val text by vm.text.collectAsStateWithLifecycle()
    val target by vm.target.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val editor = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val open = state as? MomentState.Open
    val lines = open?.comments.orEmpty()
    var arrived by remember { mutableStateOf<String?>(null) }
    // The post is item 0, comments follow. After sending, land on the new reply and light it.
    LaunchedEffect(vm.sentId, lines) {
        val id = vm.sentId ?: return@LaunchedEffect
        val index = lines.indexOfFirst { it.row.id == id }
        if (index >= 0) {
            focus.clearFocus()
            list.animateScrollToItem(index + 1)
            arrived = id
            vm.acknowledged()
        }
    }
    val depths = remember(lines) {
        val byId = lines.associateBy { it.row.id }
        lines.associate { line ->
            var d = 0
            var parent = line.parent
            while (parent != null && d < 6) {
                d++
                parent = byId[parent.id]?.parent
            }
            line.row.id to d
        }
    }
    var deleteTarget by remember { mutableStateOf<CommentUi?>(null) }
    val comments = lines.map { line ->
        CommentUi(
            id = line.row.id,
            author = line.row.actorLabel,
            aire = line.row.actorId != INFOSET_USER_ACTOR_ID,
            createdAt = line.row.createdAt,
            text = line.row.value,
            deleted = line.row.deletedAt != null,
            parentAuthor = line.parent?.actorLabel,
            depth = depths[line.row.id] ?: 0,
        )
    }
    val parent = lines.firstOrNull { it.row.id == target }?.row
    val available = target == null || (parent != null && parent.deletedAt == null)
    BackHandler(enabled = open != null && target != null && !vm.busy && deleteTarget == null) {
        vm.choose(null)
    }
    val moment = open?.post?.let { post ->
        MomentUi(
            id = post.id,
            author = post.authorLabel,
            aire = post.authorId != INFOSET_USER_ACTOR_ID,
            publishedAt = post.publishedAt,
            body = post.body,
            photos = open.objects.momentPhotos(),
            liked = open.reaction != null,
            reaction = open.reaction,
            likes = open.reactionCount,
            favorite = open.favorite,
            comments = comments.count { !it.deleted },
        )
    }
    LaunchedEffect(vm.leftPublished) {
        if (vm.leftPublished) {
            vm.handledRemoval()
            onBack()
        }
    }
    SoftwareVisualHost {
        deleteTarget?.let { target ->
            SoftwareAlertDialog(
                containerColor = Infoset.palette.paper,
                onDismissRequest = { if (!vm.changing) deleteTarget = null },
                title = { IText("删除这条评论？", Infoset.type.title) },
                text = { IText("评论内容将被删除，下面的回复会保留。", Infoset.type.body) },
                confirmButton = {
                    QuietAction("删除", {
                        vm.deleteComment(target.id)
                        deleteTarget = null
                    }, enabled = !vm.changing)
                },
                dismissButton = { QuietAction("取消", { deleteTarget = null }, enabled = !vm.changing) },
            )
        }
        val backdrop = rememberHazeState()
        val env = Infoset.env
        val glass = Build.VERSION.SDK_INT >= 33 && !env.lowGpu && !env.thermalSevere && !env.reducedMotion
        MomentDetailScreen(
            discussionSource = if (glass) Modifier.hazeSource(backdrop) else Modifier,
            commentGlass = if (glass) {
                { shape -> Modifier.clip(shape).chatSurfaceGlass(backdrop, Infoset.palette.sheet, shape) }
            } else null,
            historicalTimes = remember(lines) {
                lines.mapNotNull { line ->
                    val row = line.row
                    if (row.source != "historical_comment") return@mapNotNull null
                    val meta = runCatching {
                        kotlinx.serialization.json.Json.parseToJsonElement(row.sourceRef.orEmpty()) as kotlinx.serialization.json.JsonObject
                    }.getOrNull() ?: return@mapNotNull null
                    val date = meta["createdAt"] as? kotlinx.serialization.json.JsonPrimitive ?: return@mapNotNull null
                    val precision = (meta["timePrecision"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                    if (date.isString) row.id to "${date.content}／$precision" else null
                }.toMap()
            },
            postId = postId,
            moment = moment,
            loading = state == MomentState.Loading,
            unavailableMessage = when (state) {
                MomentState.Deleted -> "动态已删除"
                MomentState.Unrestored -> "动态尚未恢复"
                MomentState.Restricted -> "当前没有权限查看这条动态"
                MomentState.Unavailable -> "这条动态暂时无法读取"
                else -> null
            },
            source = source,
            backLabel = backLabel,
            onBack = onBack,
            onShareToChat = onShareToChat,
            comments = comments,
            onReply = { c ->
                vm.choose(c.id)
                scope.launch { runCatching { editor.requestFocus() } }
            },
            onDeleteComment = if (vm.changing) null else ({ c -> deleteTarget = c }),
            list = list,
            composer = DetailComposerState(
                text = text,
                onText = vm::edit,
                targetLabel = if (target == null) null else parent?.actorLabel.orEmpty(),
                targetId = target,
                targetAvailable = available,
                onCancelTarget = { vm.choose(null) },
                busy = vm.busy,
                error = vm.error,
                onSend = { vm.send(authorLabel) },
            ),
            arrivedId = arrived,
            statusInset = statusInset,
            bottomInset = navInset,
            onLike = if (vm.changing) null else ({ vm.react(authorLabel, "LIKE") }),
            onReaction = if (vm.changing) null else ({ vm.react(authorLabel, it) }),
            onFavorite = if (vm.changing) null else ({ vm.favorite(authorLabel) }),
            videoAttachments = {
                open?.objects?.filter { it.kind == "TASK" }?.forEach { member ->
                    androidx.compose.runtime.key(member.id) {
                        MomentTaskCard(postId, member.ref, onOpenTask)
                    }
                }
                if (open != null) {
                    MomentObjectReferenceMembers(open.objects)
                }
                val files = LocalMomentFiles.current
                if (open != null && files != null) {
                    open.objects.filter { it.kind == "VIDEO" }.forEach { member ->
                        androidx.compose.runtime.key(member.id) { MomentVideoMember(member, vm, files) }
                    }
                }
            },
            ownerActions = {
                if (open != null && open.post.authorId == INFOSET_USER_ACTOR_ID) {
                    MomentOwnerActions(
                        !vm.changing,
                        open.post.body,
                        open.objects.isNotEmpty(),
                        vm::editPublishedBody,
                        vm::removePublished
                    )
                }
            },
            interactionFailed = vm.interactionFailed,
            editorModifier = Modifier.focusRequester(editor),
        )
    }
}
