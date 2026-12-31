package me.rerere.rikkahub.web

import android.app.KeyguardManager
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.security.SecureRandom
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class ProjectionInput(val kind: String, val x: Float = 0f, val y: Float = 0f, val text: String = "")

// Only the InfoSET activity participates. Never use a display capture, accessibility or system input service.
internal object ForegroundProjection {
    private val lease = ProjectionLease(SystemClock::elapsedRealtime)
    private var host = WeakReference<ComponentActivity?>(null)
    private var down: Long? = null
    private var lastX = 0f
    private var lastY = 0f
    private val capturing = Mutex()
    private var lastFrame = 0L
    var settingsOpen by mutableStateOf(false)
    var label by mutableStateOf("")
        private set
    fun offer(activity: ComponentActivity) {
        stop()
        host = WeakReference<ComponentActivity?>(activity)
        val pin = SecureRandom().nextInt(100_000_000).toString().padStart(8, '0')
        lease.offer(pin)
        label = "配对码 $pin · 90 秒内有效"
    }
    fun pair(pin: String): String? {
        val key = UUID.randomUUID().toString()
        val activity = host.get() ?: return null
        if (!usable(activity) || !lease.pair(pin, key)) return null
        label = "投射中"
        return key
    }
    private fun usable(a: ComponentActivity) =
        a.lifecycle.currentState == Lifecycle.State.RESUMED && a.hasWindowFocus() &&
            a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0 &&
            a.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false
    fun stop() {
        lease.clear()
        label = ""
        host.get()?.let { a -> if (down != null) touch(a, MotionEvent.ACTION_CANCEL, lastX, lastY) }
        host.clear()
        down = null
    }
    fun expire() { if (lease.expired()) stop() }

    private fun touch(a: ComponentActivity, action: Int, x: Float, y: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) {
            if (down != null) touch(a, MotionEvent.ACTION_CANCEL, lastX, lastY)
            down = now
        }
        val event = MotionEvent.obtain(down ?: return false, now, action, x, y, 0)
        lastX = x
        lastY = y
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) down = null
        return try { a.dispatchTouchEvent(event); true } finally { event.recycle() }
    }
    fun input(key: String, e: ProjectionInput): Boolean {
        if (!lease.accepts(key, input = true)) return false
        if (e.kind == "end") { stop(); return true }
        val a = host.get() ?: return false
        if (settingsOpen || !usable(a) || e.x !in 0f..1f || e.y !in 0f..1f) return false
        val view = a.window.decorView
        val x = e.x * (view.width - 1)
        val y = e.y * (view.height - 1)
        return when (e.kind) {
            "down" -> touch(a, MotionEvent.ACTION_DOWN, x, y)
            "move" -> touch(a, MotionEvent.ACTION_MOVE, x, y)
            "up" -> touch(a, MotionEvent.ACTION_UP, x, y)
            "cancel" -> touch(a, MotionEvent.ACTION_CANCEL, x, y)
            "back" -> { a.onBackPressedDispatcher.onBackPressed(); true }
            "text" -> e.text.length in 1..8192 &&
                a.currentFocus?.onCreateInputConnection(EditorInfo())?.commitText(e.text, 1) == true
            "delete", "enter" -> {
                val code = if (e.kind == "delete") KeyEvent.KEYCODE_DEL else KeyEvent.KEYCODE_ENTER
                view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                true
            }
            else -> false
        }
    }
    suspend fun frame(key: String): ByteArray? = withContext(Dispatchers.Main.immediate) {
        if (!lease.accepts(key)) return@withContext null
        val a = host.get() ?: return@withContext null
        fun safe() = !settingsOpen && usable(a) && lease.accepts(key)
        // Return no image while a separate dialog, credentials page or system surface owns focus.
        if (!safe() || SystemClock.elapsedRealtime() - lastFrame < 80 || !capturing.tryLock()) {
            return@withContext byteArrayOf()
        }
        try {
            lastFrame = SystemClock.elapsedRealtime()
            val view = a.window.decorView
            if (view.width <= 0 || view.height <= 0) return@withContext byteArrayOf()
            val scale = minOf(1f, 1600f / maxOf(view.width, view.height))
            val bitmap = Bitmap.createBitmap((view.width * scale).toInt().coerceAtLeast(1),
                (view.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                val copied = suspendCoroutine<Boolean> { continuation ->
                    try {
                        PixelCopy.request(a.window, bitmap, { continuation.resume(it == PixelCopy.SUCCESS) },
                            Handler(Looper.getMainLooper()))
                    } catch (_: IllegalArgumentException) { continuation.resume(false) }
                }
                if (!copied || !safe()) return@withContext byteArrayOf()
                val data = withContext(Dispatchers.Default) {
                    ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 84, it) }.toByteArray()
                }
                if (safe()) data else null
            } finally { bitmap.recycle() }
        } finally { capturing.unlock() }
    }
}

@Composable
internal fun ProjectionBadge() {
    val label = ForegroundProjection.label
    if (label.isEmpty()) return
    LaunchedEffect(label) {
        while (ForegroundProjection.label.isNotEmpty()) {
            delay(1000)
            ForegroundProjection.expire()
        }
    }
    if (!ForegroundProjection.settingsOpen) {
        Box(Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
            FilledTonalButton(onClick = { ForegroundProjection.stop() },
                modifier = Modifier.heightIn(min = 32.dp), contentPadding = PaddingValues(12.dp, 4.dp)) {
                Text("$label · 结束", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
