package me.rerere.rikkahub.ui.software

internal val atlasBefore: Boolean
    get() = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("atlasVariant") == "before"
