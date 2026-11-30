package me.rerere.rikkahub.ui.pages.software

import android.animation.ValueAnimator
import android.content.Context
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.compose.runtime.produceState
import coil3.compose.SubcomposeAsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import org.koin.core.context.GlobalContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.context.LocalSharedTransitionScope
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
import me.rerere.rikkahub.ui.pages.software.visual.SpecimenKind

/*
 * Android host for the platform-neutral Infoset visual layer (`visual/`). Decides, from real
 * device state, how much the visual layer may draw: system animator scale, power saver, font
 * scale, lifecycle (ambient clocks stop when the screen is not resumed) and AGSL availability.
 */

fun systemReducedMotion(): Boolean = !ValueAnimator.areAnimatorsEnabled()

private fun powerSaver(context: Context) =
    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

private val InfosetMono = FontFamily(Font(R.font.jetbrains_mono))

@Composable
fun SoftwareVisualHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val night = MaterialTheme.colorScheme.surface.luminance() < .4f
    val lowGpu = powerSaver(context)
    val env = InfosetEnv(
        reducedMotion = systemReducedMotion(),
        active = resumed && !lowGpu,
        lowGpu = lowGpu,
        fontScale = LocalDensity.current.fontScale,
        shaders = if (!lowGpu && Build.VERSION.SDK_INT >= 33) remember { AgslShaders.factoryOrNull() } else null,
    )
    InfosetVisualTheme(night = night, env = env, fonts = InfosetFonts(mono = InfosetMono)) {
        CompositionLocalProvider(LocalPhotoPainter provides AndroidPhotoPainter, content = content)
    }
}

/** Provide shared-object continuity inside a Navigation 3 entry. */
@Composable
fun NavObjectContinuity(content: @Composable () -> Unit) {
    val shared = LocalSharedTransitionScope.current
    val visibility = LocalNavAnimatedContentScope.current
    val reduced = systemReducedMotion()
    val continuity = remember(shared, visibility, reduced) { SharedObjectContinuity(shared, visibility, reduced) }
    CompositionLocalProvider(LocalObjectContinuity provides continuity, content = content)
}

private val AndroidPhotoPainter = PhotoPainter { photo, modifier ->
    if (photo.specimen != null) {
        SpecimenPhoto(photo.specimen, photo.seed, modifier, photo.description)
    } else {
        val root = LocalContext.current.filesDir
        val files = remember { GlobalContext.getOrNull()?.getOrNull<FilesManager>() }
        androidx.compose.runtime.key(photo.uri, photo.id) {
            val file by produceState<java.io.File?>(null, files, root) {
                if (photo.uri != null) files?.observe(FileFolders.STICKERS)?.collectLatest { rows ->
                    val item = rows.firstOrNull { it.relativePath == photo.uri }
                    value = withContext(Dispatchers.IO) { item?.let { localMomentPhoto(root, it) } }
                }
            }
            if (file == null) IText("图片不可用", Infoset.type.bodySmall, modifier)
            else SubcomposeAsyncImage(
                model = file, contentDescription = photo.description, modifier = modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                error = { IText("图片不可用", Infoset.type.bodySmall) },
            )
        }
    }
}

/**
 * AGSL materials (API 33+). One shader today: the core globe body, a lit sphere with slowly
 * drifting cloud bands and a fresnel rim, used instead of the radial gradient. Compilation
 * failure returns null and the Canvas gradient stays in place.
 */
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

    fun factoryOrNull(): ShaderFactory? = try {
        val shader = RuntimeShader(CORE)
        ShaderFactory { kind, left, top, w, h, time, night ->
            if (kind != ShaderKind.CoreGlobe) null else {
                shader.setFloatUniform("origin", left, top)
                shader.setFloatUniform("size", w, h)
                shader.setFloatUniform("time", time)
                shader.setFloatUniform("night", if (night) 1f else 0f)
                CoreBrush(shader, w, h)
            }
        }
    } catch (_: Throwable) {
        null
    }

    /** ShaderBrush whose shader space starts at the globe's top-left. */
    private class CoreBrush(private val shader: RuntimeShader, private val w: Float, private val h: Float) : ShaderBrush() {
        override fun createShader(size: androidx.compose.ui.geometry.Size): android.graphics.Shader = shader
    }
}

@Suppress("unused")
private fun unusedBrush(): Brush? = null
