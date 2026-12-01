package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/*
 * Presentation models. Pages in the Android layer map repository rows into these; the visual
 * layer never reads the database. `demo = true` marks the isolated 视觉样片 source.
 */

@Immutable
data class PhotoUi(
    val id: String,
    /** Validated relative reference to a managed image; null for unavailable images or preview specimens. */
    val uri: String? = null,
    val specimen: SpecimenKind? = null,
    val seed: Int = 0,
    val description: String = "照片",
)

@Immutable
data class MomentUi(
    val id: String,
    val author: String,
    val aire: Boolean,
    val publishedAt: Long?,
    val body: String?,
    val comments: Int,
    val likes: Int = 0,
    val liked: Boolean = false,
    val reaction: String? = null,
    val favorite: Boolean = false,
    val photos: List<PhotoUi> = emptyList(),
    val demo: Boolean = false,
)

@Immutable
data class CommentUi(
    val id: String,
    val author: String,
    val aire: Boolean,
    val createdAt: Long,
    val text: String?,
    val deleted: Boolean,
    val parentAuthor: String?,
    val depth: Int,
)

/** Short live summaries for the home annotations. Null means "no data", never a fake value. */
@Immutable
data class HomeSignals(
    val readyLetters: Int = 0,
    val nextLetterAt: Long? = null,
    val aireActivity: String? = null,
    val aireActivityAt: Long? = null,
)

/** Where an object was picked up; it decides which thumbnail the photo flies back to. */
object ObjectSource {
    const val TIMELINE = "timeline"
    const val MOMENT = "moment"
    const val ORBIT = "orbit"
    const val CHAT = "chat"
}

fun photoKey(momentId: String, photoId: String, source: String) = "moment/$momentId/photo/$photoId@$source"
fun panelKey(momentId: String, source: String) = "moment/$momentId/panel@$source"

/**
 * Cross-page object continuity. The Android layer implements this with SharedTransitionScope and
 * the Navigation 3 AnimatedContentScope; the preview harness with its own SharedTransitionLayout.
 * [bounds] = container transform (panel), otherwise a shared element (photo pixels).
 */
interface ObjectContinuity {
    @Composable
    fun Modifier.continuous(key: String, bounds: Boolean, cornerDp: Float): Modifier

    /** Fraction 0..1 of the page's enter transition, for content that must wait for the object. */
    @Composable
    fun enterProgress(): Float = 1f

    /** Content that appears only after the object has arrived (R2: text in at p = .5 … .96). */
    @Composable
    fun Modifier.afterArrival(order: Int): Modifier = this
}

object NoContinuity : ObjectContinuity {
    @Composable
    override fun Modifier.continuous(key: String, bounds: Boolean, cornerDp: Float): Modifier = this
}

val LocalObjectContinuity = staticCompositionLocalOf<ObjectContinuity> { NoContinuity }

/** Draws a photo. Default paints specimens; Android swaps in an image loader for real uris. */
fun interface PhotoPainter {
    @Composable
    fun Paint(photo: PhotoUi, modifier: Modifier)
}

val DefaultPhotoPainter = PhotoPainter { photo, modifier ->
    SpecimenPhoto(photo.specimen ?: SpecimenKind.LowCloudCity, photo.seed, modifier, photo.description)
}

val LocalPhotoPainter = staticCompositionLocalOf { DefaultPhotoPainter }
