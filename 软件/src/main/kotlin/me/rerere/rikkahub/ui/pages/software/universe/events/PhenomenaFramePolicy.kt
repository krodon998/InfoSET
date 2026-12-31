package me.rerere.rikkahub.ui.pages.software.universe.events

object PhenomenaFramePolicy {
    fun allowed(
        active: Boolean,
        reducedMotion: Boolean,
        eventsEnabled: Boolean,
        eventAnimationAllowed: Boolean,
        hasPlaying: Boolean,
        cameraMoving: Boolean,
        skyVisible: Boolean,
        detailOpen: Boolean,
    ): Boolean =
        active &&
            !reducedMotion &&
            eventsEnabled &&
            eventAnimationAllowed &&
            hasPlaying &&
            !cameraMoving &&
            skyVisible &&
            !detailOpen
}
