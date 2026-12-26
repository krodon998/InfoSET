package me.rerere.rikkahub.ui.pages.software

import androidx.compose.runtime.Composable
import me.rerere.rikkahub.ui.pages.software.visual.ObjectSource

/**
 * 「此刻」在 Infoset 软件模式里的独立一级 Surface。
 *
 * 这里复用同一套 DynamicPost / SharedState 正本与时间线呈现器，只定义此刻自己的入口边界；
 * 不持有首页副本，也不建立第二份状态或动态数据。
 */
@Composable
fun MomentPage(
    authorLabel: String,
    onOpenMoment: (id: String, source: String) -> Unit,
    onOpenChat: () -> Unit,
    onOpenHabitat: () -> Unit,
    onOpenMailbox: () -> Unit,
) {
    SoftwareHomePage(
        authorLabel = authorLabel,
        momentsOnly = true,
        onOpenMoment = { id -> onOpenMoment(id, ObjectSource.MOMENT) },
        onOpenMomentFrom = { id, _ -> onOpenMoment(id, ObjectSource.MOMENT) },
        onOpenChat = onOpenChat,
        onOpenHabitat = onOpenHabitat,
        onOpenMailbox = onOpenMailbox,
    )
}
