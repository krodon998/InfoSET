package me.rerere.rikkahub.ui.components.ai

import android.graphics.BitmapFactory
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R

/** A tiny resting view for the toolbar. The larger sheets are owned by the inline surface. */
@Composable
internal fun rememberPearl(still: Boolean, icon: Boolean): List<ImageBitmap> {
    val resources = LocalContext.current.resources
    return produceState<List<ImageBitmap>>(emptyList(), resources, still, icon) {
            val pages =
                listOf(
                    R.drawable.pearl_0,
                    R.drawable.pearl_1,
                    R.drawable.pearl_2,
                    R.drawable.pearl_3,
                    R.drawable.pearl_4,
                )
            value =
                withContext(Dispatchers.Default) {
                    val options =
                        BitmapFactory.Options().apply {
                            inScaled = false
                            inSampleSize = if (icon) 4 else 1
                        }
                    pages.take(if (still || icon) 1 else pages.size).map {
                        ensureActive()
                        BitmapFactory.decodeResource(resources, it, options)?.asImageBitmap()
                            ?: return@withContext emptyList<ImageBitmap>()
                    }
                }
        }
        .value
}
