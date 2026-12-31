package me.rerere.rikkahub.data.datastore

import androidx.datastore.preferences.core.mutablePreferencesOf
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.*
import org.junit.Test

class TaskModelProfileTest {
    @Test fun independentProfilesSurvivePreferencesAndRouteTheActualStage() {
        val models = listOf(Model(modelId = "extract"), Model(modelId = "dream"), Model(modelId = "shared"))
        val provider = ProviderSetting.OpenAI(models = models)
        val owner = Assistant(name = "A")
        val other = Assistant(name = "B")
        val base = Settings(assistants = listOf(owner, other), providers = listOf(provider))
        val refs = models.map { ModelCandidateRef(provider.id, it.id) }
        val range = EffortRange(ReasoningLevel.LOW, ReasoningLevel.HIGH)
        val set = base.withTaskModelProfile(null, TaskModelKey.DREAM, TaskModelProfile(
            pool = OperationModelPool(ModelOperation.MEMORY_ORGANIZE, listOf(refs[2])),
            effort = range, maxOutputTokens = 500, contextTokens = 4000))
            .withTaskModelProfile(owner.id, TaskModelKey.ATOM_EXTRACT, TaskModelProfile(
                pool = OperationModelPool(ModelOperation.MEMORY_EXTRACT, listOf(refs[0])), maxOutputTokens = 2000))
            .withTaskModelProfile(owner.id, TaskModelKey.DREAM, TaskModelProfile(
                pool = OperationModelPool(ModelOperation.MEMORY_ORGANIZE, listOf(refs[1])),
                maxOutputTokens = 900, instructions = emptyList()))
        val restored = mutablePreferencesOf().apply { putSettings(set) }.toSettings()
        assertEquals(set, restored)
        val ownerDream = restored.taskModelProfile(owner.id, TaskModelKey.DREAM)!!
        assertEquals(900, ownerDream.maxOutputTokens)
        assertEquals(4000, ownerDream.contextTokens)
        assertEquals(range, ownerDream.effort)
        assertEquals(emptyList<TaskContextInstruction>(), ownerDream.instructions)
        assertEquals(500, restored.taskModelProfile(other.id, TaskModelKey.DREAM)?.maxOutputTokens)
        assertEquals(listOf(refs[1]), restored.routingForTaskProfile(owner.id, ModelOperation.MEMORY_ORGANIZE,
            "做梦", "task").resolveModelCandidates(ModelOperation.MEMORY_ORGANIZE).map { it.ref })
        assertEquals(listOf(refs[2]), restored.routingForTaskProfile(other.id, ModelOperation.MEMORY_ORGANIZE,
            "做梦", "task").resolveModelCandidates(ModelOperation.MEMORY_ORGANIZE).map { it.ref })
        assertEquals(listOf(refs[0]), restored.routingForTaskProfile(owner.id, ModelOperation.MEMORY_EXTRACT,
            null, "atomize/fixture").resolveModelCandidates(ModelOperation.MEMORY_EXTRACT).map { it.ref })
        assertEquals(TaskModelKey.GALAXY_NAME, TaskModelKey.forRequest(ModelOperation.MEMORY_ORGANIZE, taskId = "memory-galaxy-name:fixture"))
        assertEquals(TaskModelKey.SEGMENT_REWRITE, TaskModelKey.forRequest(ModelOperation.MEMORY_ORGANIZE, taskId = "segment:fixture"))
    }

    @Test fun fastDefaultRoutesOnlyExistingDependentTasksForThatAgent() {
        val first = Model(modelId = "legacy fast")
        val second = Model(modelId = "owner fast")
        val third = Model(modelId = "owner title")
        val provider = ProviderSetting.OpenAI(models = listOf(first, second, third))
        val a = Assistant(name = "A")
        val b = Assistant(name = "B")
        val refs = listOf(first, second, third).map { ModelCandidateRef(provider.id, it.id) }
        val range = EffortRange(ReasoningLevel.HIGH, ReasoningLevel.HIGH)
        val settings = Settings(assistants = listOf(a, b), providers = listOf(provider), fastModelId = first.id)
            .withTaskProfilePool(a.id, TaskModelKey.FAST_DEFAULT, listOf(refs[1]))
            .withTaskProfileEffort(a.id, TaskModelKey.FAST_DEFAULT, range)
        fun candidates(s: Settings, owner: Assistant, op: ModelOperation) =
            s.routingForTaskProfile(owner.id, op, null, "task").resolveModelCandidates(op).map { it.ref }
        assertEquals(listOf(refs[1]), candidates(settings, a, ModelOperation.TITLE))
        assertEquals(listOf(refs[1]), candidates(settings, a, ModelOperation.SUGGESTION))
        assertEquals(range, settings.taskModelProfile(a.id, TaskModelKey.TITLE)?.effort)
        assertEquals(listOf(refs[0]), candidates(settings, b, ModelOperation.TITLE))
        assertEquals(listOf(refs[2]), candidates(settings.withTaskProfilePool(a.id, TaskModelKey.TITLE, listOf(refs[2])), a, ModelOperation.TITLE))
        assertNull(settings.taskModelProfile(a.id, TaskModelKey.TRANSLATION))
        val privateSettings = settings.withTaskModelProfile(a.id, TaskModelKey.PRIVATE_VAULT, TaskModelProfile(contextTokens = 5000))
        assertEquals(5000, privateSettings.taskModelProfile(a.id, TaskModelKey.PRIVATE_VAULT)?.contextTokens)
        assertNull(privateSettings.taskModelProfile(b.id, TaskModelKey.PRIVATE_VAULT))
        assertThrows(IllegalArgumentException::class.java) {
            privateSettings.withTaskModelProfile(a.id, TaskModelKey.PRIVATE_VAULT,
                TaskModelProfile(pool = OperationModelPool(ModelOperation.CHAT, listOf(refs[0]))))
        }
    }

    @Test fun selectingDefaultThroughExistingSaveRemovesOnlyTheLocalPool() {
        val owner = Assistant(name = "A")
        val models = listOf(Model(modelId = "first"), Model(modelId = "second"), Model(modelId = "local"))
        val provider = ProviderSetting.OpenAI(models = models)
        val refs = models.map { ModelCandidateRef(provider.id, it.id) }
        val global = Settings(assistants = listOf(owner), providers = listOf(provider))
            .withOrderedPool(ModelOperation.CHAT, refs.take(2), refs.take(2).reversed())
        val configured = global
            .withAssistantPool(owner.id, ModelOperation.CHAT, listOf(refs[2]))
            .withTaskModelProfile(owner.id, TaskModelKey.CHAT, TaskModelProfile(
                pool = OperationModelPool(ModelOperation.CHAT, listOf(refs[2]), priority = listOf(refs[2])),
                maxOutputTokens = 812, effort = EffortRange(ReasoningLevel.LOW, ReasoningLevel.HIGH)))
        val savedDefault = configured.withAssistantPool(owner.id, ModelOperation.CHAT, null)
            .withTaskProfilePool(owner.id, TaskModelKey.CHAT, null)
        assertNull(savedDefault.localTaskModelProfile(owner.id, TaskModelKey.CHAT).pool)
        assertEquals(812, savedDefault.localTaskModelProfile(owner.id, TaskModelKey.CHAT).maxOutputTokens)
        assertEquals(configured.localTaskModelProfile(owner.id, TaskModelKey.CHAT).effort,
            savedDefault.localTaskModelProfile(owner.id, TaskModelKey.CHAT).effort)
        assertEquals(global.modelRoutingPolicy, savedDefault.modelRoutingPolicy)
        val route = savedDefault.routingForTaskProfile(owner.id, ModelOperation.CHAT, TaskModelKey.CHAT.name, "")
        assertEquals(refs.take(2), route.resolveModelCandidates(ModelOperation.CHAT).map { it.ref })
        assertEquals(refs.take(2).reversed(), route.effectiveModelPool(ModelOperation.CHAT)?.priority)
    }

    @Test fun explicitEmptyPoolNeverFallsBackAndSecretaryCannotInheritAireProfiles() {
        val owner = Assistant(name = "A")
        val secretary = Assistant(name = "Worker", isSecretary = true)
        val model = Model(modelId = "chat")
        val provider = ProviderSetting.OpenAI(models = listOf(model))
        val ref = ModelCandidateRef(provider.id, model.id)
        val settings = Settings(assistants = listOf(owner, secretary), providers = listOf(provider))
            .withTaskModelProfile(null, TaskModelKey.CHAT,
                TaskModelProfile(pool = OperationModelPool(ModelOperation.CHAT, listOf(ref))))
        assertNull(settings.taskModelProfile(secretary.id, TaskModelKey.CHAT))
        assertNull(settings.taskModelProfile(secretary.id, TaskModelKey.SECRETARY))
        assertTrue(settings.routingForTaskProfile(secretary.id, ModelOperation.CHAT, null, "secretary:1")
            .resolveModelCandidates(ModelOperation.CHAT).isEmpty())
        val restricted = settings.withTaskModelProfile(owner.id, TaskModelKey.CHAT,
            TaskModelProfile(pool = OperationModelPool(ModelOperation.CHAT, emptyList())))
        assertTrue(restricted.routingForTaskProfile(owner.id, ModelOperation.CHAT, null, "chat")
            .resolveModelCandidates(ModelOperation.CHAT).isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            settings.withTaskModelProfile(secretary.id, TaskModelKey.CHAT, TaskModelProfile(contextTokens = 123))
        }
        assertThrows(IllegalArgumentException::class.java) {
            settings.withTaskModelProfile(owner.id, TaskModelKey.TRANSLATION, TaskModelProfile(
                instructions = listOf(TaskContextInstruction("x", "no", TaskInstructionRole.SYSTEM))))
        }
    }
}
