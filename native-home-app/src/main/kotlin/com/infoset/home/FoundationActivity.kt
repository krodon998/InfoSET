package com.infoset.home

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Debug-only, offline synthetic proof entry. No existing house data, user credentials,
 * external storage, or background services are opened. Every run gets a fresh directory.
 */
class FoundationActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var run: Button
    private lateinit var status: TextView
    private lateinit var details: TextView
    private lateinit var heading: TextView
    // Debug-only synthetic proof: only fixed phase, exception classes and code locations.
    @Volatile var proofFailureDiagnostic: String? = null
        private set
    @Volatile private var proofPhase = "NOT_STARTED"
    @Volatile private var proofWorker: Thread? = null

    // Synthetic/debug-only evidence: fixed stage names and code locations, never
    // exception messages, filesystem paths, keys, identifiers or record bodies.
    fun proofWatchdog(): String {
        val worker = proofWorker
        val frames = worker?.stackTrace?.take(16)?.joinToString(" <- ") {
            "${it.className}.${it.methodName}:${it.lineNumber}"
        } ?: "no worker"
        return "phase=$proofPhase worker=${worker?.state} stack=$frames"
    }
    private fun markPhase(label:String) {
        proofPhase = label
        android.util.Log.i("NativeHomeProof", label)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = Color.rgb(16, 28, 25)
        val mint = Color.rgb(164, 219, 189)
        val white = Color.rgb(239, 246, 241)
        val muted = Color.rgb(168, 188, 179)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(dark)
        }
        box.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            view.setPadding(dp(24), dp(24) + insets.systemWindowInsetTop, dp(24), dp(24) + insets.systemWindowInsetBottom)
            insets
        }
        val scroll = ScrollView(this).apply {
            setFillViewport(true)
            setBackgroundColor(dark)
            addView(box)
        }
        setContentView(scroll)
        heading = text("新家 · 原生闭环", 30, white, true)
        box.addView(heading, params(dp(0)))
        box.addView(text("独立离线试验 / 合成资料", 15, mint), params(dp(7)))
        box.addView(text("不连接旧家，不访问真实资料，也不需要真实恢复密钥。", 16, muted), params(dp(22)))
        run = Button(this).apply {
            text = "运行原生写入与两次恢复"
            setTextColor(dark)
            textSize = 16f
            isAllCaps = false
            background = GradientDrawable().apply { setColor(mint); cornerRadius = dp(24).toFloat() }
            minHeight = dp(52)
            setOnClickListener { startProof() }
        }
        box.addView(run, params(dp(20)))
        status = text("尚未开始", 20, white, true)
        status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        box.addView(status, params(dp(30)))
        details = text("空白 A → 原生备份 → 干净 B\nB 新增修订 → 再备份 → 干净 C", 16, muted)
        box.addView(details, params(dp(12)))
        box.addView(text("仅基础验证。尚未支持真实搬家、硬件持钥或全量功能恢复。", 14, muted), params(dp(32)))
        // Rotation creates a new entry. Running calculations do not become recoverable background work.
    }

    private fun startProof() {
        if (!run.isEnabled) return
        run.isEnabled = false
        proofFailureDiagnostic = null
        markPhase("QUEUED")
        status.text = "正在验证"
        details.text = "创建独立空白实例…"
        executor.execute {
            proofWorker = Thread.currentThread()
            markPhase("CREATE_PRIVATE_ROOT")
            val runRoot = File(noBackupFilesDir, "synthetic-foundation/" + UUID.randomUUID().toString())
            var passed = false
            var phase = "create-private-root"
            try {
                check(runRoot.mkdirs())
                FoundationJourney.run(runRoot) { label ->
                    phase = label // fixed synthetic progress labels only
                    markPhase(label)
                    runOnUiThread { if (!isFinishing && !isDestroyed) details.text = label }
                }
                passed = true
            } catch (error: Exception) {
                // Expose only class and code location, never message, data, path or keys.
                val failures = generateSequence<Throwable>(error) { it.cause }.take(4).map { cause ->
                    val frames = cause.stackTrace.take(10).joinToString(" <- ") {
                        "${it.className}.${it.methodName}:${it.lineNumber}"
                    }
                    "${cause.javaClass.name} at $frames"
                }.joinToString("; caused by ")
                proofFailureDiagnostic = "$phase: $failures"
            } finally {
                markPhase("CLEANUP")
                // Synthetic proof files are not a future restore fixture. Delete only this freshly created root.
                if (runRoot.exists() && !runRoot.deleteRecursively()) {
                    passed = false
                    if (proofFailureDiagnostic == null) proofFailureDiagnostic = "SYNTHETIC_CLEANUP_FAILED"
                }
                val outcome = passed
                proofWorker = null
                markPhase(if (outcome) "WORKER_COMPLETE" else "WORKER_FAILED")
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        status.text = if (outcome) "验证通过 · 2 次恢复" else "验证失败 · 未确认结果"
                        details.text = if (outcome) {
                            "原生写入 → 原生备份 → 恢复\n第三修订 → 原生再备份 → 恢复\n精确旧批注、密信权限、删证据、模型身份、未知费用均已核对。"
                        } else "未达成全部断言。不报告成功，也不会激活任何真实资料。"
                        run.isEnabled = true
                        markPhase(if (outcome) "UI_PROOF_COMPLETE" else "UI_PROOF_FAILED")
                    } else markPhase("ACTIVITY_DESTROYED_BEFORE_UI_OUTCOME")
                }
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun text(value: String, sp: Int, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = sp.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setLineSpacing(dp(4).toFloat(), 1f)
        }

    private fun params(top: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = top }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
