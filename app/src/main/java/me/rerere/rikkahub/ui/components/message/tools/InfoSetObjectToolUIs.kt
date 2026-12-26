package me.rerere.rikkahub.ui.components.message.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Tools
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.tools.CrossAppOperationToolNames
import me.rerere.rikkahub.data.ai.tools.ObjectReferenceToolNames
import me.rerere.rikkahub.ui.context.LocalNavController

/**
 * Chat-side object result projection. Source objects remain owned by their App repositories;
 * this card only exposes stable references/status and routes to the existing management surface.
 */
private data class ObjectResultProjection(
    val title: String,
    val status: String?,
    val summary: String?,
    val stableRef: String?,
)

object ObjectReferenceToolUI : ToolUIRenderer {
    override val toolName: String = ObjectReferenceToolNames.MANAGE

    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.Tools

    @Composable
    override fun title(context: ToolUIContext): String = when (context.arguments.getStringContent("action")) {
        "link" -> "连接对象引用"
        "resolve" -> "查看对象引用"
        "list" -> "列出对象引用"
        "unlink" -> "移除对象引用"
        else -> "对象引用"
    }

    override fun hasSummary(context: ToolUIContext): Boolean = context.content != null

    @Composable
    override fun Summary(context: ToolUIContext) {
        ObjectResultSummary(context.objectReferenceProjection())
    }

    @Composable
    override fun Preview(context: ToolUIContext, onDismissRequest: () -> Unit) {
        val nav = LocalNavController.current
        ObjectResultPreview(
            projection = context.objectReferenceProjection(),
            actionLabel = "打开引用管理",
            onAction = {
                onDismissRequest()
                nav.navigate(Screen.ObjectReferences())
            },
        )
    }
}

object CrossAppOperationToolUI : ToolUIRenderer {
    override val toolName: String = CrossAppOperationToolNames.MANAGE

    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.Tools

    @Composable
    override fun title(context: ToolUIContext): String = when (context.arguments.getStringContent("action")) {
        "move_reference" -> "跨 App 移动引用"
        "status" -> "查看跨 App 操作"
        "list" -> "跨 App 操作列表"
        "incidents" -> "维修事件"
        else -> "跨 App 操作"
    }

    override fun hasSummary(context: ToolUIContext): Boolean = context.content != null

    @Composable
    override fun Summary(context: ToolUIContext) {
        ObjectResultSummary(context.crossAppProjection())
    }

    @Composable
    override fun Preview(context: ToolUIContext, onDismissRequest: () -> Unit) {
        val nav = LocalNavController.current
        ObjectResultPreview(
            projection = context.crossAppProjection(),
            actionLabel = "打开操作审阅",
            onAction = {
                onDismissRequest()
                nav.navigate(Screen.CrossAppOperations)
            },
        )
    }
}

@Composable
private fun ObjectResultSummary(projection: ObjectResultProjection) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        projection.status?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        projection.summary?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
            )
        }
        projection.stableRef?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun ObjectResultPreview(
    projection: ObjectResultProjection,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxHeight(0.7f)
            .padding(18.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(projection.title, style = MaterialTheme.typography.headlineSmall)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ObjectResultSummary(projection)
            }
        }
        Button(onClick = onAction) {
            Text(actionLabel)
        }
    }
}

private fun ToolUIContext.objectReferenceProjection(): ObjectResultProjection {
    val status = content.getStringContent("status")
    val title = content.getStringContent("title")
        ?: content.getStringContent("source_ref")
        ?: "对象引用"
    return ObjectResultProjection(
        title = title,
        status = status,
        summary = content.getStringContent("summary"),
        stableRef = content.getStringContent("source_ref") ?: content.getStringContent("edge_id"),
    )
}

private fun ToolUIContext.crossAppProjection(): ObjectResultProjection {
    val status = content.getStringContent("status")
    val risk = content.getStringContent("risk_level")
    val pending = content.getStringContent("pending_confirmations")
    val message = content.getStringContent("message")
    val summary = buildList {
        message?.let(::add)
        risk?.let { add("风险 · $it") }
        pending?.takeIf { it != "0" }?.let { add("待本人确认 · $it") }
    }.joinToString(" · ").takeIf(String::isNotBlank)
    return ObjectResultProjection(
        title = content.getStringContent("operation_id") ?: "跨 App 操作",
        status = status,
        summary = summary,
        stableRef = content.getStringContent("maintenance_incident_id"),
    )
}
