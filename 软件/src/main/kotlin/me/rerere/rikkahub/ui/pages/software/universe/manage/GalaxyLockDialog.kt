package me.rerere.rikkahub.ui.pages.software.universe.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction

@Composable
internal fun GalaxyLockDialog(
    currentLevel: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.paper,
        modifier = Modifier.testTag("memory.galaxy.lock-dialog"),
        title = { IText("Galaxy 锁定", t.title, color = p.ink) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LockChoice(
                    title = "开放",
                    body = "后台整理可以按现有规则维护这个 Galaxy。",
                    selected = currentLevel == "OPEN",
                    tag = "open",
                    onClick = { onSelect("OPEN") },
                )
                LockChoice(
                    title = "需要确认",
                    body = "Aire 涉及结构变化时先交给隐确认。",
                    selected = currentLevel == "CONFIRM",
                    tag = "confirm",
                    onClick = { onSelect("CONFIRM") },
                )
                LockChoice(
                    title = "固定结构",
                    body = "后台整理不会给它自动添加归属；Aire 也不能改动隐锁定的结构。",
                    selected = currentLevel == "FIXED",
                    tag = "fixed",
                    onClick = { onSelect("FIXED") },
                )
            }
        },
        confirmButton = {},
        dismissButton = { QuietAction("取消", onDismiss) },
    )
}

@Composable
private fun LockChoice(
    title: String,
    body: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        QuietAction(
            (if (selected) "● " else "○ ") + title,
            onClick,
            modifier = Modifier.testTag("memory.galaxy.lock.$tag"),
        )
        IText(body, t.bodySmall, color = p.ink2)
    }
}