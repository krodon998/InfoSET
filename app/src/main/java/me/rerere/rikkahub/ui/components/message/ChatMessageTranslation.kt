package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowTurnBackward
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.LanguageCircle
import me.rerere.hugeicons.stroke.Translate
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.ai.TranslationLanguages
import me.rerere.rikkahub.ui.components.ai.translationLanguageName

@Composable
fun LanguageSelectionDialog(
    onLanguageSelected: (Locale) -> Unit,
    onClearTranslation: () -> Unit = {},
    onDismissRequest: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 标题
            Text(
                text = stringResource(R.string.translation_language_selection_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.fillMaxWidth()
            )

            // 语言列表
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(TranslationLanguages) { language ->
                    Card(
                        onClick = {
                            onLanguageSelected(language)
                        },
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier
                                .padding(16.dp)
                                .fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = HugeIcons.LanguageCircle,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = translationLanguageName(language),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }

                item {
                    Card(
                        onClick = {
                            onClearTranslation()
                        },
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier
                                .padding(16.dp)
                                .fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = HugeIcons.Cancel01,
                                contentDescription = null,
                            )
                            Text(
                                text = stringResource(R.string.translation_clear),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

internal class TranslationView(val displayed: String?, val toggle: () -> Unit)

/** One switch per message, not per segment. Stream updates keep the same side visible. */
@Composable
internal fun rememberTranslationView(id: String, translation: String?, pending: String?): TranslationView {
    val available = pending == null && !translation.isNullOrBlank()
    var translated by rememberSaveable(id, available) { mutableStateOf(false) }
    return TranslationView(translation?.takeIf { translated && available }) {
        if (available) translated = !translated
    }
}

@Composable
internal fun TranslationButton(
    translated: Boolean, pending: String?, speaker: MessageRole? = null, onClick: () -> Unit,
) {
    val action = pending ?: if (translated) "查看原文" else "查看译文"
    val colors = MaterialTheme.colorScheme
    val still = systemReducedMotion()
    val paper = speaker != null && LocalSoftwareSurface.current
    val role = speaker ?: MessageRole.ASSISTANT
    val shape = if (paper) chatBubbleShape(role, 13.dp) else RoundedCornerShape(50)
    val target = if (paper) branchBubbleFill(role, LocalSettings.current.displaySetting.bubbleOpacity)
        else if (translated) colors.primary else colors.primaryContainer
    val fill by animateColorAsState(
        targetValue = target,
        animationSpec = if (still) snap() else tween(140),
        label = "translation button",
    )
    val ink = if (paper) colors.onSurface else if (translated) colors.onPrimary else colors.onPrimaryContainer
    val material = if (paper && LocalSettings.current.displaySetting.liquidGlassBubbles)
        Modifier.liquidBubble(shape, fill, role == MessageRole.USER)
    else Modifier.background(fill).border(.75.dp, Brush.verticalGradient(listOf(
        Color.White.copy(alpha = .26f), colors.outlineVariant.copy(alpha = .28f),
        colors.outlineVariant.copy(alpha = .60f))), shape)
    Box(
        Modifier.size(36.dp).testTag("chat.translation.switch")
            .clip(shape).then(material)
            .semantics { contentDescription = action }
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = GlassPress(still, ink), enabled = pending == null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (pending != null) {
            CircularProgressIndicator(Modifier.size(15.dp), color = ink, strokeWidth = 1.5.dp)
        } else {
            Crossfade(
                targetState = translated,
                animationSpec = if (still) snap() else tween(140),
                label = "translation action",
            ) { showOriginal ->
                Icon(
                    imageVector = if (showOriginal) HugeIcons.ArrowTurnBackward else HugeIcons.Translate,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                        .testTag(if (showOriginal) "chat.translation.original" else "chat.translation.translate"),
                    tint = if (paper) ink else if (showOriginal) colors.onPrimary else colors.onPrimaryContainer,
                )
            }
        }
    }
}
