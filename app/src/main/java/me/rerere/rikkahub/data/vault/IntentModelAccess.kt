package me.rerere.rikkahub.data.vault

import me.rerere.rikkahub.data.ai.prompts.TaskPrompt

import android.content.Context
import kotlin.uuid.Uuid
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings

/** Device-only grant. It applies to this actor's INT/HOF records, never to diary or other vault tools. */
internal object IntentModelAccess {
    private const val disabled = "off"
    private fun prefs(context: Context) = context.getSharedPreferences("intent-model-v1", Context.MODE_PRIVATE)

    fun choice(context: Context, actor: Uuid) = prefs(context).getString(actor.toString(), null)
    fun set(context: Context, actor: Uuid, pin: String?) {
        // Rotating an approval invalidates a review even when the same destination is picked again.
        val value = pin?.let { Uuid.random().toString() + ":" + it } ?: disabled
        prefs(context).edit().putString(actor.toString(), value).apply()
    }

    fun pin(consent: String?, dedicated: String): String? = when (consent) {
        null -> dedicated.takeIf { it.isNotBlank() }
        disabled -> null
        else -> consent.substringAfter(':', "").takeIf { it.isNotBlank() }
    }

    fun open(
        context: Context, actor: Uuid, chat: Uuid, dispatch: VaultDispatch,
        accountReady: (ProviderSetting.Account) -> Boolean, latest: () -> Settings,
    ): VaultBrain {
        val consent = choice(context, actor)
        val initial = latest()
        val approved = pin(consent, initial.vaultModelPin) ?: throw IntentReviewFailure("PRIVATE_MODEL_REQUIRED")
        fun current(): Settings {
            val s = latest()
            if (s.assistantId != actor || s.assistants.none { it.id == actor } ||
                choice(context, actor) != consent || pin(consent, s.vaultModelPin) != approved)
                throw IntentReviewFailure("PRIVATE_ACCESS_DENIED")
            return s.copy(vaultModelPin = approved)
        }
        val isolated = privateBrain(current(), actor, chat, dispatch, accountReady, ::current)
            ?: throw IntentReviewFailure("PRIVATE_MODEL_CHANGED")
        return object : VaultBrain {
            override val binding = isolated.binding
            override fun instruction(task: TaskPrompt, original: String) = isolated.instruction(task, original)
            override suspend fun run(instruction: String, input: String): String {
                verify()
                val reply = isolated.run(instruction, input)
                verify()
                return reply
            }
            override fun verify() {
                if (privateBrain(current(), actor, chat, dispatch, accountReady, ::current) == null)
                    throw IntentReviewFailure("PRIVATE_MODEL_CHANGED")
            }
        }
    }
}
