package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.isEmptyUIMessage
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.ui.AutoAIIcon
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface

@Composable
internal fun ChatMessageLayout(
    message: UIMessage,
    assistant: Assistant?,
    model: Model?,
    loading: Boolean,
    modifier: Modifier,
    onTapAssistant: (() -> Unit)?,
    translationButton: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val settings = LocalSettings.current.displaySetting
    val user = message.role == MessageRole.USER
    val translationRail = if (translationButton != null) 36.dp else 28.dp
    val align = if (user) Alignment.End else Alignment.Start
    val showIdentity = !message.parts.isEmptyUIMessage() || (loading && message.role == MessageRole.ASSISTANT)
    val userAvatar: @Composable () -> Unit = {
        if (user && showIdentity && settings.showUserAvatar) {
            UIAvatar(
                name = settings.userNickname,
                value = settings.userAvatar,
                modifier = Modifier.size(28.dp),
                loading = false
            )
        }
    }
    if (LocalSoftwareSurface.current) {
        val assistantIcon = showIdentity && message.role == MessageRole.ASSISTANT &&
            (assistant?.useAssistantAvatar == true || (model != null && settings.showModelIcon))
        val hasAvatar = assistantIcon || (user && showIdentity && settings.showUserAvatar)
        Box(modifier.fillMaxWidth()) {
            val minimum = when {
                translationButton == null -> 0.dp
                hasAvatar -> 76.dp
                else -> 36.dp
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = minimum),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Top,
            ) {
                if (assistantIcon) {
                    Box(Modifier.size(translationRail), contentAlignment = Alignment.TopCenter) {
                        ChatMessageAssistantAvatar(
                            message.role,
                            loading,
                            model,
                            assistant,
                            onDoubleTap = onTapAssistant,
                            portraitOnly = true,
                        )
                    }
                } else if (!user && translationButton != null) {
                    Spacer(Modifier.size(translationRail))
                }
                Column(
                    Modifier.weight(1f).then(if (translationButton != null &&
                        !me.rerere.rikkahub.ui.pages.software.systemReducedMotion()) Modifier.animateContentSize() else Modifier),
                    horizontalAlignment = align,
                    verticalArrangement = Arrangement.spacedBy(ChatBubbleGap),
                ) {
                    content()
                    if (showIdentity && message.role == MessageRole.ASSISTANT && settings.showModelName) {
                        val name = if (assistant?.useAssistantAvatar == true) assistant.name else model?.displayName
                        if (!name.isNullOrBlank()) Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
                if (user && (hasAvatar || translationButton != null)) {
                    Box(Modifier.size(translationRail), contentAlignment = Alignment.TopCenter) { userAvatar() }
                }
            }
            if (translationButton != null) {
                Box(Modifier.align(if (user) Alignment.BottomEnd else Alignment.BottomStart)) { translationButton() }
            }
        }
    } else {
        Column(modifier.fillMaxWidth(), horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (showIdentity) {
                if (user) {
                    userAvatar()
                } else {
                    ChatMessageAssistantAvatar(message.role, loading, model, assistant, onDoubleTap = onTapAssistant)
                }
            }
            content()
            translationButton?.invoke()
        }
    }
}

@Composable
internal fun ChatMessageAssistantAvatar(
    role: MessageRole,
    loading: Boolean,
    model: Model?,
    assistant: Assistant?,
    modifier: Modifier = Modifier,
    onDoubleTap: (() -> Unit)? = null,
    portraitOnly: Boolean = false,
) {
    val settings = LocalSettings.current
    val showIcon = settings.displaySetting.showModelIcon
    val useAssistantAvatar = assistant?.useAssistantAvatar == true
    if (role == MessageRole.ASSISTANT && (model != null || useAssistantAvatar)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier.then(
                if (onDoubleTap != null) {
                    Modifier.combinedClickable(onClick = {}, onDoubleClick = onDoubleTap)
                } else {
                    Modifier
                }
            )
        ) {
            if (useAssistantAvatar) {
                UIAvatar(
                    name = assistant.name,
                    modifier = Modifier.size(28.dp),
                    value = assistant.avatar,
                    loading = loading,
                )
                if (!portraitOnly) {
                    Text(
                        text = assistant.name.ifEmpty { stringResource(R.string.assistant_page_default_assistant) },
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else if (model != null) {
                if (showIcon) {
                    AutoAIIcon(
                        name = model.modelId,
                        modifier = Modifier.size(28.dp),
                        loading = loading
                    )
                }
                if (!portraitOnly) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (settings.displaySetting.showModelName) {
                            Text(
                                text = model.displayName,
                                style = MaterialTheme.typography.labelLargeEmphasized,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
