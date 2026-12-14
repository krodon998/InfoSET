package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.material3.Material3
import dev.chrisbanes.haze.glass.GlassDefaults
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.GlassStyleScope
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.RefractionProfile
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.material3.material3
import me.rerere.rikkahub.data.datastore.BackgroundEffectType
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.datastore.GlassRecipe
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.theme.LocalDarkMode

/**
 * 输入框容器的背景效果（模糊或玻璃），未开启时原样返回。
 *
 * 开启后容器本身需要保持透明，[containerColor] 由效果负责铺底和着色。
 */
@Composable
internal fun Modifier.chatInputHaze(
    hazeState: HazeState,
    displaySetting: DisplaySetting,
    containerColor: Color,
    shape: RoundedCornerShape,
): Modifier {
    if (!displaySetting.enableBlurEffect) return this
    return when (displaySetting.backgroundEffectType) {
        BackgroundEffectType.BLUR -> hazeBlur(
            input = HazeInput.Sources(hazeState),
            style = HazeBlurStyle.Material3 {
                blurRadius(12.dp)
            },
        )

        BackgroundEffectType.GLASS -> chatSurfaceGlass(hazeState, containerColor, shape)
    }
}

internal typealias GlassSurface = me.rerere.rikkahub.data.datastore.GlassSurface

@Composable
internal fun Modifier.chatSurfaceGlass(
    hazeState: HazeState,
    containerColor: Color,
    shape: RoundedCornerShape,
    surface: GlassSurface = GlassSurface.Composer,
    recipe: GlassRecipe = LocalSettings.current.displaySetting.glassLab.resolve(surface),
): Modifier {
    val darkMode = LocalDarkMode.current
    val baseStyle = GlassStyle.clear.material3(
        containerColor = containerColor,
        tint = containerColor.copy(alpha = recipe.tint),
    )
    val style = remember(baseStyle, darkMode, shape, recipe) {
        baseStyle.then {
            appearanceResponse(dark = darkMode)
            // Refract a single diffused source. Fade the sharp secondary pass out as
            // diffusion increases so the edge never cuts a clear hole in a frosted pane.
            optics(
                GlassOptics.clear.copy(
                    blurRadius = OpticalSizeValue.Fixed(recipe.blur.dp),
                    refractionProfile = RefractionProfile.Edge(recipe.rim.dp),
                    refractionDisplacement = recipe.displacement.dp,
                    refractionStrength = recipe.refraction,
                    refractionFoldStrength = recipe.fold,
                    refractionDetailIntensity = .28f / (1f + recipe.blur),
                )
            )
            edgeSoftness(1.4.dp)
            specularIntensity(recipe.light * if (darkMode) .86f else 1f)
            whitePoint(if (darkMode) -.16f else .04f)
            ambientResponse(if (darkMode) .13f else .21f)
            chromaticAberrationStrength(recipe.dispersion)
            shape(shape)
        }
    }
    return hazeGlass(
        input = HazeInput.Sources(hazeState),
        style = style,
    )
}

// Haze 按系统夜间模式选玻璃的明暗预设，应用内单独设置主题时会选错（深色主题下被提亮发白），
// 所以按应用主题显式写入。深色数值对应库里 internal 的 GlassStyle.regularDark。
private fun GlassStyleScope.appearanceResponse(dark: Boolean) {
    if (dark) {
        specularIntensity(0.38f)
        edgeShadow(Color.Black.copy(alpha = 0.32f))
        ambientResponse(0.08f)
        contrast(0.08f)
        whitePoint(-0.22f)
        chromaMultiplier(1.1f)
    } else {
        specularIntensity(GlassDefaults.specularIntensity)
        edgeShadow(GlassDefaults.edgeShadow)
        ambientResponse(GlassDefaults.ambientResponse)
        contrast(GlassDefaults.contrast)
        whitePoint(GlassDefaults.whitePoint)
        chromaMultiplier(GlassDefaults.chromaMultiplier)
    }
}
