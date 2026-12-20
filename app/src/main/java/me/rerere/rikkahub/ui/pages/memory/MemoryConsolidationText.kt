package me.rerere.rikkahub.ui.pages.memory

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.MemoryConsolidationRun
import me.rerere.rikkahub.data.model.memoryTitleOf

/** 一句话说明一次整理的结果 */
@Composable
internal fun MemoryConsolidationRun.resultText(): String = when {
    error != null -> stringResource(R.string.assistant_page_memory_dream_failed, error)
    driftOnly && reviewedDrifters == 0 -> "没有待整理的漂流原子"
    !hasChanges && reviewedDrifters > 0 -> "本次没有新增归属"
    !hasChanges -> stringResource(R.string.assistant_page_memory_dream_no_changes)
    else -> stringResource(
        R.string.assistant_page_memory_dream_updated,
        (listOfNotNull(changedAtomIds.distinct().size.takeIf { it > 0 }?.let { "$it 条原子" }) +
            changedPaths.map { titles[it] ?: memoryFileTitle(it) } +
            deletedPaths.map { stringResource(R.string.assistant_page_memory_dream_removed, memoryFileTitle(it)) })
            .joinToString(", "),
    )
} + if (error == null && reviewedDrifters > 0) {
    "\n本次检查 $reviewedDrifters · 已归类 $placedDrifters · 本批未归类 ${reviewedDrifters - placedDrifters}"
} else ""

// 删掉的文件读不到标题，从文件名推
private fun memoryFileTitle(path: String): String = memoryTitleOf(path.substringAfterLast('/').removeSuffix(".md"))
