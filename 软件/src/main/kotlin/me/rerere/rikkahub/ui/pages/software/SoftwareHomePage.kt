package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import org.koin.androidx.compose.koinViewModel

@Composable
fun SoftwareHomePage(
    authorLabel: String,
    onOpenChat: () -> Unit,
    onOpenMoment: (String) -> Unit,
    vm: SoftwareHomeVM = koinViewModel(),
) {
    val posts by vm.timeline.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    var anchor by rememberSaveable { mutableStateOf<String?>(null) }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(posts != null) {
        val key = anchor ?: return@LaunchedEffect
        val rows = posts ?: return@LaunchedEffect
        val index = when (key) {
            "home" -> 0
            "composer" -> 1
            else -> rows.indexOfFirst { "post:" + it.post.id == key }.takeIf { it >= 0 }?.plus(2)
        }
        if (index != null) list.scrollToItem(index, offset)
        anchor = null
    }
    val draft by vm.draft.collectAsStateWithLifecycle()
    val accent = MaterialTheme.colorScheme.primary
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.testTag("software.timeline").widthIn(max = 680.dp).fillMaxWidth()
                .statusBarsPadding().navigationBarsPadding().imePadding(),
            state = list,
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "home") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Infoset", color = accent, style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("此间", modifier = Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Serif)
                        Canvas(Modifier.size(52.dp)) {
                            val r = size.minDimension * .42f
                            drawCircle(accent.copy(alpha = .42f), r, style = Stroke(1.dp.toPx()))
                            drawCircle(accent.copy(alpha = .25f), r * .59f, style = Stroke(1.dp.toPx()))
                            drawCircle(accent, 3.dp.toPx())
                            drawCircle(accent, 2.dp.toPx(), center + Offset(r * .8f, -r * .6f))
                        }
                    }
                    FilledTonalButton(onClick = onOpenChat) { Text("继续聊天") }
                }
            }
            item(key = "composer") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider()
                    Text("此刻", modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Serif)
                    OutlinedTextField(
                        value = draft,
                        onValueChange = vm::edit,
                        label = { Text("写一条动态") },
                        modifier = Modifier.fillMaxWidth(),
                        readOnly = vm.publishing,
                        maxLines = 6,
                        isError = vm.publishFailed,
                    )
                    if (vm.publishFailed) Text("发布失败，内容已保留，可以再试一次。", color = MaterialTheme.colorScheme.error)
                    Button(
                        onClick = { vm.publish(authorLabel) },
                        enabled = draft.isNotBlank() && !vm.publishing,
                    ) { Text(if (vm.publishing) "发布中…" else "发布") }
                }
            }
            val timeline = posts
            if (timeline == null || timeline.isEmpty()) {
                item { Text(if (timeline == null) "正在读取动态…" else "还没有已发布的动态。") }
            } else {
                items(timeline, key = { "post:" + it.post.id }) { row ->
                    val post = row.post
                    Column(
                        modifier = Modifier.fillMaxWidth().testTag("moment:" + post.id).clickable(onClickLabel = "查看动态") {
                            anchor = list.layoutInfo.visibleItemsInfo
                                .firstOrNull { it.index == list.firstVisibleItemIndex }?.key as? String
                            offset = list.firstVisibleItemScrollOffset
                            onOpenMoment(post.id)
                        }.padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        HorizontalDivider()
                        Text(post.authorLabel, style = MaterialTheme.typography.titleSmall)
                        post.publishedAt?.let { Text(dateFormat.format(Date(it)), style = MaterialTheme.typography.labelMedium) }
                        Text(post.body?.takeIf { it.isNotBlank() } ?: "附件动态",
                            style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Serif)
                        Text("${row.commentCount} 条评论", style = MaterialTheme.typography.labelMedium, color = accent)
                    }
                }
            }
        }
    }
}
