package me.rerere.baselineprofile

import android.content.Intent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class MemoryUniverseBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun oldSky100Atoms() {
        assumeFalse(ciV2Only())
        benchmark(100, useV2 = false)
    }

    @Test
    fun oldSky1000Atoms() {
        assumeFalse(ciV2Only())
        benchmark(1_000, useV2 = false)
    }

    @Test
    fun oldSky5000Atoms() {
        assumeFalse(ciV2Only())
        benchmark(5_000, useV2 = false)
    }

    @Test
    fun newSky100Atoms() = benchmark(100, useV2 = true)

    @Test
    fun newSky1000Atoms() = benchmark(1_000, useV2 = true)

    @Test
    fun newSky5000Atoms() = benchmark(5_000, useV2 = true)

    private fun benchmark(
        atomCount: Int,
        useV2: Boolean,
    ) {
        val packageName = InstrumentationRegistry.getArguments().getString("targetAppId")
            ?: error("targetAppId not passed as instrumentation runner arg")

        rule.measureRepeated(
            packageName = packageName,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = if (ciV2Only()) 1 else 3,
            setupBlock = {
                pressHome()
                startActivityAndWait(
                    benchmarkIntent(packageName, atomCount, prepareOnly = true, useV2 = useV2)
                )
                checkNotNull(device.wait(Until.findObject(By.res("memory.benchmark.prepared")), 30_000)) {
                    "benchmark fixture did not finish preparing for " + atomCount + " atoms"
                }
                pressHome()
            },
            measureBlock = {
                startActivityAndWait(
                    benchmarkIntent(packageName, atomCount, prepareOnly = false, useV2 = useV2)
                )
                var canvas = checkNotNull(device.wait(Until.findObject(By.res("memory.galaxy.canvas")), 15_000)) {
                    "memory galaxy canvas not found for " + atomCount + " atoms"
                }

                val bounds = canvas.visibleBounds
                device.swipe(
                    bounds.right - bounds.width() / 5,
                    bounds.centerY(),
                    bounds.left + bounds.width() / 5,
                    bounds.centerY(),
                    1_000,
                )
                canvas = checkNotNull(device.findObject(By.res("memory.galaxy.canvas")))
                canvas.pinchOpen(0.35f)

                val refreshed = checkNotNull(device.findObject(By.res("memory.galaxy.canvas")))
                if (enterAnyGalaxy(device, refreshed)) {
                    val focused = checkNotNull(device.findObject(By.res("memory.galaxy.canvas")))
                    val focusedBounds = focused.visibleBounds
                    device.swipe(
                        focusedBounds.left + focusedBounds.width() / 5,
                        focusedBounds.centerY(),
                        focusedBounds.right - focusedBounds.width() / 5,
                        focusedBounds.centerY(),
                        1_000,
                    )

                    val back = device.wait(Until.findObject(By.text("返回全部星系")), 2_000)
                        ?: device.wait(Until.findObject(By.descContains("返回全部星系")), 2_000)
                    back?.click()
                }
                device.waitForIdle()
            },
        )
    }

    private fun ciV2Only(): Boolean =
        InstrumentationRegistry.getArguments().getString("p7CiV2Only") == "true"

    private fun benchmarkIntent(
        packageName: String,
        atomCount: Int,
        prepareOnly: Boolean,
        useV2: Boolean,
    ) =
        Intent().apply {
            setClassName(packageName, "me.rerere.rikkahub.benchmark.MemoryUniverseBenchmarkActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            putExtra("atomCount", atomCount)
            putExtra("prepareOnly", prepareOnly)
            putExtra("useV2", useV2)
        }

    private fun enterAnyGalaxy(device: UiDevice, canvas: UiObject2): Boolean {
        val b = canvas.visibleBounds
        val xs = listOf(0.25f, 0.4f, 0.55f, 0.7f, 0.82f)
        val ys = listOf(0.28f, 0.42f, 0.56f, 0.7f)
        for (yf in ys) {
            for (xf in xs) {
                device.click(
                    b.left + (b.width() * xf).toInt(),
                    b.top + (b.height() * yf).toInt(),
                )
                Thread.sleep(120)
                if (
                    device.hasObject(By.descContains("单星系观察")) ||
                    device.hasObject(By.text("返回全部星系")) ||
                    device.hasObject(By.descContains("返回全部星系"))
                ) {
                    return true
                }
            }
        }
        return false
    }
}
