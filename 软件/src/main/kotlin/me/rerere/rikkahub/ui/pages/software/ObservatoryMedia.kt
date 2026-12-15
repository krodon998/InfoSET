package me.rerere.rikkahub.ui.pages.software

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R

/** Decode the six small, original material maps once per visit, off the rendering thread. */
@Composable
internal fun rememberObservatoryAtlas(): ObservatoryAtlas? {
    val resources = LocalContext.current.applicationContext.resources
    val sky by
        produceState<ObservatoryAtlas?>(null, resources) {
            value =
                withContext(Dispatchers.IO) {
                    fun map(id: Int): ImageBitmap? =
                        BitmapFactory.decodeResource(resources, id)?.asImageBitmap()
                    ObservatoryAtlas(
                        map(R.drawable.observatory_field) ?: return@withContext null,
                        map(R.drawable.observatory_crown) ?: return@withContext null,
                        map(R.drawable.observatory_light) ?: return@withContext null,
                        map(R.drawable.observatory_peak) ?: return@withContext null,
                        map(R.drawable.observatory_umbra) ?: return@withContext null,
                        map(R.drawable.observatory_wind) ?: return@withContext null,
                    )
                }
        }
    return sky
}
