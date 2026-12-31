package me.rerere.rikkahub.ui.pages.software

import android.annotation.SuppressLint
import android.net.Uri
import android.provider.Settings
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import me.rerere.rikkahub.data.opening.OpeningEnvironment
import me.rerere.rikkahub.data.opening.OpeningSceneConfig
import me.rerere.rikkahub.data.datastore.InfoSetMode
import java.io.ByteArrayInputStream

private const val openingHost = "opening.infoset.invalid"
/** Renders packaged artwork. Only the native lock screen can grant access to either shell. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ConverterOpening(
    config: OpeningSceneConfig,
    startInWorld: Boolean = false,
    enabledModes: Set<InfoSetMode> = InfoSetMode.entries.toSet(),
    onChoose: (software: Boolean) -> Unit,
) {
    // The native surface and HTML share the resolved scene's atmospheric fog colour.
    val ground = when (config.environment) {
        OpeningEnvironment.CLEAR_DAY -> "#c6d9e3"
        OpeningEnvironment.CLEAR_DUSK -> "#d9b29f"
        OpeningEnvironment.AFTER_RAIN_DAY -> "#c0d4db"
        OpeningEnvironment.DOWNPOUR_NIGHT -> "#3b506c"
        OpeningEnvironment.SNOW_DAY -> "#c1d2e1"
        OpeningEnvironment.SNOW_DUSK -> "#b596a2"
        OpeningEnvironment.SNOW_NIGHT -> "#354465"
    }
    val groundArgb = android.graphics.Color.parseColor(ground)
    val place = Regex.escape(config.scene)
    val assetPath = Regex("""/(?:index\.html|maps\.json|opening-loader\.js|opening\.js|scene3d\.min\.js|scenes/$place\.webp|models/$place\.bin)""")
    val choose by rememberUpdatedState(onChoose)
    val modes = enabledModes.ifEmpty { InfoSetMode.entries.toSet() }
    val allowOs = InfoSetMode.OS in modes
    val allowSoftware = InfoSetMode.SOFTWARE in modes
    val allowGame = InfoSetMode.GAME in modes
    val dark = MaterialTheme.colorScheme.surface.luminance() < .4f
    val density = LocalDensity.current
    val statusInset = WindowInsets.statusBars.getTop(density) / density.density
    var renderer by remember { mutableStateOf<WebView?>(null) }
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    DisposableEffect(dispatcher, renderer) {
        val web = renderer
        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web?.evaluateJavascript(
                    "typeof route !== 'undefined' && route === 'face' && " +
                        "(phase === 'enter' || phase === 'landing') && (returnToObject(), true)"
                ) { handled ->
                    if (handled != "true" && isEnabled) {
                        isEnabled = false
                        try {
                            dispatcher?.onBackPressed()
                        } finally {
                            isEnabled = true
                        }
                    }
                }
            }
        }
        if (web != null) dispatcher?.addCallback(callback)
        onDispose {
            callback.isEnabled = false
            callback.remove()
        }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize().background(Color(groundArgb)).navigationBarsPadding().semantics {
            customActions = buildList {
                if (allowOs) add(CustomAccessibilityAction("进入 InfoOS 锁屏") { choose(false); true })
                if (allowSoftware) add(CustomAccessibilityAction("进入 Infoset 软件") { choose(true); true })
                if (allowGame) add(CustomAccessibilityAction("观察设定世界") {
                    renderer?.evaluateJavascript("activateFace()", null)
                    true
                })
            }
        },
        factory = { context ->
            WebView(context).apply {
                renderer = this
                setBackgroundColor(groundArgb)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = true
                isHorizontalScrollBarEnabled = false
                isVerticalScrollBarEnabled = false
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        val uri = request.url
                        val path = uri.path.orEmpty()
                        if (uri.scheme == "https" && uri.authority == openingHost && assetPath.matches(path)) {
                            val mime = when {
                                path.endsWith(".json") -> "application/json"
                                path.endsWith(".js") -> "application/javascript"
                                path.endsWith(".webp") -> "image/webp"
                                path.endsWith(".bin") -> "application/octet-stream"
                                else -> "text/html"
                            }
                            val bytes = runCatching { context.assets.open("converter" + path) }.getOrNull()
                            if (bytes != null) {
                                if (path == "/index.html") {
                                    val html = bytes.bufferedReader().use { it.readText() }
                                        .replace("<!-- opening-ground -->", "<style>:root { --opening-ground: $ground; }</style>")
                                    return WebResourceResponse(mime, "utf-8", html.byteInputStream())
                                }
                                val encoding = if (mime.startsWith("text/") || mime == "application/javascript") "utf-8" else null
                                return WebResourceResponse(mime, encoding, 200, "OK", emptyMap(), bytes)
                            }
                        }
                        return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(byteArrayOf()))
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val uri = request.url
                        if (request.isForMainFrame && uri.scheme == "https" && uri.authority == openingHost) {
                            when (uri.path) {
                                "/enter/point" -> if (allowOs) choose(false)
                                "/enter/line" -> if (allowSoftware) choose(true)
                            }
                        }
                        return true
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        when {
                            allowSoftware -> choose(true)
                            allowOs -> choose(false)
                        }
                        return true
                    }
                }
                val reduced = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
                loadUrl(Uri.Builder().scheme("https").authority(openingHost).path("/index.html")
                    .appendQueryParameter("scene", config.scene)
                    .appendQueryParameter("entry", if (startInWorld) "world" else "converter")
                    .appendQueryParameter("weather", config.weather)
                    .appendQueryParameter("timeOfDay", config.timeOfDay)
                    .appendQueryParameter("palette", if (dark) "night" else "day")
                    .appendQueryParameter("statusInset", statusInset.toString())
                    .appendQueryParameter("allowPoint", if (allowOs) "1" else "0")
                    .appendQueryParameter("allowLine", if (allowSoftware) "1" else "0")
                    .appendQueryParameter("allowFace", if (allowGame) "1" else "0")
                    .appendQueryParameter("native", "1").appendQueryParameter("reduce", if (reduced) "1" else "0").build().toString())
            }
        },
        onRelease = { view ->
            renderer = null
            view.destroy()
        },
        update = {},
    )
}
