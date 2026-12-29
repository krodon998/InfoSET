package me.rerere.rikkahub.ui.components.ai

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.chatPickerCandidates
import me.rerere.rikkahub.data.datastore.chatPickerRef
import me.rerere.rikkahub.data.datastore.withAssistantPool
import me.rerere.rikkahub.data.datastore.withOperationModelPool
import me.rerere.rikkahub.data.datastore.withTaskProfilePool
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.getAssistantOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatModelSelectionTest {
    private val old = Model(modelId = "old")
    private val choices = List(6) { Model(modelId = if (it < 3) "same-model" else "model-$it") }
    private val providers = choices.mapIndexed { i, model ->
        ProviderSetting.ChatGPT(name = "provider-$i", models = if (i == 0) listOf(old, model) else listOf(model))
    }
    private val refs = choices.mapIndexed { i, model -> ModelCandidateRef(providers[i].id, model.id) }
    private val oldRef = ModelCandidateRef(providers.first().id, old.id)
    private val owner = Assistant(name = "Owner", chatModelId = old.id)
    private val other = Assistant(name = "Other")
    private val base = Settings(
        assistantId = other.id, assistants = listOf(owner, other), providers = providers, chatModelId = old.id,
    ).withOperationModelPool(ModelOperation.CHAT, listOf(oldRef))

    @Test fun sixLocalChoicesReplaceGlobalListForTheConversationOwner() {
        val settings = base.withAssistantPool(owner.id, ModelOperation.CHAT, refs)
            .withTaskProfilePool(owner.id, TaskModelKey.CHAT, refs)
        val chat = Conversation(assistantId = owner.id, messageNodes = emptyList())
        val allowed = settings.chatPickerCandidates(settings.getAssistantOf(chat).id)
        val sheet = ModelListState(old.id, providers, ModelType.CHAT, allowed)
        assertEquals(refs, allowed.toList())
        assertEquals(choices, sheet.filteredProviders.flatMap { it.models })
        assertEquals(setOf(oldRef), settings.chatPickerCandidates(other.id))
        assertFalse(oldRef in allowed)
        choices.forEachIndexed { i, model -> assertEquals(refs[i], settings.chatPickerRef(model)) }
        val favorites = listOf(old.id, choices[4].id, choices[0].id)
        assertEquals(listOf(choices[4], choices[0]), visibleModelFavorites(sheet.filteredProviders, favorites).map { it.first })
    }

    @Test fun openSheetAndTapValidationFollowProfileChangesAndReset() {
        val configured = base.withTaskProfilePool(owner.id, TaskModelKey.CHAT, refs)
        val sheet = ModelListState(old.id, providers, ModelType.CHAT, configured.chatPickerCandidates(owner.id))
        sheet.open()
        val empty = configured.withTaskProfilePool(owner.id, TaskModelKey.CHAT, emptyList())
        val now = empty.chatPickerCandidates(owner.id)
        sheet.update(old.id, providers, ModelType.CHAT, now)
        assertTrue(sheet.visible)
        assertTrue(sheet.filteredProviders.isEmpty())
        assertTrue(visibleModelFavorites(sheet.filteredProviders, listOf(old.id)).isEmpty())
        assertFalse(refs.first() in now)
        val reset = empty.withTaskProfilePool(owner.id, TaskModelKey.CHAT, null)
        assertEquals(setOf(oldRef), reset.chatPickerCandidates(owner.id))
    }

    @Test fun disabledDeletedAndWrongTypeStayUnavailableWithoutGlobalFallback() {
        val changed = providers[1].copy(models = listOf(choices[1].copy(type = ModelType.EMBEDDING)))
        val settings = base.withTaskProfilePool(owner.id, TaskModelKey.CHAT, refs)
            .copy(providers = listOf(providers.first().copy(enabled = false), changed))
        assertTrue(settings.chatPickerCandidates(owner.id).isEmpty())
    }

    @Test fun secretaryAndInheritedProfilesStaySeparate() {
        val secretary = Assistant(name = "Secretary", isSecretary = true)
        val settings = base.copy(assistants = base.assistants + secretary)
            .withTaskProfilePool(null, TaskModelKey.CHAT, refs)
            .withTaskProfilePool(secretary.id, TaskModelKey.SECRETARY, listOf(refs.last()))
        assertEquals(refs.toSet(), settings.chatPickerCandidates(owner.id))
        assertEquals(setOf(refs.last()), settings.chatPickerCandidates(secretary.id))
        val disabled = settings.copy(assistants = settings.assistants.map {
            if (it.id == secretary.id) it.copy(secretaryEnabled = false) else it
        })
        assertTrue(disabled.chatPickerCandidates(secretary.id).isEmpty())
    }
}
