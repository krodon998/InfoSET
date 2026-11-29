package sample.dock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import android.os.Bundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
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
    entries: List<DockEntry>,
    onActivate: (DockEntry) -> Unit,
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
                        blurRadius = OpticalSizeValue.Fixed(0.50.dp),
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
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // With two entries, half a slot at each end puts centers at thirds.
            if (entries.size == 2) Spacer(Modifier.weight(0.5f))
            entries.forEach { entry ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(52.dp).clip(RoundedCornerShape(16.dp))
                            .background(Color.White.copy(alpha = if (wallpaper != null) 0.035f else 0.58f))
                            .clickable(role = Role.Button) { onActivate(entry) }
                            .semantics { contentDescription = entry.label },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (entry == DockEntry.Drawer) {
                            Canvas(Modifier.size(24.dp)) {
                                val unit = size.minDimension / 5f
                                for (row in 0..1) for (column in 0..1) {
                                    drawRoundRect(
                                        color = Color(0xff203431),
                                        topLeft = Offset(column * 3 * unit, row * 3 * unit),
                                        size = Size(2 * unit, 2 * unit),
                                        cornerRadius = CornerRadius(unit * 0.5f),
                                    )
                                }
                            }
                        } else {
                            // The parent button owns the accessible name and action.
                            // Draw its decorative glyph without a second text semantics node.
                            val measurer = rememberTextMeasurer()
                            val style = LocalTextStyle.current.copy(color = Color(0xff203431))
                            val glyph = measurer.measure(entry.glyph, style)
                            Canvas(Modifier.fillMaxSize()) {
                                drawText(glyph, topLeft = Offset(
                                    (size.width - glyph.size.width) / 2f,
                                    (size.height - glyph.size.height) / 2f,
                                ))
                            }
                        }
                    }
                }
            }
            if (entries.size == 2) Spacer(Modifier.weight(0.5f))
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
private fun DockMaterialSample(
    requestGlass: Boolean,
    entries: List<DockEntry> = DockEntry.entries,
    onActivate: (DockEntry) -> Unit = {},
) {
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
            entries = entries,
            onActivate = onActivate,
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


private enum class DockEntry(val label: String, val glyph: String = "") {
    Chat("聊天", "聊"), Memory("记忆", "忆"), Mailbox("信箱", "信"), Settings("设置", "设"), Drawer("应用抽屉")
}

private class InfoOsSettings(val dockTransparencyPercent: Int = 50, val dockEffectStrengthPercent: Int = 50)

class DockLabActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val drawer = intent.getBooleanExtra("drawer", true)
        val apps = DockEntry.entries.filter { it != DockEntry.Drawer }
        val count = intent.getIntExtra("count", 5).coerceIn(1, if (drawer) 5 else 4)
        val entries = if (drawer) apps.take(count - 1) + DockEntry.Drawer else apps.take(count)
        setContent {
            var activated by remember { mutableStateOf("") }
            var glass by remember { mutableStateOf(false) }
            Column(Modifier.safeDrawingPadding()) {
                Row {
                    TextButton(onClick = { glass = false }) { Text("A 实色") }
                    TextButton(onClick = { glass = true }) { Text("B 折射") }
                }
                // Fixed height keeps the Dock still while checking the fake click callbacks.
                Box(Modifier.height(32.dp)) { Text(activated) }
                DockMaterialSample(glass, entries) { activated = "已打开 " + it.label }
            }
        }
    }
}
