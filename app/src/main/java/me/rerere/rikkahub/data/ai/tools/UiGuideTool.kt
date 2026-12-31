package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.buildJsonObject
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.intelligent.UI_GUIDE
import me.rerere.rikkahub.data.ai.intelligent.uiCatalog

/** Local, read-only schema documentation. No conversation, storage or device access. */
internal fun uiGuideTool() = Tool(
    name = UI_GUIDE,
    description = "获取叙说 Intelligent UI 原生交互、图表、SVG 动画、画布、小游戏和原位更新协议。无需参数。",
    parameters = { InputSchema.Obj(buildJsonObject {}, emptyList()) },
    needsApproval = { false },
    execute = { listOf(UIMessagePart.Text(uiCatalog())) },
)
