package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.ui.graphics.*
import kotlin.random.Random

private val mist =
    listOf(
        Color(0xFFD3E5F5),
        Color(0xFFE8DFF4),
        Color(0xFFD5E9E2),
        Color(0xFFF2E5CE),
        Color(0xFFDBE1F8),
        Color(0xFFF1DFDD),
        Color(0xFFD8EBF0),
        Color(0xFFDEE1D4),
    )
private val lake =
    listOf(
        Color(0xFF31639A),
        Color(0xFF745892),
        Color(0xFF205F63),
        Color(0xFF96613C),
        Color(0xFF43498C),
        Color(0xFF975761),
        Color(0xFF28677B),
        Color(0xFF505D38),
    )

internal class VolumeStock(id: String, series: String?) {
    private val bindingId = series?.takeIf { it.isNotBlank() } ?: id
    private val index = ((bindingId.hashCode() - 1) and Int.MAX_VALUE) % mist.size
    val paper = mist[index]
    val dye = lake[index]
    val phase = (bindingId.hashCode() * 0x45d9f3b).ushr(8) % 263 * .024f
    val scene = ((bindingId.hashCode() - 1) and Int.MAX_VALUE) % 8

    val night = scene == 2 || scene == 5 || scene == 7
    val binding =
        when (scene) {
            0 -> Color(0xff2f5074)
            1 -> Color(0xffe3d4c0)
            2 -> Color(0xff4c2b38)
            3 -> Color(0xff286362)
            4 -> Color(0xffd2d3c2)
            5 -> Color(0xff1e3b51)
            6 -> Color(0xff975431)
            else -> Color(0xff242633)
        }
    val foil =
        when (scene) {
            1,
            4 -> Color(0xff283736)
            0,
            3,
            5 -> Color(0xffeef1ed)
            else -> Color(0xffefcb8e)
        }
}

/**
 * A shared, transparent ink-and-linen plate in book coordinates. Two thread tones are batched into
 * a handful of draw calls. No threads are generated inside the camera loop.
 */
internal val linen by lazy {
    ImageBitmap(608, 800).also { image ->
        val canvas = Canvas(image)
        val rnd = Random(12343)
        val pigment = Paint().apply { isAntiAlias = true }
        for (i in 0..5) {
            val warp = i % 3 == 0
            val flax = i % 3 == 1
            val batch = FloatArray(4 * (if (warp) 7100 else if (flax) 17000 else 26500))
            pigment.color = if (i < 3) Color(0x3420110A) else Color(0x4cfff6df)
            pigment.strokeWidth = if (warp) 1.2f else if (flax) 1.7f else 2.2f
            for (j in batch.indices step 4) {
                val x = rnd.nextFloat() * 608
                val y = rnd.nextFloat() * 800
                val len =
                    if (warp) 8f + rnd.nextFloat() * 36f
                    else if (flax) 4f + rnd.nextFloat() * 7f else 2f
                batch[j] = x
                batch[j + 1] = y
                batch[j + 2] = x + if (warp) .42f else len
                batch[j + 3] = y + if (warp) len else .2f
            }
            canvas.drawRawPoints(PointMode.Lines, batch, pigment)
        }
    }
}
