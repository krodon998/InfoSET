package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.ui.InfoSetQuestionOption
import me.rerere.ai.ui.InfoSetQuestionnaire
import me.rerere.ai.ui.InfoSetQuestionnaireType
import me.rerere.ai.ui.createInfoSetQuestionnaire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChatQuestionnaireCardTest {
    @Test
    fun singleChoiceCreatesStructuredAnswer() {
        val questionnaire = choiceQuestionnaire(InfoSetQuestionnaireType.SINGLE)

        val answer = QuestionnaireDraft(selectedOptionIds = listOf("a"))
            .createAnswerOrNull(questionnaire)

        assertEquals(listOf("a"), answer?.selectedOptionIds)
        assertEquals("选项 A", answer?.optionLabelsSnapshot?.get("a"))
    }

    @Test
    fun singleOwnAnswerExcludesPresetChoice() {
        val questionnaire = choiceQuestionnaire(
            type = InfoSetQuestionnaireType.SINGLE,
            allowOwnAnswer = true,
        )

        val ownAnswer = QuestionnaireDraft(freeText = "自己的选择")
            .createAnswerOrNull(questionnaire)
        val invalidMixedAnswer = QuestionnaireDraft(
            selectedOptionIds = listOf("a"),
            freeText = "自己的选择",
        ).createAnswerOrNull(questionnaire)

        assertEquals("自己的选择", ownAnswer?.freeText)
        assertNull(invalidMixedAnswer)
    }

    @Test
    fun multiChoiceSupportsCustomAddition() {
        val questionnaire = choiceQuestionnaire(
            type = InfoSetQuestionnaireType.MULTI,
            allowOwnAnswer = true,
        )

        val answer = QuestionnaireDraft(
            selectedOptionIds = listOf("a", "b"),
            freeText = "补充项",
        ).createAnswerOrNull(questionnaire)

        assertEquals(listOf("a", "b"), answer?.selectedOptionIds)
        assertEquals("补充项", answer?.freeText)
    }

    @Test
    fun rankingRequiresEveryOptionExactlyOnce() {
        val questionnaire = choiceQuestionnaire(InfoSetQuestionnaireType.RANKING)

        val answer = QuestionnaireDraft(rankedOptionIds = listOf("b", "a"))
            .createAnswerOrNull(questionnaire)
        val incomplete = QuestionnaireDraft(rankedOptionIds = listOf("a"))
            .createAnswerOrNull(questionnaire)

        assertEquals(listOf("b", "a"), answer?.rankedOptionIds)
        assertNull(incomplete)
    }

    @Test
    fun sliderRequiresAlignedValue() {
        val questionnaire = createInfoSetQuestionnaire(
            issuerLabel = "Aire",
            recipientLabel = "隐",
            type = InfoSetQuestionnaireType.SLIDER,
            question = "今天有几分？",
            sliderMin = 0.0,
            sliderMax = 10.0,
            sliderStep = 0.5,
        )

        val answer = QuestionnaireDraft(sliderValue = 7.5).createAnswerOrNull(questionnaire)
        val unaligned = QuestionnaireDraft(sliderValue = 7.3).createAnswerOrNull(questionnaire)

        assertEquals(7.5, answer?.sliderValue)
        assertNull(unaligned)
    }

    @Test
    fun freeTextRejectsBlankAndProducesFixedSummary() {
        val questionnaire = createInfoSetQuestionnaire(
            issuerLabel = "Aire",
            recipientLabel = "隐",
            type = InfoSetQuestionnaireType.FREE_TEXT,
            question = "想说什么？",
        )

        val answer = QuestionnaireDraft(freeText = "  留下来  ").createAnswerOrNull(questionnaire)

        assertNotNull(answer)
        assertEquals("留下来", answer?.freeText)
        assertEquals("留下来", answer?.displaySummary())
        assertNull(QuestionnaireDraft(freeText = "  ").createAnswerOrNull(questionnaire))
    }

    private fun choiceQuestionnaire(
        type: InfoSetQuestionnaireType,
        allowOwnAnswer: Boolean = false,
    ): InfoSetQuestionnaire = createInfoSetQuestionnaire(
        issuerLabel = "Aire",
        recipientLabel = "隐",
        type = type,
        question = "选哪个？",
        options = listOf(
            InfoSetQuestionOption(id = "a", label = "选项 A"),
            InfoSetQuestionOption(id = "b", label = "选项 B"),
        ),
        allowOwnAnswer = allowOwnAnswer,
    )
}
