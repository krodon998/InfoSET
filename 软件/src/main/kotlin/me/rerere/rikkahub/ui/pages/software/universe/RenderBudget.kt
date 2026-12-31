package me.rerere.rikkahub.ui.pages.software.universe

data class RenderBudget(
    val maxVisibleStars: Int,
    val maxHalos: Int,
    val maxDust: Int,
    val maxLines: Int,
    val frameCap: Int,
    val useOverviewImpostors: Boolean,
    val simplifiedForJank: Boolean,
    val eventAnimationAllowed: Boolean = true,
    val maxAnimatedPhenomena: Int = 1,
    val nebulaDetail: Int = 2,
    val particleTrailDetail: Int = 2,
)

object RenderBudgetPolicy {
    fun forScene(
        totalAtomCount: Int,
        focused: Boolean,
        lowGpu: Boolean,
        thermalSevere: Boolean,
        jankDegraded: Boolean,
    ): RenderBudget {
        val base =
            when {
                totalAtomCount <= 100 ->
                    RenderBudget(
                        maxVisibleStars = Int.MAX_VALUE,
                        maxHalos = 60,
                        maxDust = 1_500,
                        maxLines = 150,
                        frameCap = 60,
                        useOverviewImpostors = false,
                        simplifiedForJank = false,
                    )
                totalAtomCount <= 1_000 ->
                    RenderBudget(
                        maxVisibleStars = if (focused) Int.MAX_VALUE else 600,
                        maxHalos = 120,
                        maxDust = 2_500,
                        maxLines = if (focused) 300 else 8,
                        frameCap = 60,
                        useOverviewImpostors = false,
                        simplifiedForJank = false,
                    )
                else ->
                    RenderBudget(
                        maxVisibleStars = if (focused) 1_500 else 800,
                        maxHalos = 160,
                        maxDust = 3_000,
                        maxLines = if (focused) 200 else 8,
                        frameCap = 60,
                        useOverviewImpostors = false,
                        simplifiedForJank = false,
                    )
            }

        var stars = base.maxVisibleStars
        var halos = base.maxHalos
        var dust = base.maxDust
        var lines = base.maxLines
        var frameCap = base.frameCap
        var impostors = base.useOverviewImpostors
        var eventAnimationAllowed = true
        var maxAnimatedPhenomena = 1
        var nebulaDetail = 2
        var particleTrailDetail = 2

        if (lowGpu) {
            halos = (halos * 0.5f).toInt().coerceAtLeast(1)
            nebulaDetail = 0
            particleTrailDetail = 0
        }
        if (thermalSevere) {
            eventAnimationAllowed = false
            maxAnimatedPhenomena = 0
            nebulaDetail = 0
            particleTrailDetail = 0
            if (!focused) {
                impostors = true
            } else if (stars != Int.MAX_VALUE) {
                stars = (stars * 0.5f).toInt().coerceAtLeast(1)
            }
            frameCap = 30
        }
        if (jankDegraded) {
            halos = (halos * 0.6f).toInt().coerceAtLeast(1)
            dust = (dust * 0.6f).toInt().coerceAtLeast(1)
            lines = (lines * 0.6f).toInt().coerceAtLeast(1)
            nebulaDetail = minOf(nebulaDetail, 1)
            particleTrailDetail = minOf(particleTrailDetail, 1)
        }

        return base.copy(
            maxVisibleStars = stars,
            maxHalos = halos,
            maxDust = dust,
            maxLines = lines,
            frameCap = frameCap,
            useOverviewImpostors = impostors,
            simplifiedForJank = jankDegraded,
            eventAnimationAllowed = eventAnimationAllowed,
            maxAnimatedPhenomena = maxAnimatedPhenomena,
            nebulaDetail = nebulaDetail,
            particleTrailDetail = particleTrailDetail,
        )
    }
}
