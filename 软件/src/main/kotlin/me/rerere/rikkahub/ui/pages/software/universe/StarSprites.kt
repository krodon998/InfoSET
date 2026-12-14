package me.rerere.rikkahub.ui.pages.software.universe

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

class StarSprites private constructor(
    private val sprites: Array<Array<ImageBitmap>>,
) {
    fun get(
        colorBucket: Int,
        sizeBucket: Int,
    ): ImageBitmap {
        val colorIndex =
            if (colorBucket < 0) ACCENT_INDEX else colorBucket.coerceIn(0, GALAXY_COLOR_COUNT - 1)
        return sprites[colorIndex][sizeBucket.coerceIn(0, SIZE_BUCKET_COUNT - 1)]
    }

    companion object {
        fun create(
            accent: Color,
            ink: Color,
        ): StarSprites {
            val colors =
                arrayOf(
                    Color(0xFF6F9CFF),
                    Color(0xFF75B6D7),
                    Color(0xFFA5B8E8),
                    Color(0xFFC8AE6A),
                    Color(0xFF586DE6),
                    Color(0xFFB0A7D5),
                    accent,
                )
            val sprites =
                Array(colors.size) { colorIndex ->
                    Array(SIZE_BUCKET_COUNT) { sizeIndex ->
                        renderSprite(colors[colorIndex], ink, sizeIndex)
                    }
                }
            return StarSprites(sprites)
        }

        private fun renderSprite(
            tint: Color,
            ink: Color,
            sizeIndex: Int,
        ): ImageBitmap {
            val bitmap = Bitmap.createBitmap(SPRITE_SIZE, SPRITE_SIZE, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            val center = SPRITE_SIZE / 2f
            val radius = center * (0.72f + sizeIndex * 0.08f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader =
                RadialGradient(
                    center,
                    center,
                    radius,
                    intArrayOf(
                        Color.White.toArgbCompat(),
                        androidx.compose.ui.graphics.lerp(tint, ink, .14f).copy(alpha = .9f).toArgbCompat(),
                        tint.copy(alpha = .22f).toArgbCompat(),
                        tint.copy(alpha = 0f).toArgbCompat(),
                    ),
                    floatArrayOf(0f, .12f, .4f, 1f),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawCircle(center, center, radius, paint)
            return bitmap.asImageBitmap()
        }

        private fun Color.toArgbCompat(): Int =
            ((alpha * 255f + 0.5f).toInt().coerceIn(0, 255) shl 24) or
                ((red * 255f + 0.5f).toInt().coerceIn(0, 255) shl 16) or
                ((green * 255f + 0.5f).toInt().coerceIn(0, 255) shl 8) or
                (blue * 255f + 0.5f).toInt().coerceIn(0, 255)

        private const val SPRITE_SIZE = 64
        private const val GALAXY_COLOR_COUNT = 6
        private const val ACCENT_INDEX = 6
        private const val SIZE_BUCKET_COUNT = 3
    }
}
