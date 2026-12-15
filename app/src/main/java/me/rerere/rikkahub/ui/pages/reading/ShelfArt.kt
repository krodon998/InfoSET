package me.rerere.rikkahub.ui.pages.reading

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R

/** Both sky atlases are original offline procedural renders. Decode once per visible shelf. */
@Composable
internal fun rememberShelfArt(): Pair<ImageBitmap?, ImageBitmap?> {
    val resources = LocalContext.current.resources
    return produceState<Pair<ImageBitmap?, ImageBitmap?>>(null to null, resources) {
            value =
                withContext(Dispatchers.IO) {
                    val stars =
                        BitmapFactory.decodeResource(resources, R.drawable.shelf_nebula)
                            ?.asImageBitmap()
                    val moon =
                        BitmapFactory.decodeResource(resources, R.drawable.shelf_luna)
                            ?.asImageBitmap()
                    stars to moon
                }
        }
        .value
}
