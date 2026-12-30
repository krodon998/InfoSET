package me.rerere.rikkahub.ui.software

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.ui.pages.setting.OfficialTextControls
import org.junit.Rule
import org.junit.Test
import java.io.File

class OfficialTextControlsTest {
    @get:Rule val ui=createComposeRule()
    @Test fun productionControlsDefaultChangeAndRouteRestrictions() {
        var route by mutableStateOf(ProviderSetting.OpenAI(useResponseApi=true))
        var model by mutableStateOf(Model(modelId="gpt-5.6-luna"))
        ui.setContent {
            MaterialTheme {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(20.dp)) {
                        OfficialTextControls(route,model){model=it}
                    }
                }
            }
        }
        ui.onNodeWithText("默认 · Flex").assertIsSelected()
        ui.onNodeWithText("12 小时").assertIsSelected()
        val shot=ui.onRoot().captureToImage().asAndroidBitmap()
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        File(ctx.cacheDir,"v1256-official-privacy-controls.png").outputStream().use{
            check(shot.compress(Bitmap.CompressFormat.PNG,100,it))
        }
        ui.onNodeWithText("30 分钟").performClick().assertIsSelected()
        ui.onNodeWithText("标准").performClick().assertIsSelected()
        ui.onNodeWithText("12 小时").performClick().assertIsSelected()
        ui.runOnIdle { model=Model(modelId="gpt-6.3-astra") }
        ui.onNodeWithText("Flex · 省费").assertIsNotEnabled()
        ui.onNodeWithText("12 小时").assertIsSelected()
        ui.runOnIdle { route=route.copy(useResponseApi=false) }
        ui.onNodeWithText("12 小时").assertDoesNotExist()
        ui.onNodeWithText("12 小时缓存需使用 Responses API").assertExists()
        ui.runOnIdle { route=route.copy(baseUrl="https://gateway.invalid/v1",useResponseApi=true) }
        ui.onNodeWithText("官方 API · 处理档位").assertDoesNotExist()
    }
}
