package me.rerere.rikkahub.ui.pages.software.visual

import kotlin.math.max

/** Off-axis pinhole. The reference plane z=0 is the plane of the live Compose objects.
 * Depth increases away from us. Moving the eye never moves the paper hit targets. */
internal class SectionLens(val width: Float, val height: Float, pan: Float, rise: Float) {
    private val eyeX = width * (.43f + .26f * pan.coerceIn(-1f, 1f))
    private val eyeY = height * (.27f + .18f * rise.coerceIn(-1f, 1f))
    private val focal = max(width, height).coerceAtLeast(1f) * 1.05f
    fun scale(z: Float) = focal / (focal + z.coerceAtLeast(-.45f * focal))
    fun x(world: Float, z: Float) = world + (eyeX - world) * (1f - scale(z))
    fun y(world: Float, z: Float) = world + (eyeY - world) * (1f - scale(z))
}
