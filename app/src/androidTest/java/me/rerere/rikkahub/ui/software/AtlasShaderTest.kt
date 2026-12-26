package me.rerere.rikkahub.ui.software

import android.os.Build
import androidx.compose.ui.graphics.Color
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyPlane
import me.rerere.rikkahub.ui.pages.software.universe.discAtmosphere
import org.junit.Test

class AtlasShaderTest {
    @Test fun shaderCompilesOnSupportedAndroid() {
        if (Build.VERSION.SDK_INT >= 33) {
            checkNotNull(discAtmosphere(GalaxyPlane("g0"), Color.Blue, true))
        }
    }
}
