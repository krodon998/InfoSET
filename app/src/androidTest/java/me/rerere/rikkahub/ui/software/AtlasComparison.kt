package me.rerere.rikkahub.ui.software

// Both sides have the V29 features now. Only V33+ differences branch on baseline1246.
internal val atlasBefore: Boolean get() = false
internal val baseline1246: Boolean
    get() = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("atlasVariant") == "before"

internal val atlasFollowup: Boolean
    get() = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("atlasFollowup") == "1"
internal val beforeFollowup: Boolean get() = atlasFollowup && baseline1246
