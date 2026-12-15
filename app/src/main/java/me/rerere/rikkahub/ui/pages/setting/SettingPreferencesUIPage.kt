package me.rerere.rikkahub.ui.pages.setting

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Delete02
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.BackgroundEffectType
import me.rerere.rikkahub.data.datastore.ChatFontFamily
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FileUtils
import me.rerere.rikkahub.ui.components.message.branchBubbleFill
import me.rerere.rikkahub.ui.components.message.chatBubbleShape
import me.rerere.rikkahub.ui.components.message.liquidBubble
import me.rerere.rikkahub.ui.components.message.restingBubbleCorner
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.nav.SingleTitleBar
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel
import me.rerere.rikkahub.ui.components.ui.SetGlassSlider
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.rememberChatFontFamily
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.toast.ToastType
import org.koin.androidx.compose.koinViewModel
import java.io.File
import kotlin.math.roundToInt

@Composable
fun SettingPreferencesUIPage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var displaySetting by remember(settings) { mutableStateOf(settings.displaySetting) }
    fun updateDisplaySetting(setting: DisplaySetting) {
        displaySetting = setting
        vm.updateSettings { it.copy(displaySetting = setting) }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = {
            SingleTitleBar(
                title = {
                    Text(stringResource(R.string.setting_page_preferences_ui))
                },
                navigationIcon = {
                    BackButton()
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor
    ) { contentPadding ->
        FadingColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                CardGroup(title = { Text(stringResource(R.string.setting_chat_appearance)) }) {
                    formItem(
                        headlineContent = { Text(stringResource(R.string.setting_chat_bubble_material)) },
                    ) {
                        ConnectedChoiceButtons(
                            options = listOf(false, true),
                            selected = displaySetting.liquidGlassBubbles,
                            onSelect = { updateDisplaySetting(displaySetting.copy(liquidGlassBubbles = it)) },
                        ) { glass, selected ->
                            ConnectedChoiceLabel(
                                text = stringResource(
                                    if (glass) {
                                        R.string.setting_chat_bubble_glass
                                    } else {
                                        R.string.setting_chat_bubble_plain
                                    }
                                ),
                                selected = selected,
                            )
                        }
                        BubbleMaterialPreview(displaySetting)
                        GlassLabEntry(displaySetting, ::updateDisplaySetting)
                    }
                    switchItem(
                        checked = displaySetting.skyParallax,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(skyParallax = it)) },
                        headlineContent = { Text("星图随手机轻移") },
                        supportingContent = { Text("轻转手机时星空产生景深。触摸、节电或减弱动效时暂停。") },
                    )
                    switchItem(
                        checked = displaySetting.showAssistantBubble,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(showAssistantBubble = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_assistant_bubble_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_assistant_bubble_title)
                            )
                        },
                    )
                    formItem(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_bubble_opacity_title)) },
                        trailingContent = { CardGroupValue("${(displaySetting.bubbleOpacity * 100).roundToInt()}%") },
                    ) {
                        SetGlassSlider(
                            value = displaySetting.bubbleOpacity,
                            onValueChange = {
                                updateDisplaySetting(displaySetting.copy(bubbleOpacity = it))
                            },
                            valueRange = 0.1f..1.0f,
                            steps = 8,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item {
                CardGroup(title = { Text(stringResource(R.string.setting_chat_reply_rhythm)) }) {
                    val mode = displaySetting.assistantMessageBreakMode
                    formItem(
                        headlineContent = { Text(stringResource(R.string.setting_reply_bubbles_title)) },
                        supportingContent = {
                            val hint = when (mode) {
                                AssistantMessageBreakMode.OFF -> R.string.setting_reply_bubbles_off_hint
                                AssistantMessageBreakMode.FRONTEND_AUTO -> R.string.setting_reply_bubbles_auto_hint
                                AssistantMessageBreakMode.MODEL_AUTHORED -> R.string.setting_reply_bubbles_aire_hint
                            }
                            Text(stringResource(hint))
                        },
                    ) {
                        ConnectedChoiceButtons(
                            options = AssistantMessageBreakMode.entries,
                            selected = mode,
                            onSelect = { updateDisplaySetting(displaySetting.copy(assistantMessageBreakMode = it)) },
                        ) { option, _ ->
                            val label = when (option) {
                                AssistantMessageBreakMode.OFF -> R.string.setting_reply_bubbles_off
                                AssistantMessageBreakMode.FRONTEND_AUTO -> R.string.setting_reply_bubbles_auto
                                AssistantMessageBreakMode.MODEL_AUTHORED -> R.string.setting_reply_bubbles_aire
                            }
                            Text(
                                text = stringResource(label),
                                textAlign = TextAlign.Center,
                                autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 14.sp),
                            )
                        }
                    }
                    if (mode == AssistantMessageBreakMode.MODEL_AUTHORED) {
                        formItem(
                            headlineContent = {
                                Text(
                                    stringResource(R.string.setting_display_page_message_break_limit)
                                )
                            },
                            trailingContent = { CardGroupValue(displaySetting.messageBreakMaxSegments.toString()) },
                        ) {
                            SetGlassSlider(
                                value = displaySetting.messageBreakMaxSegments.toFloat(),
                                onValueChange = {
                                    updateDisplaySetting(displaySetting.copy(messageBreakMaxSegments = it.roundToInt()))
                                },
                                valueRange = 1f..5f,
                                steps = 3,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            item {
                CardGroup(title = { Text(stringResource(R.string.setting_chat_controls)) }) {
                    switchItem(
                        checked = displaySetting.enableBlurEffect,
                        onCheckedChange = {
                            updateDisplaySetting(displaySetting.copy(
                                enableBlurEffect = it,
                                glassLab = displaySetting.glassLab.copy(matchComposer = false)
                            ))
                        },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_background_effect_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_background_effect_title)
                            )
                        },
                    )
                    if (displaySetting.enableBlurEffect) {
                        formItem(
                            headlineContent = {
                                Text(
                                    stringResource(R.string.setting_display_page_background_effect_type)
                                )
                            },
                        ) {
                            ConnectedChoiceButtons(
                                options = BackgroundEffectType.entries,
                                selected = displaySetting.backgroundEffectType,
                                onSelect = {
                                    updateDisplaySetting(displaySetting.copy(
                                        backgroundEffectType = it,
                                        glassLab = displaySetting.glassLab.copy(matchComposer = false)
                                    ))
                                },
                            ) { type, selected ->
                                ConnectedChoiceLabel(
                                    text = when (type) {
                                        BackgroundEffectType.BLUR -> stringResource(
                                            R.string.setting_display_page_background_effect_blur
                                        )
                                        BackgroundEffectType.GLASS -> stringResource(
                                            R.string.setting_display_page_background_effect_glass
                                        )
                                    },
                                    selected = selected,
                                )
                            }
                        }
                    }
                }
            }

            item {
                CardGroup(title = { Text(stringResource(R.string.setting_page_message_display_settings)) }) {
                    switchItem(
                        checked = displaySetting.showUserAvatar,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(showUserAvatar = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_user_avatar_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_user_avatar_title)
                            )
                        },
                    )
                    switchItem(
                        checked = displaySetting.showModelIcon,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(showModelIcon = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_chat_list_model_icon_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_chat_list_model_icon_title)
                            )
                        },
                    )
                    switchItem(
                        checked = displaySetting.showModelName,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(showModelName = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_model_name_desc)
                            )
                        },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_show_model_name_title)) },
                    )
                    switchItem(
                        checked = displaySetting.showDateTimeInMessage,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(showDateTimeInMessage = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_datetime_in_message_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_datetime_in_message_title)
                            )
                        },
                    )
                    switchItem(
                        checked = displaySetting.showTokenUsage,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(showTokenUsage = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_token_usage_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_token_usage_title)
                            )
                        },
                    )
                }
            }

            item {
                CardGroup(title = { Text(stringResource(R.string.setting_chat_reasoning)) }) {
                    switchItem(
                        checked = displaySetting.hideThinkingProcess,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(hideThinkingProcess = it)) },
                        supportingContent = { Text(stringResource(R.string.interface_hide_reasoning_desc)) },
                        headlineContent = { Text(stringResource(R.string.interface_hide_reasoning)) },
                    )
                    switchItem(
                        checked = !displaySetting.showThinkingContent,
                        enabled = !displaySetting.hideThinkingProcess,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(showThinkingContent = !it)) },
                        supportingContent = { Text(stringResource(R.string.interface_omit_reasoning_desc)) },
                        headlineContent = { Text(stringResource(R.string.interface_omit_reasoning)) },
                    )
                    switchItem(
                        checked = displaySetting.autoCloseThinking,
                        enabled = !displaySetting.hideThinkingProcess,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(autoCloseThinking = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_auto_collapse_thinking_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_auto_collapse_thinking_title)
                            )
                        },
                    )
                }
            }

            item {
                CardGroup(title = { Text(stringResource(R.string.setting_chat_reading)) }) {
                    switchItem(
                        checked = displaySetting.enableLatexRendering,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(enableLatexRendering = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_enable_latex_rendering_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_enable_latex_rendering_title)
                            )
                        },
                    )
                    switchItem(
                        checked = displaySetting.enableQuoteHighlight,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(enableQuoteHighlight = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_enable_quote_highlight_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_enable_quote_highlight_title)
                            )
                        },
                    )
                }
            }

            item {
                CardGroup(
                    title = { Text(stringResource(R.string.setting_page_code_display_settings)) },
                ) {
                    switchItem(
                        checked = displaySetting.codeBlockAutoWrap,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(codeBlockAutoWrap = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_code_block_auto_wrap_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_code_block_auto_wrap_title)
                            )
                        },
                    )
                    switchItem(
                        checked = displaySetting.codeBlockAutoCollapse,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(codeBlockAutoCollapse = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_code_block_auto_collapse_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_code_block_auto_collapse_title)
                            )
                        },
                    )
                    switchItem(
                        checked = displaySetting.showLineNumbers,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(showLineNumbers = it)) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_line_numbers_desc)
                            )
                        },
                        headlineContent = {
                            Text(
                                stringResource(R.string.setting_display_page_show_line_numbers_title)
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BubbleMaterialPreview(display: DisplaySetting) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .background(
                Brush.linearGradient(listOf(colors.surface, colors.primary.copy(alpha = .15f), colors.surface)),
                RoundedCornerShape(18.dp),
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (role in listOf(MessageRole.USER, MessageRole.ASSISTANT)) {
            val user = role == MessageRole.USER
            val shape = chatBubbleShape(role, restingBubbleCorner())
            val fill = branchBubbleFill(role, display.bubbleOpacity)
            val body = when {
                !user && !display.showAssistantBubble -> Modifier
                display.liquidGlassBubbles -> Modifier.liquidBubble(shape, fill, user)
                else -> Modifier.background(fill)
            }
            Column(
                Modifier
                    .align(if (user) Alignment.End else Alignment.Start)
                    .widthIn(max = if (user) 162.dp else 208.dp)
                    .clip(shape)
                    .then(body)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (!user) {
                    Text(
                        stringResource(R.string.setting_chat_sample_question),
                        modifier = Modifier
                            .background(colors.primary.copy(alpha = .08f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    stringResource(
                        if (user) R.string.setting_chat_sample_question else R.string.setting_chat_sample_answer
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                )
            }
        }
    }
}

private val CustomFontMimeTypesUI = arrayOf(
    "font/*",
    "application/x-font-ttf",
    "application/x-font-otf",
    "application/vnd.ms-opentype",
    "application/octet-stream",
    "*/*",
)

private val CustomFontExtensionsUI = setOf("ttf", "otf", "ttc")

private data class ImportedChatFontUI(
    val relativePath: String,
    val displayName: String,
)

@Composable
private fun ChatFontFamily.labelUI(): String = when (this) {
    ChatFontFamily.DEFAULT -> stringResource(R.string.setting_display_page_chat_font_family_default)
    ChatFontFamily.SERIF -> stringResource(R.string.setting_display_page_chat_font_family_serif)
    ChatFontFamily.MONOSPACE -> stringResource(R.string.setting_display_page_chat_font_family_monospace)
    ChatFontFamily.CUSTOM -> stringResource(R.string.setting_display_page_chat_font_family_custom)
}

private fun ChatFontFamily.toFontFamilyUI(customFontFamily: FontFamily): FontFamily = when (this) {
    ChatFontFamily.DEFAULT -> FontFamily.Default
    ChatFontFamily.SERIF -> FontFamily.Serif
    ChatFontFamily.MONOSPACE -> FontFamily.Monospace
    ChatFontFamily.CUSTOM -> customFontFamily
}

private fun importCustomChatFontInternal(context: Context, uri: Uri): ImportedChatFontUI {
    val displayName = FileUtils.getFileNameFromUri(context, uri)?.takeIf { it.isNotBlank() } ?: "custom_font"
    val extension = displayName.substringAfterLast('.', "")
        .lowercase()
        .takeIf { it in CustomFontExtensionsUI }
        ?: "ttf"
    val fontDir = File(context.filesDir, FileFolders.FONTS).apply { mkdirs() }
    val targetFile = File(fontDir, "chat_font.${System.currentTimeMillis()}.$extension")
    val tempFile = File(fontDir, "chat_font_import.tmp")

    try {
        tempFile.delete()
        context.contentResolver.openInputStream(uri)?.use { input ->
            tempFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: error("Unable to open selected font")

        runCatching {
            Typeface.createFromFile(tempFile)
        }.onFailure { error ->
            throw IllegalArgumentException(error.message ?: "Invalid font file", error)
        }

        replaceCustomChatFontInternal(fontDir, tempFile, targetFile)
    } catch (error: Throwable) {
        tempFile.delete()
        throw error
    }

    val relativePath = FileUtils.getRelativePathInFilesDir(context.filesDir, targetFile)
        ?: "${FileFolders.FONTS}/${targetFile.name}"
    return ImportedChatFontUI(relativePath = relativePath, displayName = displayName)
}

private fun replaceCustomChatFontInternal(fontDir: File, tempFile: File, targetFile: File) {
    val existingFiles = fontDir.listFiles { file ->
        file.isFile && file.name.startsWith("chat_font.") && file != tempFile
    }?.toList().orEmpty()
    val backups = existingFiles.map { file ->
        file to File(fontDir, "previous_${file.name}").also { it.delete() }
    }

    try {
        backups.forEach { (file, backup) ->
            check(file.renameTo(backup)) { "Unable to prepare existing font for replacement" }
        }
        check(tempFile.renameTo(targetFile)) { "Unable to save selected font" }
        backups.forEach { (_, backup) -> backup.delete() }
    } catch (error: Throwable) {
        tempFile.delete()
        backups.forEach { (file, backup) ->
            if (!file.exists() && backup.exists()) {
                backup.renameTo(file)
            }
        }
        throw error
    }
}

private fun deleteCustomChatFontInternal(context: Context, relativePath: String) {
    val filesDir = runCatching { context.filesDir.canonicalFile }.getOrNull() ?: return
    val fontFile = runCatching { File(filesDir, relativePath).canonicalFile }.getOrNull() ?: return
    if (fontFile.path.startsWith("${filesDir.path}${File.separator}")) {
        fontFile.delete()
    }
}
