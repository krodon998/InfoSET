package sample.dock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import android.os.Bundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.animation.ValueAnimator
import android.app.UiModeManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.material3.material3
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
@Composable
private fun DesktopDock(
    settings: InfoOsSettings,
    onOpenDrawer: () -> Unit,
    onOpenSurface: (InfoSetSurface) -> Unit,
    modifier: Modifier = Modifier,
    solidSample: Boolean = false,
    wallpaper: HazeState? = null,
) {
    val dockShape = RoundedCornerShape(28.dp)
    val material = if (wallpaper != null) {
        val base = GlassStyle.clear.material3(containerColor = Color.Transparent, tint = Color.White.copy(alpha = 0.012f))
        val style = remember(base, dockShape) {
            base.then {
                optics {
                    copy(
                        blurRadius = OpticalSizeValue.Fixed(0.75.dp),
                        refractionStrength = 0.85f,
                        refractionDisplacement = 18.dp,
                    )
                }
                specularIntensity(0.36f)
                ambientResponse(0.07f)
                chromaticAberrationStrength(0f)
                shape(dockShape)
            }
        }
        Modifier.clip(dockShape).hazeGlass(input = HazeInput.Sources(wallpaper), style = style)
    } else Modifier
    Surface(
        modifier = modifier.fillMaxWidth().then(material),
        shape = dockShape,
        color = when {
            wallpaper != null -> Color.Transparent
            solidSample -> Color.White
            else -> Color.White.copy(
                alpha = (1f - settings.dockTransparencyPercent / 100f).coerceIn(0.12f, 0.92f)
            )
        },
        tonalElevation = if (settings.dockEffectStrengthPercent > 50) 8.dp else 2.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (settings.dockShowsAppDrawer) DesktopTextAction("•••", onOpenDrawer)
            if (settings.dockShowsSuggestions) {
                InfoSetSurface.entries.forEach { surface ->
                    AppGlyph(
                        surface,
                        Modifier.size((52 * settings.dockScale).dp).clip(RoundedCornerShape(16.dp))
                            .background(Color.White.copy(alpha = if (wallpaper != null) 0.035f else 0.58f)).clickable { onOpenSurface(surface) }
                            .padding(8.dp),
                    )
                }
            }
        }
    }
}

// The launcher uses the original Dock parameters. Run these previews on a device to compare.
@Preview(name = "A · Solid Dock", widthDp = 400, heightDp = 180, apiLevel = 35)
@Composable
private fun SolidDockPreview() = DockMaterialSample(requestGlass = false)

@Preview(name = "B · Wallpaper refraction", widthDp = 400, heightDp = 180, apiLevel = 35)
@Composable
private fun RefractiveDockPreview() = DockMaterialSample(requestGlass = true)

@Composable
private fun DockMaterialSample(requestGlass: Boolean) {
    val wallpaper = if (requestGlass && dockSampleSupportsGlass()) rememberHazeState() else null
    Box(Modifier.fillMaxSize()) {
        // Only this synthetic wallpaper owns a source. Controls are later siblings.
        Canvas(Modifier.fillMaxSize().then(if (wallpaper != null) Modifier.hazeSource(wallpaper) else Modifier)) {
            drawRect(Color(0xFFE2EFE9))
            // Synthetic calibration bands cross both Dock edges, unlike a flat backdrop.
            // Compare where each band meets the rim in A and B; this is not a product wallpaper.
            drawLine(
                color = Color(0xFF719F9A),
                start = Offset(size.width * 0.11f, size.height * 0.29f),
                end = Offset(size.width * 0.45f, size.height * 0.71f),
                strokeWidth = size.width * 0.16f,
            )
            drawLine(
                color = Color(0xFF819CBD),
                start = Offset(size.width * 0.53f, size.height * 0.25f),
                end = Offset(size.width * 0.93f, size.height * 0.75f),
                strokeWidth = size.width * 0.13f,
            )
        }
        DesktopDock(
            settings = remember { InfoOsSettings() },
            onOpenDrawer = {},
            onOpenSurface = {},
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 18.dp).semantics {
                contentDescription = if (wallpaper == null) "Dock solid" else "Dock Haze"
            },
            solidSample = true,
            wallpaper = wallpaper,
        )
    }
}

@Composable
private fun dockSampleSupportsGlass(): Boolean {
    val view = LocalView.current
    if (Build.VERSION.SDK_INT < 33 || !view.isHardwareAccelerated) return false
    val context = LocalContext.current
    val resolver = context.contentResolver
    fun effectsAllowed(): Boolean = try {
        val contrast = if (Build.VERSION.SDK_INT >= 34) {
            context.getSystemService(UiModeManager::class.java)?.contrast ?: 1f
        } else 0f
        ValueAnimator.areAnimatorsEnabled() && contrast <= 0f &&
            Settings.Secure.getInt(resolver, "high_text_contrast_enabled", 0) == 0
    } catch (_: SecurityException) {
        false
    }

    var allowed by remember(context) { mutableStateOf(effectsAllowed()) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { allowed = effectsAllowed() }
        }
        val uris = listOf(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            Settings.Secure.getUriFor("high_text_contrast_enabled"),
            Settings.Secure.getUriFor("contrast_level"),
        )
        try {
            uris.forEach { resolver.registerContentObserver(it, false, observer) }
            allowed = effectsAllowed()
        } catch (_: SecurityException) {
            allowed = false
        }
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return allowed
}


private enum class InfoSetSurface { Chat, Memory, Mailbox, Settings }
private class InfoOsSettings(val dockTransparencyPercent:Int=50,val dockEffectStrengthPercent:Int=50,val dockShowsSuggestions:Boolean=true,val dockShowsAppDrawer:Boolean=true,val dockScale:Float=1f)
@Composable private fun DesktopTextAction(text: String, onClick: () -> Unit) {
    Text(text, Modifier.clickable(onClick = onClick).padding(4.dp))
}
@Composable private fun AppGlyph(surface: InfoSetSurface, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(listOf("聊", "忆", "信", "设")[surface.ordinal], color = Color(0xff203431))
    }
}

class DockLabActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var glass by remember { mutableStateOf(false) }
            Column(Modifier.safeDrawingPadding()) {
                Row {
                    TextButton(onClick = { glass = false }) { Text("A 实色") }
                    TextButton(onClick = { glass = true }) { Text("B 折射") }
                }
                DockMaterialSample(requestGlass = glass)
            }
        }
    }
}
