package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.Serializable

/** Optical dimensions are in dp. Older settings omit the whole record. */
@Serializable
data class GlassRecipe(
    val tint: Float = .105f,
    val blur: Float = 3.2f,
    val rim: Float = 14f,
    val displacement: Float = 17f,
    val refraction: Float = .76f,
    val fold: Float = .075f,
    val light: Float = .56f,
    val dispersion: Float = .024f,
    val saturation: Float = 1.3f,
    val edgeShadow: Float = .1f,
) {
    fun bounded() = copy(
        tint = tint.limit(.7f),
        blur = blur.limit(24f),
        rim = rim.limit(28f, 1f),
        displacement = displacement.limit(48f),
        refraction = refraction.limit(1f),
        fold = fold.limit(1f),
        light = light.limit(1f),
        dispersion = dispersion.limit(.22f),
        saturation = saturation.limit(2f),
        edgeShadow = edgeShadow.limit(.5f),
    )

    // A held lens bends more of the same backdrop. Zeroed controls stay off.
    // The transient values never enter DisplaySetting.
    internal fun pressedLens(pressure: Float): GlassRecipe {
        val t = pressure.limit(1f)
        if (t == 0f) return this
        return copy(
            tint = tint * (1f - .38f * t),
            blur = blur * (1f - .55f * t),
            displacement = displacement * (1f + .32f * t),
            light = light * (1f + .24f * t),
            dispersion = dispersion * (1f + .36f * t),
        ).bounded()
    }

    internal fun shadowFor(dark: Boolean): Float = if (dark) 0f else edgeShadow

    private fun Float.limit(high: Float, low: Float = 0f) = if (isFinite()) coerceIn(low, high) else low
}

enum class GlassSurface { Message, Rail, Composer, Lens, Menu }

@Serializable
data class GlassLab(
    val rail: GlassRecipe = GlassRecipe(),
    val composer: GlassRecipe? = null,
    val message: GlassRecipe = GlassRecipe(tint = .075f, blur = 2.6f, rim = 9f, displacement = 11f),
    val lens: GlassRecipe = GlassRecipe(.026f, .25f, 7f, 8.5f, .92f, .12f, .78f, .105f),
    val menu: GlassRecipe? = null,
    val matchComposer: Boolean = true,
) {
    fun resolve(surface: GlassSurface): GlassRecipe = when (surface) {
        GlassSurface.Message -> message
        GlassSurface.Composer -> if (matchComposer) rail else composer ?: rail
        GlassSurface.Lens -> lens
        GlassSurface.Rail -> rail
        GlassSurface.Menu -> menu ?: rail
    }.bounded()

    fun withRecipe(surface: GlassSurface, recipe: GlassRecipe): GlassLab {
        val value = recipe.bounded()
        return when (surface) {
            GlassSurface.Message -> copy(message = value)
            GlassSurface.Composer -> copy(composer = value, matchComposer = false)
            GlassSurface.Lens -> copy(lens = value)
            GlassSurface.Rail -> copy(rail = value)
            GlassSurface.Menu -> copy(menu = value)
        }
    }

    /** Copy explicitly, never while a dial is moving. The composer and menu resume following the rail. */
    fun applyToAll(source: GlassSurface): GlassLab {
        val value = resolve(source)
        return GlassLab(rail = value, message = value, lens = value)
    }

    fun reset(surface: GlassSurface): GlassLab = when (surface) {
        GlassSurface.Composer -> copy(composer = null, matchComposer = true)
        GlassSurface.Menu -> copy(menu = null)
        else -> withRecipe(surface, GlassLab().resolve(surface))
    }
}
