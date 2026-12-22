package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ui.context.LocalSettings

/** Image exports have no expand button. They always render full source. */
internal val LocalFullText = staticCompositionLocalOf { false }

internal fun String.needsTextFold(): Boolean = length > 480 || lineSequence().drop(10).any()

internal fun String.foldPreview(): String {
    val head = take(180).lineSequence().take(4).joinToString("\n").trimEnd()
    return (if (head.lastOrNull()?.isHighSurrogate() == true) head.dropLast(1) else head) + "…"
}

@Composable
internal fun FoldableMessageText(
    body: String,
    sourceId: String?,
    content: @Composable () -> Unit,
) {
    if (LocalFullText.current || !LocalSettings.current.displaySetting.codeBlockAutoCollapse || !body.needsTextFold()) {
        content()
        return
    }

    var expanded by rememberSaveable(sourceId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val start = remember { BringIntoViewRequester() }
    Column(Modifier.animateContentSize()) {
        Column(Modifier.bringIntoViewRequester(start)) {
            if (expanded) content() else Text(remember(body) { body.foldPreview() })
        }
        TextButton(onClick = {
            expanded = !expanded
            if (!expanded) scope.launch {
                withFrameNanos { }
                start.bringIntoView()
            }
        }) {
            Text(if (expanded) "收起" else "展开全文", style = MaterialTheme.typography.labelMedium)
        }
    }
}
