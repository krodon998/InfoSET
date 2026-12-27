package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.*

/** Move the viewing direction only as far as needed to see the spiral.
 * The signed normal selects the nearer face. World positions never rotate,
 * so hit testing and the return flight retain the very same coordinates. */
internal fun CameraPose.presentDisc(plane: GalaxyPlane): CameraPose {
    val vx = -sin(yaw) * cos(pitch)
    val vy = sin(pitch)
    val vz = cos(yaw) * cos(pitch)
    val nx = plane.x(0f, 1f, 0f)
    val ny = plane.y(1f, 0f)
    val nz = plane.z(0f, 1f, 0f)
    val dot = vx * nx + vy * ny + vz * nz
    val face = .88f
    if (abs(dot) >= face) return this
    // Retain the component tangent to the disc. The normal component now
    // subtends a foreshortening of .88 instead of sometimes nearly zero.
    val side = if (dot < 0f) -face else face
    val length = sqrt((1f - face * face) / (1f - dot * dot))
    val x = nx * side + (vx - nx * dot) * length
    val y = ny * side + (vy - ny * dot) * length
    val z = nz * side + (vz - nz * dot) * length
    val bearing = atan2(-x, z)
    val elevation = atan2(y, hypot(x, z))
    // At a pole both Euler representations are valid. Pick the smaller turn.
    val delta = bearing - yaw
    return if (cos(delta) >= 0f) copy(yaw = bearing, pitch = elevation)
    else copy(yaw = bearing + PI.toFloat(), pitch = PI.toFloat() - elevation)
}

/** A fixed front-on photograph of the actual plane, also used to mount the
 * instrument in that plane. Unlike presentDisc this is exactly normal-aligned. */
internal fun CameraPose.frontDisc(plane: GalaxyPlane): CameraPose {
    val vx = -sin(yaw) * cos(pitch)
    val vy = sin(pitch)
    val vz = cos(yaw) * cos(pitch)
    val nx = plane.x(0f, 1f, 0f)
    val ny = plane.y(1f, 0f)
    val nz = plane.z(0f, 1f, 0f)
    val side = if (vx * nx + vy * ny + vz * nz < 0f) -1f else 1f
    val bearing = atan2(-nx * side, nz * side)
    val elevation = atan2(ny * side, hypot(nx, nz))
    return if (cos(bearing - yaw) >= 0f) copy(yaw = bearing, pitch = elevation)
    else copy(yaw = bearing + PI.toFloat(), pitch = PI.toFloat() - elevation)
}
