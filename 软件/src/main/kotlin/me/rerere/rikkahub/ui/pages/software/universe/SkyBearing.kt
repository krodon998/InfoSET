package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The backdrop looks through the far hemisphere (negative Z). The near rim of a
 * focused disc and the overview use opposite orbit signs. Integrate the finger in
 * screen space instead, and counter-rotate the distant field, including beyond either pole.
 * The live orientation is independent of temporary poses used during a zoom. */
internal class SkyBearing(yaw: Float, pitch: Float) {
    private val basis = DoubleArray(9)
    val matrix = FloatArray(9)

    init {
        val cy = cos(yaw.toDouble())
        val sy = sin(yaw.toDouble())
        val cp = cos(pitch.toDouble())
        val sp = sin(pitch.toDouble())
        basis[0] = cy
        basis[2] = sy
        basis[3] = sy * sp
        basis[4] = cp
        basis[5] = -cy * sp
        basis[6] = -sy * cp
        basis[7] = sp
        basis[8] = cy * cp
        copyBasis()
    }

    private fun copyBasis() {
        for (i in basis.indices) matrix[i] = basis[i].toFloat()
    }

    // Rotate about one screen-relative axis for diagonal movement. The opposite
    // stroke is the exact inverse. Do the trigonometry once per gesture sample.
    fun turn(x: Float, y: Float) {
        val arc = sqrt(x.toDouble() * x + y.toDouble() * y)
        if (!arc.isFinite() || arc < 1e-9) return
        val u = x / arc
        val v = y / arc
        val c = cos(arc)
        val s = -sin(arc)
        for (i in 0..2) {
            val along = u * basis[i] + v * basis[i + 3]
            val z = basis[i + 6]
            val shift = (c - 1.0) * along - s * z
            basis[i] += u * shift
            basis[i + 3] += v * shift
            basis[i + 6] = s * along + c * z
        }
        copyBasis()
    }
}
