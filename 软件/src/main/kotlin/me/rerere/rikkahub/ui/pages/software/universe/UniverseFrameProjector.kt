package me.rerere.rikkahub.ui.pages.software.universe

internal class UniverseFrameProjector(
    scene: Scene,
    private val hitIndex: HitIndex,
    private val passage: GalaxyPassage? = null,
) {
    private val projection =
        ProjectionBuffer(
            starCapacity = scene.starWorldX.size,
            galaxyCapacity = scene.galaxyWorldX.size,
            dustCapacity = scene.dustWorldX.size,
        )

    fun project(
        scene: Scene,
        width: Float,
        height: Float,
        cellSizePx: Float,
        yaw: Float,
        pitch: Float,
        zoom: Float,
        targetX: Float,
        targetY: Float,
        targetZ: Float,
    ): ProjectionBuffer {
        UniverseProjection.project(
            scene = scene,
            width = width,
            height = height,
            yaw = yaw,
            pitch = pitch,
            zoom = zoom,
            targetX = targetX,
            targetY = targetY,
            targetZ = targetZ,
            out = projection,
            galaxiesOnly = scene.mode == UniverseSceneMode.OVERVIEW && passage == null,
        )
        passage?.project(scene, width, height, projection)
        hitIndex.rebuild(
            width = width,
            height = height,
            cellSizePx = cellSizePx,
            projection = projection,
            allowStars = scene.mode == UniverseSceneMode.FOCUSED,
            minimumStarRadius = if (scene.localDisc) cellSizePx * .5f else 18f,
        )
        return projection
    }
}
