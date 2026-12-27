package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.software.MemoryStarMap

@Composable
fun MemoryUniverseEntry(
    useV2: Boolean,
    memoryId: String,
    atoms: List<MemoryAtom>,
    modifier: Modifier = Modifier,
    initialArchive: Boolean = false,
    reviewEntry: Boolean = false,
    axisRoot: Boolean = false,
    playerActor: kotlin.uuid.Uuid? = null,
    sourceActor: kotlin.uuid.Uuid? = null,
    onReviewGalaxy: (String) -> Unit = {},
    initialGovernanceEntry: GovernanceEntry? = null,
    onOpenMarkdownSource: (memoryId: String, path: String) -> Unit = { _, _ -> },
    onOpenChatSource: (conversationId: String, messageId: String?) -> Unit = { _, _ -> },
    onUpdateAtom: (MemoryAtom) -> Unit = {},
    onDeleteAtom: (MemoryAtom) -> Unit = {},
    initialAtomId: String? = null,
    onCloseInitialAtom: (() -> Unit)? = null,
    overviewChrome: @Composable BoxScope.() -> Unit = {},
) {
    if (useV2) {
        MemoryUniverseScreen(
            memoryId = memoryId,
            modifier = modifier,
            initialArchive = initialArchive,
            reviewEntry = reviewEntry,
            axisRoot = axisRoot,
            playerActor = playerActor,
            sourceActor = sourceActor,
            onReviewGalaxy = onReviewGalaxy,
            initialGovernanceEntry = initialGovernanceEntry,
            onOpenMarkdownSource = onOpenMarkdownSource,
            onOpenChatSource = onOpenChatSource,
            onUpdateAtom = onUpdateAtom,
            onDeleteAtom = onDeleteAtom,
            initialAtomId = initialAtomId,
            onCloseInitialAtom = onCloseInitialAtom,
            overviewChrome = overviewChrome,
        )
    } else {
        MemoryStarMap(
            memoryId = memoryId,
            atoms = atoms,
            modifier = modifier,
            onOpenMarkdownSource = onOpenMarkdownSource,
            onOpenChatSource = onOpenChatSource,
            onUpdateAtom = onUpdateAtom,
            onDeleteAtom = onDeleteAtom,
            overviewChrome = overviewChrome,
        )
    }
}
