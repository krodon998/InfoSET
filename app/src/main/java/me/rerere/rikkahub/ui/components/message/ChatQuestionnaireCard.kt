package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.InfoSetQuestionnaire
import me.rerere.ai.ui.InfoSetQuestionnaireAnswer
import me.rerere.ai.ui.InfoSetQuestionnaireType
import me.rerere.ai.ui.createInfoSetQuestionnaireAnswer
import me.rerere.ai.ui.reviseInfoSetQuestionnaire
import me.rerere.rikkahub.R
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * ChatPage supplies this bridge once for the visible conversation. Keeping the bridge outside
 * the card lets the questionnaire UI stay independent from ChatVM while still restoring answers
 * already persisted as structured notice messages.
 */
@Stable
class ChatQuestionnaireHandler(
    val answerFor: (questionnaireId: String) -> InfoSetQuestionnaireAnswer?,
    val onSubmit: (
        questionnaire: InfoSetQuestionnaire,
        answer: InfoSetQuestionnaireAnswer,
    ) -> Unit,
    val promptFor: (questionnaireId: String) -> InfoSetQuestionnaire? = { null },
    val onCommitDraft: ((InfoSetQuestionnaire) -> Unit)? = null,
)

val LocalChatQuestionnaireHandler = staticCompositionLocalOf<ChatQuestionnaireHandler?> { null }

internal data class QuestionnaireDraft(
    val selectedOptionIds: List<String> = emptyList(),
    val rankedOptionIds: List<String> = emptyList(),
    val sliderValue: Double? = null,
    val freeText: String = "",
)

internal fun QuestionnaireDraft.createAnswerOrNull(
    questionnaire: InfoSetQuestionnaire,
    respondentLabel: String = questionnaire.recipientLabel,
    respondentId: String? = questionnaire.recipientId,
): InfoSetQuestionnaireAnswer? = runCatching {
    createInfoSetQuestionnaireAnswer(
        questionnaire = questionnaire,
        respondentLabel = respondentLabel,
        respondentId = respondentId,
        selectedOptionIds = selectedOptionIds,
        rankedOptionIds = rankedOptionIds,
        sliderValue = sliderValue,
        freeText = freeText,
    )
}.getOrNull()

internal fun InfoSetQuestionnaireAnswer.displaySummary(): String {
    fun labels(ids: List<String>): String =
        ids.joinToString(" · ") { optionLabelsSnapshot[it] ?: it }
    val submittedSliderValue = sliderValue

    return when {
        rankedOptionIds.isNotEmpty() -> rankedOptionIds.mapIndexed { index, id ->
            "${index + 1}. ${optionLabelsSnapshot[id] ?: id}"
        }.joinToString("\n")

        selectedOptionIds.isNotEmpty() && !freeText.isNullOrBlank() ->
            labels(selectedOptionIds) + "\n自定义：" + freeText

        selectedOptionIds.isNotEmpty() -> labels(selectedOptionIds)
        submittedSliderValue != null -> submittedSliderValue.formatQuestionnaireNumber()
        !freeText.isNullOrBlank() -> freeText.orEmpty()
        else -> "—"
    }
}

@Composable
fun ChatQuestionnaireDraftCard(
    questionnaire: InfoSetQuestionnaire,
    modifier: Modifier = Modifier,
) {
    val handler = LocalChatQuestionnaireHandler.current
    val alreadyCommitted = handler?.promptFor?.invoke(questionnaire.id) != null
    var commitRequested by remember(questionnaire.id) { mutableStateOf(false) }
    val locked = alreadyCommitted || commitRequested
    var question by rememberSaveable(questionnaire.id) { mutableStateOf(questionnaire.question) }
    var optionLabels by rememberSaveable(questionnaire.id) {
        mutableStateOf(questionnaire.options.map { it.label })
    }
    val revised = remember(questionnaire, question, optionLabels) {
        runCatching {
            reviseInfoSetQuestionnaire(
                questionnaire = questionnaire,
                question = question,
                optionLabels = optionLabels,
            )
        }.getOrNull()
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = questionnaire.issuerLabel + " · 问卷草稿",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.72f),
            )
            OutlinedTextField(
                value = question,
                onValueChange = { question = it },
                enabled = !locked,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("题目") },
                minLines = 2,
            )
            if (
                questionnaire.type == InfoSetQuestionnaireType.SINGLE ||
                questionnaire.type == InfoSetQuestionnaireType.MULTI ||
                questionnaire.type == InfoSetQuestionnaireType.RANKING
            ) {
                optionLabels.forEachIndexed { index, label ->
                    OutlinedTextField(
                        value = label,
                        onValueChange = { next ->
                            optionLabels = optionLabels.toMutableList().also { it[index] = next }
                        },
                        enabled = !locked,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("选项 " + (index + 1)) },
                        singleLine = true,
                    )
                }
            } else if (questionnaire.type == InfoSetQuestionnaireType.SLIDER) {
                Text(
                    "滑杆 · " + questionnaire.sliderMin + "–" + questionnaire.sliderMax +
                        " · 步长 " + questionnaire.sliderStep,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text("自由填写", style = MaterialTheme.typography.bodySmall)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (locked) {
                    Text("已正式发送", style = MaterialTheme.typography.labelMedium)
                } else {
                    Button(
                        enabled = handler?.onCommitDraft != null && revised != null,
                        onClick = {
                            revised?.let { value ->
                                commitRequested = true
                                handler?.onCommitDraft?.invoke(value)
                            }
                        },
                    ) {
                        Text("正式发送")
                    }
                }
            }
        }
    }
}

@Composable
fun ChatQuestionnaireCard(
    questionnaire: InfoSetQuestionnaire,
    modifier: Modifier = Modifier,
) {
    val handler = LocalChatQuestionnaireHandler.current
    var locallySubmitted by remember(questionnaire.id) {
        mutableStateOf(handler?.answerFor?.invoke(questionnaire.id))
    }
    val submittedAnswer = locallySubmitted

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "${questionnaire.issuerLabel} · 问卷",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f),
            )
            Text(
                text = questionnaire.question,
                style = MaterialTheme.typography.titleMedium,
            )

            if (submittedAnswer != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.14f))
                QuestionnaireAnswerContent(answer = submittedAnswer)
            } else {
                QuestionnaireAnswerEditor(
                    questionnaire = questionnaire,
                    submissionEnabled = handler != null,
                    onSubmit = { answer ->
                        handler?.onSubmit?.invoke(questionnaire, answer)
                        locallySubmitted = answer
                    },
                )
            }
        }
    }
}

@Composable
fun ChatQuestionnaireAnswerCard(
    answer: InfoSetQuestionnaireAnswer,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${answer.respondentLabel} · 已作答",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(answer.questionSnapshot, style = MaterialTheme.typography.titleSmall)
            QuestionnaireAnswerContent(answer = answer)
        }
    }
}

@Composable
private fun QuestionnaireAnswerContent(answer: InfoSetQuestionnaireAnswer) {
    Text(
        text = answer.displaySummary(),
        style = MaterialTheme.typography.bodyLarge,
    )
    Text(
        text = "回答已提交",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun QuestionnaireAnswerEditor(
    questionnaire: InfoSetQuestionnaire,
    submissionEnabled: Boolean,
    onSubmit: (InfoSetQuestionnaireAnswer) -> Unit,
) {
    var selectedOptionIds by rememberSaveable(questionnaire.id) { mutableStateOf(emptyList<String>()) }
    var rankedOptionIds by rememberSaveable(questionnaire.id) {
        mutableStateOf(questionnaire.options.map { it.id })
    }
    var freeText by rememberSaveable(questionnaire.id) { mutableStateOf("") }
    val sliderMin = questionnaire.sliderMin ?: 0.0
    val sliderMax = questionnaire.sliderMax ?: 1.0
    val sliderStep = questionnaire.sliderStep ?: 1.0
    var sliderValue by rememberSaveable(questionnaire.id) { mutableStateOf(sliderMin) }

    when (questionnaire.type) {
        InfoSetQuestionnaireType.SINGLE -> {
            questionnaire.options.forEach { option ->
                val selected = option.id in selectedOptionIds
                QuestionnaireSingleOption(
                    label = option.label,
                    selected = selected,
                    onClick = {
                        selectedOptionIds = listOf(option.id)
                        freeText = ""
                    },
                )
            }
            if (questionnaire.allowOwnAnswer) {
                OutlinedTextField(
                    value = freeText,
                    onValueChange = {
                        freeText = it
                        if (it.isNotBlank()) selectedOptionIds = emptyList()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("自己的答案") },
                    minLines = 2,
                )
            }
        }

        InfoSetQuestionnaireType.MULTI -> {
            questionnaire.options.forEach { option ->
                val selected = option.id in selectedOptionIds
                QuestionnaireMultiOption(
                    label = option.label,
                    selected = selected,
                    onClick = {
                        selectedOptionIds = if (selected) {
                            selectedOptionIds - option.id
                        } else {
                            selectedOptionIds + option.id
                        }
                    },
                )
            }
            if (questionnaire.allowOwnAnswer) {
                OutlinedTextField(
                    value = freeText,
                    onValueChange = { freeText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("补充自己的答案") },
                    minLines = 2,
                )
            }
        }

        InfoSetQuestionnaireType.RANKING -> {
            rankedOptionIds.forEachIndexed { index, optionId ->
                val label = questionnaire.options.firstOrNull { it.id == optionId }?.label ?: optionId
                RankingOption(
                    position = index + 1,
                    label = label,
                    canMoveUp = index > 0,
                    canMoveDown = index < rankedOptionIds.lastIndex,
                    onMoveUp = { rankedOptionIds = rankedOptionIds.move(index, index - 1) },
                    onMoveDown = { rankedOptionIds = rankedOptionIds.move(index, index + 1) },
                )
            }
        }

        InfoSetQuestionnaireType.SLIDER -> {
            Text(
                text = sliderValue.formatQuestionnaireNumber(),
                style = MaterialTheme.typography.headlineSmall,
            )
            Slider(
                value = sliderValue.toFloat(),
                onValueChange = { rawValue ->
                    sliderValue = rawValue.toDouble().snapToStep(sliderMin, sliderMax, sliderStep)
                },
                valueRange = sliderMin.toFloat()..sliderMax.toFloat(),
                steps = (((sliderMax - sliderMin) / sliderStep).roundToInt() - 1).coerceAtLeast(0),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(sliderMin.formatQuestionnaireNumber(), style = MaterialTheme.typography.labelSmall)
                Text(sliderMax.formatQuestionnaireNumber(), style = MaterialTheme.typography.labelSmall)
            }
        }

        InfoSetQuestionnaireType.FREE_TEXT -> {
            OutlinedTextField(
                value = freeText,
                onValueChange = { freeText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("填写回答") },
                minLines = 3,
            )
        }
    }

    val draft = QuestionnaireDraft(
        selectedOptionIds = selectedOptionIds,
        rankedOptionIds = rankedOptionIds,
        sliderValue = sliderValue,
        freeText = freeText,
    )
    val answer = draft.createAnswerOrNull(questionnaire)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Button(
            onClick = { answer?.let(onSubmit) },
            enabled = submissionEnabled && answer != null,
        ) {
            Text(stringResource(R.string.confirm))
        }
    }
}

@Composable
private fun QuestionnaireSingleOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun QuestionnaireMultiOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Checkbox, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = selected, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun RankingOption(
    position: Int,
    label: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("$position", style = MaterialTheme.typography.titleMedium)
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
        )
        TextButton(
            onClick = onMoveUp,
            enabled = canMoveUp,
            modifier = Modifier.widthIn(min = 40.dp),
        ) {
            Text("上移")
        }
        TextButton(
            onClick = onMoveDown,
            enabled = canMoveDown,
            modifier = Modifier.widthIn(min = 40.dp),
        ) {
            Text("下移")
        }
    }
}

private fun List<String>.move(from: Int, to: Int): List<String> =
    toMutableList().apply { add(to, removeAt(from)) }

private fun Double.snapToStep(min: Double, max: Double, step: Double): Double {
    val snapped = min + round((this - min) / step) * step
    return snapped.coerceIn(min, max)
}

private fun Double.formatQuestionnaireNumber(): String =
    if (this == round(this)) roundToInt().toString() else toString().trimEnd('0').trimEnd('.')
