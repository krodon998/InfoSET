package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionTypes
import me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.LocalPhotoPainter
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Read-only view of an archived Moment. It deliberately reads the original object rows instead of
 * rebuilding attachments from the current source apps, so archive review cannot mutate or replace
 * the frozen membership of the post.
 */
@Composable
internal fun ArchivedMomentPreview(
    post: DynamicPostEntity,
    onDismiss: () -> Unit,
) {
    val posts = koinInject<DynamicPostRepository>()
    val objects by remember(posts, post.id) {
        posts.observeObjects(post.id)
    }.collectAsStateWithLifecycle(initialValue = null)
    val interactions by remember(posts, post.id) {
        posts.observeInteractions(post.id)
    }.collectAsStateWithLifecycle(initialValue = null)

    AlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = onDismiss,
        title = { IText("归档动态", Infoset.type.title) },
        text = {
            FadingColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .testTag("moment.archive.preview"),
            ) {
                item(key = "meta") {
                    Mono(
                        listOfNotNull(
                            post.publishedAt?.let { "PUBLISHED · " + archiveTime.format(Date(it)) },
                            post.archivedAt?.let { "ARCHIVED · " + archiveTime.format(Date(it)) },
                        ).joinToString("  ·  "),
                        micro = true,
                    )
                    Spacer(Modifier.height(8.dp))
                    IText(post.body?.takeIf { it.isNotBlank() } ?: "附件动态", Infoset.type.body)
                    Spacer(Modifier.height(12.dp))
                    IText("原成员", Infoset.type.title)
                }
                when {
                    objects == null -> item(key = "loading") {
                        IText("正在读取原成员…", Infoset.type.bodySmall)
                    }
                    objects.isNullOrEmpty() -> item(key = "empty") {
                        IText("这条动态没有附件成员。", Infoset.type.bodySmall)
                    }
                    else -> items(objects.orEmpty(), key = { it.id }) { member ->
                        ArchivedMomentMember(member)
                    }
                }
                item(key = "interaction-head") {
                    Spacer(Modifier.height(14.dp))
                    IText("原互动", Infoset.type.title)
                    val rows = interactions
                    IText(
                        if (rows == null) {
                            "正在读取评论与互动…"
                        } else {
                            val comments = rows.count {
                                it.type == DynamicPostInteractionTypes.COMMENT ||
                                    it.type == DynamicPostInteractionTypes.REPLY
                            }
                            val reactions = rows.count { it.type == DynamicPostInteractionTypes.REACTION }
                            val favorites = rows.count { it.type == DynamicPostInteractionTypes.FAVORITE }
                            "评论 / 回复 $comments · Reaction $reactions · 收藏 $favorites"
                        },
                        Infoset.type.bodySmall,
                    )
                }
                if (!interactions.isNullOrEmpty()) {
                    items(interactions.orEmpty(), key = { "interaction:" + it.id }) { interaction ->
                        ArchivedMomentInteraction(interaction, interactions.orEmpty())
                    }
                } else if (interactions != null) {
                    item(key = "interaction-empty") {
                        IText("这条动态还没有互动。", Infoset.type.bodySmall)
                    }
                }
            }
        },
        confirmButton = { QuietAction("返回归档", onDismiss) },
    )
}

@Composable
private fun ArchivedMomentMember(member: DynamicPostObjectEntity) {
    val painter = LocalPhotoPainter.current
    Column(
        Modifier
            .fillMaxWidth()
            .testTag("moment.archive.member:${member.id}"),
    ) {
        Spacer(Modifier.height(10.dp))
        IText(
            when (member.kind) {
                "PHOTO" -> "图片"
                "VIDEO" -> "视频"
                "TASK" -> "待办引用"
                else -> member.kind
            } + (member.label?.let { " · $it" } ?: ""),
            Infoset.type.body,
        )
        Mono(member.ref, micro = true)
        if (member.kind == "PHOTO") {
            val photo = remember(member.id, member.ref) {
                listOf(member).momentPhotos().firstOrNull()
            }
            if (photo != null) {
                Spacer(Modifier.height(6.dp))
                painter.Paint(photo, Modifier.fillMaxWidth().height(170.dp))
            }
        }
    }
}

@Composable
private fun ArchivedMomentInteraction(
    interaction: DynamicPostInteractionEntity,
    all: List<DynamicPostInteractionEntity>,
) {
    val parent = interaction.parentInteractionId?.let { id -> all.firstOrNull { it.id == id } }
    Column(
        Modifier
            .fillMaxWidth()
            .testTag("moment.archive.interaction:${interaction.id}"),
    ) {
        Spacer(Modifier.height(8.dp))
        when (interaction.type) {
            DynamicPostInteractionTypes.REACTION -> {
                IText(
                    "${interaction.actorLabel} · Reaction · ${interaction.value ?: "已取消"}",
                    Infoset.type.bodySmall,
                )
            }
            DynamicPostInteractionTypes.FAVORITE -> {
                IText("${interaction.actorLabel} · 已收藏", Infoset.type.bodySmall)
            }
            DynamicPostInteractionTypes.COMMENT,
            DynamicPostInteractionTypes.REPLY -> {
                val kind = if (interaction.type == DynamicPostInteractionTypes.REPLY) "回复" else "评论"
                IText(
                    buildString {
                        append(interaction.actorLabel).append(" · ").append(kind)
                        parent?.let { append(" → ").append(it.actorLabel) }
                    },
                    Infoset.type.bodySmall,
                )
                IText(
                    interaction.value?.takeIf { interaction.deletedAt == null } ?: "该评论已删除",
                    Infoset.type.body,
                )
            }
        }
    }
}

private val archiveTime = SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.getDefault())
