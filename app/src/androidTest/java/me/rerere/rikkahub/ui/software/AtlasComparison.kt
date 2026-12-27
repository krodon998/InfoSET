package me.rerere.rikkahub.ui.software

// Both sides have the V29 features now. Only V33+ differences branch on baseline1246.
internal val atlasBefore: Boolean get() = false
internal val baseline1246: Boolean
    get() = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("atlasVariant") == "before"
