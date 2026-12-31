package me.rerere.rikkahub.ui.components.ai

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

internal fun gravityFilter(): ((GravityWell) -> RenderEffect)? =
    if (Build.VERSION.SDK_INT >= 33) runCatching { createFilter() }.getOrNull() else null

@RequiresApi(33)
private fun createFilter(): (GravityWell) -> RenderEffect {
    val shader = RuntimeShader(GRAVITY_SHADER)
    return { well ->
        shader.setFloatUniform("pole", well.at.x, well.at.y)
        shader.setFloatUniform("radius", well.radius)
        shader.setFloatUniform("weight", well.weight)
        shader.setFloatUniform("viewport", well.viewport.width, well.viewport.height)
        android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "source")
            .asComposeRenderEffect()
    }
}
