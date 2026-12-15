package me.rerere.rikkahub.ui.pages.software

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RuntimeShader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import coil3.compose.SubcomposeAsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.context.LocalSharedTransitionScope
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetEnv
import me.rerere.rikkahub.ui.pages.software.visual.InfosetFonts
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.rikkahub.ui.pages.software.visual.LocalObjectContinuity
import me.rerere.rikkahub.ui.pages.software.visual.LocalPhotoPainter
import me.rerere.rikkahub.ui.pages.software.visual.PhotoPainter
import me.rerere.rikkahub.ui.pages.software.visual.ShaderFactory
import me.rerere.rikkahub.ui.pages.software.visual.ShaderKind
import me.rerere.rikkahub.ui.pages.software.visual.SharedObjectContinuity
import me.rerere.rikkahub.ui.pages.software.visual.SpecimenPhoto

/*
 * Android host for the platform-neutral Infoset visual layer.
 *
 * Power saver and thermal state are live signals. They change draw budgets only; the content and
 * hit-test graph stay intact.
 */

fun systemReducedMotion(): Boolean = !ValueAnimator.areAnimatorsEnabled()

private val InfosetMono = FontFamily(Font(R.font.jetbrains_mono))

private data class RuntimeGpuState(
    val powerSaver: Boolean,
    val thermalStatus: Int,
)

@Composable
private fun rememberRuntimeGpuState(context: Context): RuntimeGpuState {
    val appContext = remember(context) { context.applicationContext }
    val powerManager =
        remember(appContext) {
            appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        }
    var powerSaver by remember(powerManager) {
        mutableStateOf(powerManager?.isPowerSaveMode == true)
    }
    var thermalStatus by remember(powerManager) {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
            } else {
                PowerManager.THERMAL_STATUS_NONE
            }
        )
    }

    DisposableEffect(appContext, powerManager) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context?,
                    intent: Intent?,
                ) {
                    powerSaver = powerManager?.isPowerSaveMode == true
                }
            }
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val thermalListener =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
                PowerManager.OnThermalStatusChangedListener { status ->
                    thermalStatus = status
                }.also(powerManager::addThermalStatusListener)
            } else {
                null
            }

        onDispose {
            runCatching { appContext.unregisterReceiver(receiver) }
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                powerManager != null &&
                thermalListener != null
            ) {
                powerManager.removeThermalStatusListener(thermalListener)
            }
        }
    }

    return RuntimeGpuState(
        powerSaver = powerSaver,
        thermalStatus = thermalStatus,
    )
}

@Composable
internal fun dockPowerLimited(): Boolean {
    val state = rememberRuntimeGpuState(LocalContext.current)
    return state.powerSaver || state.thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
}

@Composable
fun SoftwareVisualHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycle) {
        val observer =
            LifecycleEventObserver { _, _ ->
                resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val runtime = rememberRuntimeGpuState(context)
    val moderateThermal =
        runtime.thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
    val severeThermal =
        runtime.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
    val lowGpu = runtime.powerSaver || moderateThermal
    val night = MaterialTheme.colorScheme.surface.luminance() < .4f
    val env =
        InfosetEnv(
            reducedMotion = systemReducedMotion(),
            active = resumed && !lowGpu,
            lowGpu = lowGpu,
            thermalSevere = severeThermal,
            fontScale = LocalDensity.current.fontScale,
            shaders =
            if (!lowGpu && Build.VERSION.SDK_INT >= 33) {
                remember { AgslShaders.factoryOrNull() }
            } else {
                null
            },
        )
    InfosetVisualTheme(
        night = night,
        env = env,
        fonts = InfosetFonts(mono = InfosetMono),
    ) {
        CompositionLocalProvider(
            LocalPhotoPainter provides AndroidPhotoPainter,
            content = content,
        )
    }
}

/** Provide shared-object continuity inside a Navigation 3 entry. */
@Composable
fun NavObjectContinuity(content: @Composable () -> Unit) {
    val shared = LocalSharedTransitionScope.current
    val visibility = LocalNavAnimatedContentScope.current
    val env = Infoset.env
    val reduced = env.reducedMotion || env.lowGpu || env.thermalSevere || systemReducedMotion()
    val continuity =
        remember(shared, visibility, reduced) {
            SharedObjectContinuity(shared, visibility, reduced)
        }
    CompositionLocalProvider(
        LocalObjectContinuity provides continuity,
        content = content,
    )
}

private val AndroidPhotoPainter =
    PhotoPainter { photo, modifier ->
        if (photo.specimen != null) {
            SpecimenPhoto(
                photo.specimen,
                photo.seed,
                modifier,
                photo.description,
            )
        } else {
            val files = LocalMomentFiles.current
            androidx.compose.runtime.key(photo.uri, photo.id) {
                val file by
                    produceState<java.io.File?>(null, files) {
                        if (photo.uri != null) {
                            files?.observeByRelativePath(photo.uri)?.collectLatest { item ->
                                value =
                                    withContext(Dispatchers.IO) {
                                        item
                                            ?.takeIf { it.isMomentPhoto() }
                                            ?.let { files.readableMomentImage(it) }
                                    }
                            }
                        }
                    }
                if (file == null) {
                    IText("图片不可用", Infoset.type.bodySmall, modifier)
                } else {
                    SubcomposeAsyncImage(
                        model = file,
                        contentDescription = photo.description,
                        modifier = modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        error = {
                            IText("图片不可用", Infoset.type.bodySmall)
                        },
                    )
                }
            }
        }
    }

@RequiresApi(33)
private object AgslShaders {
    private const val CORE = """
        uniform float2 origin;
        uniform float2 size;
        uniform float time;
        uniform float night;
        half4 main(float2 p) {
            float2 uv = ((p - origin) / size) * 2.0 - 1.0;
            float d = dot(uv, uv);
            if (d > 1.0) return half4(0.0);
            float z = sqrt(1.0 - d);
            float3 n = normalize(float3(uv, z));
            float3 l = normalize(float3(-0.55, -0.65, 0.75));
            float diff = clamp(dot(n, l), 0.0, 1.0);
            float lon = atan(n.x, n.z) + time * 0.21;
            float bands = 0.5 + 0.5 * sin(n.y * 9.0 + sin(lon * 3.0) * 0.8);
            float3 deep = mix(float3(0.118, 0.169, 0.388), float3(0.04, 0.07, 0.2), night);
            float3 mid = float3(0.431, 0.537, 0.855);
            float3 lit = float3(0.97, 0.98, 1.0);
            float3 c = mix(deep, mid, smoothstep(0.0, 0.7, diff));
            c = mix(c, lit, pow(diff, 3.0) * 0.85);
            c += float3(0.08, 0.10, 0.16) * bands * diff;
            float rim = pow(1.0 - z, 3.0);
            c += float3(0.55, 0.65, 1.0) * rim * 0.65;
            float spec = pow(clamp(dot(reflect(-l, n), float3(0, 0, 1)), 0.0, 1.0), 24.0);
            c += spec * 0.6;
            return half4(c, 1.0);
        }
    """

    private const val NEBULA = """
        uniform float2 origin;
        uniform float2 size;
        uniform float time;
        uniform float night;
        half4 main(float2 p) {
            float2 uv = (p - origin) / size;
            float2 q = uv * 2.0 - 1.0;
            float d = dot(q, q);
            if (d > 1.0) return half4(0.0);
            float haze = 1.0 - smoothstep(0.06, 1.0, d);
            float axis = q.y * 0.91 + q.x * 0.41;
            float bend = axis + 0.12 * sin(q.x * 3.1 + time * 0.08);
            float veil = 1.0 - smoothstep(0.0, 0.56, abs(bend));
            float fold = 0.5 + 0.5 * sin(q.x * 3.2 - q.y * 2.3 + 1.7);
            float density = haze * (0.11 + 0.18 * veil + 0.09 * fold);
            float3 silver = float3(0.77, 0.80, 0.85);
            float3 blue = mix(float3(0.14, 0.26, 0.84), float3(0.44, 0.58, 1.0), night);
            float3 c = mix(blue, silver, 0.12 + 0.21 * fold);
            return half4(c * density, density);
        }
    """

    fun factoryOrNull(): ShaderFactory? =
        try {
            val coreShader = RuntimeShader(CORE)
            val nebulaShader = RuntimeShader(NEBULA)
            ShaderFactory { kind, left, top, w, h, time, night ->
                val shader =
                    when (kind) {
                        ShaderKind.CoreGlobe -> coreShader
                        ShaderKind.Nebula -> nebulaShader
                        else -> null
                    }
                if (shader == null) {
                    null
                } else {
                    shader.setFloatUniform("origin", left, top)
                    shader.setFloatUniform("size", w, h)
                    shader.setFloatUniform("time", time)
                    shader.setFloatUniform("night", if (night) 1f else 0f)
                    RuntimeBrush(shader)
                }
            }
        } catch (_: Throwable) {
            null
        }

    private class RuntimeBrush(
        private val shader: RuntimeShader,
    ) : ShaderBrush() {
        override fun createShader(size: androidx.compose.ui.geometry.Size): android.graphics.Shader =
            shader
    }
}

@Suppress("unused")
private fun unusedBrush(): Brush? = null
