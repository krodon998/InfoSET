package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.fadingScroll

@Composable
internal fun NebulaInfoSheet(
    nebula: NebulaVisual,
    onDismiss: () -> Unit,
    onEstablishGalaxy: (() -> Unit)? = null,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Box(
        Modifier.fillMaxSize().background(
            p.base.copy(alpha = .58f)
        ).clickable(onClick = onDismiss).testTag("memory.nebula.scrim"),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(top = 60.dp).folioDrawer().background(p.sheet).clickable {}
                .testTag("memory.nebula.sheet").fadingScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            FolioRule()
            IText("星云观测", t.label, color = p.accent)
            IText(nebula.explanation, t.section, color = p.ink)
            FolioNote("成员 ${nebula.memberCount} 条")
            FolioNote("凝聚度 ${"%.2f".format(nebula.cohesion)}")
            FolioNote("共同出现 ${nebula.days} 天 · ${nebula.sources} 个来源")
            FolioNote("持续观察 ${nebula.persistence} 次")
            if (nebula.proposalId != null && onEstablishGalaxy != null) {
                FolioAction(
                    "建立 Galaxy",
                    onClick = onEstablishGalaxy,
                    modifier = Modifier.testTag("memory.nebula.establish")
                )
            }
        }
        RoundBack(
            onBack = onDismiss,
            label = "关闭星云详情",
            modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp)
        )
    }
}
