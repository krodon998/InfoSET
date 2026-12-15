package me.rerere.rikkahub.ui.components.ai

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R

/**
 * Ninety-six physically traced views in eight transparent sheets. Decode off the UI thread and
 * release the sheets with this surface. The picker icon never loads this set.
 */
@Composable
internal fun rememberPrismGlass(still: Boolean, inline: Boolean = false): PrismGlass? {
    val resources = LocalContext.current.resources
    return produceState<PrismGlass?>(null, resources, still, inline) {
            value =
                withContext(Dispatchers.Default) {
                    val options =
                        BitmapFactory.Options().apply {
                            inScaled = false
                            inSampleSize = if (inline) 2 else 1
                        }
                    fun read(id: Int) =
                        BitmapFactory.decodeResource(resources, id, options)?.asImageBitmap()
                    val sky = read(R.drawable.prism_cloud)
                    val views =
                        intArrayOf(
                            R.drawable.prism_crystal_0,
                            R.drawable.prism_crystal_1,
                            R.drawable.prism_crystal_2,
                            R.drawable.prism_crystal_3,
                            R.drawable.prism_crystal_4,
                            R.drawable.prism_crystal_5,
                            R.drawable.prism_crystal_6,
                            R.drawable.prism_crystal_7,
                        )
                    val sheets =
                        views.take(if (still) 1 else views.size).map {
                            ensureActive()
                            read(it) ?: return@withContext null
                        }
                    PrismGlass(
                        sky,
                        sheets,
                        if (still && inline) null else read(R.drawable.prism_ink),
                    )
                }
        }
        .value
}
