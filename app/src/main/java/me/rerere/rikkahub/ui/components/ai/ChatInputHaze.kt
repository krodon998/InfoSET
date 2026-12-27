package me.rerere.rikkahub.ui.components.ai

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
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
    lensPressed: Boolean = false,
): Modifier {
    val darkMode = LocalDarkMode.current
    val glass = if (surface == GlassSurface.Lens) {
        val env = Infoset.env
        val still = env.reducedMotion || env.thermalSevere || env.lowGpu || !env.active || systemReducedMotion()
        val pressure by animateFloatAsState(
            if (lensPressed) 1f else 0f,
            animationSpec = if (still) snap() else if (lensPressed) InfosetMotion.press() else InfosetMotion.release(),
            label = "Glass lens pressure",
        )
        recipe.pressedLens(pressure)
    } else {
        recipe
    }
    val baseStyle = GlassStyle.clear.material3(
        containerColor = containerColor,
        tint = containerColor.copy(alpha = glass.tint),
    )
    val style = remember(baseStyle, darkMode, shape, glass) {
        baseStyle.then {
            // One diffused source for the centre and rim prevents a sharp band
            // around a blurred pane. Preserve the light theme's shadow dial at night.
            contrast(if (darkMode) .08f else GlassDefaults.contrast)
            chromaMultiplier(glass.saturation)
            edgeShadow(
                if (surface == GlassSurface.Lens) {
                    Color(0xFF91B5FF).copy(alpha = glass.shadowFor(darkMode) * .5f)
                } else {
                    Color.Black.copy(alpha = glass.shadowFor(darkMode))
                }
            )
            lightPosition(Alignment.TopStart)
            optics(
                GlassOptics.clear.copy(
                    blurRadius = OpticalSizeValue.Fixed(glass.blur.dp),
                    refractionProfile = RefractionProfile.Edge(glass.rim.dp),
                    refractionDisplacement = glass.displacement.dp,
                    refractionStrength = glass.refraction,
                    refractionFoldStrength = glass.fold,
                    refractionDetailIntensity = 0f,
                )
            )
            edgeSoftness(1.15.dp)
            specularIntensity(glass.light * if (darkMode) .86f else 1f)
            whitePoint(if (darkMode) -.16f else .04f)
            ambientResponse(if (darkMode) .13f else .21f)
            chromaticAberrationStrength(glass.dispersion)
            shape(shape)
        }
    }
    return hazeGlass(
        input = HazeInput.Sources(hazeState),
        style = style,
    )
}
