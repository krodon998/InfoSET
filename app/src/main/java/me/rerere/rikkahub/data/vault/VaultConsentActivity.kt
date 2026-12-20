package me.rerere.rikkahub.data.vault

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import kotlinx.coroutines.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// Only a random rendezvous ID travels through Android's saved task state.
internal class VaultDecision(val secret: String? = null, val index: Int? = null)
private class PendingConsent(val scope: String, val choices: List<String>) {
    val result = CompletableDeferred<VaultDecision>()
}

class VaultConsentActivity : Activity() {
    companion object {
        private val pending = ConcurrentHashMap<String, PendingConsent>()
        internal suspend fun ask(context: Context, scope: String, choices: List<String> = emptyList()) =
            withContext(Dispatchers.Main.immediate) {
                val id = UUID.randomUUID().toString()
                val request = PendingConsent(scope, choices)
                pending[id] = request
                try {
                    context.startActivity(Intent(context, VaultConsentActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("request", id))
                    withTimeoutOrNull(300_000L) { request.result.await() }
                        ?: throw VaultReturnIssue("私库授权已超时，请重新申请。")
                } finally {
                    pending.remove(id)
                    request.result.cancel()
                }
            }
    }

    private var active: PendingConsent? = null
    private var password: EditText? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val request = pending[intent.getStringExtra("request").orEmpty()] ?: return finish()
        active = request
        request.result.invokeOnCompletion { runOnUiThread { if (!isFinishing) finish() } }
        val label = when (request.scope) {
            "read" -> "允许 Aire 读取这一条私密记录？"
            "archive" -> "允许 Aire 追加私密记录？"
            "list" -> "允许 Aire 读取私库目录？"
            "organize" -> "允许 Aire 整理这一条记录的元数据？"
            "delete" -> "允许 Aire 永久删除这一条记录？"
            "pick" -> "选择本次授权的记录"
            else -> return finish()
        }
        val gap = (resources.displayMetrics.density * 20).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap, gap, gap, gap)
            minimumWidth = gap * 15
            if (android.os.Build.VERSION.SDK_INT >= 26)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        layout.addView(TextView(this).apply { text = label; textSize = 18f })
        if (request.scope == "pick") {
            layout.addView(ListView(this).apply {
                adapter = ArrayAdapter(this@VaultConsentActivity, android.R.layout.simple_list_item_1, request.choices)
                setOnItemClickListener { _, _, index, _ -> request.result.complete(VaultDecision(index = index)) }
            })
        } else {
            val field = EditText(this).apply {
                hint = "AIRE access token"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                isSaveEnabled = false
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                setSingleLine(true)
            }
            password = field
            layout.addView(field)
            val buttons = LinearLayout(this)
            fun action(title: String, approve: Boolean) {
                buttons.addView(Button(this).apply {
                    text = title
                    filterTouchesWhenObscured = true
                    setOnClickListener {
                        val value = if (approve) field.text.toString().trim() else null
                        if (approve && value.isNullOrBlank()) field.error = "请输入访问令牌"
                        else {
                            field.text.clear()
                            request.result.complete(VaultDecision(value))
                        }
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            action("拒绝", false)
            action("允许", true)
            layout.addView(buttons)
        }
        setContentView(layout)
    }

    override fun onDestroy() {
        password?.text?.clear()
        active?.result?.complete(VaultDecision())
        super.onDestroy()
    }
}
