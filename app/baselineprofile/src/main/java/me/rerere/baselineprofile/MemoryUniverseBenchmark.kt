package me.rerere.baselineprofile

import android.content.Intent
import android.util.Log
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

    @Test
    fun p12EventStatic1000Atoms() = p12EventBenchmark(1_000, animate = false)

    @Test
    fun p12EventStatic5000Atoms() = p12EventBenchmark(5_000, animate = false)

    @Test
    fun p12EventAnimation1000Atoms() = p12EventBenchmark(1_000, animate = true)

    @Test
    fun p12EventAnimation5000Atoms() = p12EventBenchmark(5_000, animate = true)

    @Test
    fun p13CpuMetrics100Atoms() = p13CpuMetrics(100)

    @Test
    fun p13CpuMetrics1000Atoms() = p13CpuMetrics(1_000)

    @Test
    fun p13CpuMetrics5000Atoms() = p13CpuMetrics(5_000)

    @Test
    fun p8ScaleEvidenceScreenshots() {
        val packageName =
            InstrumentationRegistry.getArguments().getString("targetAppId")
                ?: error("targetAppId not passed as instrumentation runner arg")

        rule.measureRepeated(
            packageName = packageName,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = 1,
            setupBlock = {
                device.executeShellCommand("mkdir -p /sdcard/Download/InfoSET-native-preview")
            },
            measureBlock = {
                for (count in listOf(100, 1_000, 5_000)) {
                    pressHome()
                    startActivityAndWait(
                        benchmarkIntent(
                            packageName = packageName,
                            atomCount = count,
                            prepareOnly = true,
                            useV2 = true,
                            startArchive = true,
                        )
                    )
                    checkNotNull(
                        device.wait(
                            Until.findObject(By.res("memory.benchmark.prepared")),
                            30_000,
                        )
                    ) {
                        "P8 screenshot fixture did not prepare for " + count
                    }
                    pressHome()
                    startActivityAndWait(
                        benchmarkIntent(
                            packageName = packageName,
                            atomCount = count,
                            prepareOnly = false,
                            useV2 = true,
                        )
                    )
                    checkNotNull(
                        device.wait(
                            Until.findObject(By.res("memory.galaxy.canvas")),
                            20_000,
                        )
                    )
                    Thread.sleep(350)
                    device.executeShellCommand(
                        "screencap -p /sdcard/Download/InfoSET-native-preview/" +
                            "InfoSET-Memory-P8-" +
                            count +
                            "-atoms.png"
                    )
                }
            },
        )
    }

    @Test
    fun p10Archive5000Atoms() {
        val packageName =
            InstrumentationRegistry.getArguments().getString("targetAppId")
                ?: error("targetAppId not passed as instrumentation runner arg")

        rule.measureRepeated(
            packageName = packageName,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = 1,
            setupBlock = {
                pressHome()
                startActivityAndWait(
                    benchmarkIntent(
                        packageName = packageName,
                        atomCount = 5_000,
                        prepareOnly = true,
                        useV2 = true,
                    )
                )
                checkNotNull(
                    device.wait(
                        Until.findObject(By.res("memory.benchmark.prepared")),
                        30_000,
                    )
                )
                pressHome()
            },
            measureBlock = {
                val firstStart = System.nanoTime()
                startActivityAndWait(
                    benchmarkIntent(
                        packageName = packageName,
                        atomCount = 5_000,
                        prepareOnly = false,
                        useV2 = true,
                        startArchive = true,
                    )
                )
                val archive =
                    checkNotNull(
                        device.wait(
                            Until.findObject(By.res("memory.archive.list")),
                            30_000,
                        )
                    )
                val firstListMs = (System.nanoTime() - firstStart) / 1_000_000.0
                val bounds = archive.visibleBounds

                // Filters are in the first lazy row. Select before scrolling it off screen.
                checkNotNull(
                    device.wait(
                        Until.findObject(By.res("memory.archive.filter/by_galaxy")),
                        10_000,
                    )
                ).click()
                device.waitForIdle()

                device.swipe(
                    bounds.centerX(),
                    bounds.bottom - bounds.height() / 5,
                    bounds.centerX(),
                    bounds.top + bounds.height() / 5,
                    36,
                )
                device.waitForIdle()

                checkNotNull(
                    device.wait(
                        Until.findObject(By.res("memory.archive.search.open")),
                        10_000,
                    )
                ).click()
                device.waitForIdle()

                val search =
                    checkNotNull(
                        device.wait(
                            Until.findObject(By.res("memory.archive.search")),
                            10_000,
                        )
                    )
                search.click()
                val searchStart = System.nanoTime()
                search.text = "Benchmark synthetic atom 4999"
                // The query itself is visible immediately. Measure the matching fixture row.
                checkNotNull(
                    device.wait(
                        Until.findObject(By.res("memory.archive.atom/bench:5000:atom:4999")),
                        10_000,
                    )
                ) { "Expected the archive row for benchmark atom 4999" }
                val searchMs = (System.nanoTime() - searchStart) / 1_000_000.0
                checkNotNull(
                    device.wait(
                        Until.findObject(By.textContains("Benchmark synthetic atom 4999 · sector")),
                        10_000,
                    )
                ) { "Expected the matching statement, not just the search field" }

                val fingerprint =
                    device.executeShellCommand("getprop ro.build.fingerprint")
                        .trim()
                        .replace("\n", " ")
                val evidence =
                    "environment=API35_x86_64_pixel_6_swiftshader atoms=5000 " +
                        "first_list_ready_ms=" + "%.3f".format(firstListMs) +
                        " search_latency_ms=" + "%.3f".format(searchMs) +
                        " fingerprint=" + fingerprint
                Log.i("P10ArchivePerf", evidence)
                println("P10_ARCHIVE_PERF " + evidence)
            },
        )
    }

    @Test
    fun p8OverviewStateEvidenceScreenshots() {
        val packageName =
            InstrumentationRegistry.getArguments().getString("targetAppId")
                ?: error("targetAppId not passed as instrumentation runner arg")

        rule.measureRepeated(
            packageName = packageName,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = 1,
            setupBlock = {
                device.executeShellCommand("mkdir -p /sdcard/Download/InfoSET-native-preview")
                device.executeShellCommand("settings put system font_scale 1.0")
            },
            measureBlock = {
                fun startEvidence() {
                    startActivityAndWait(
                        benchmarkIntent(
                            packageName = packageName,
                            atomCount = 100,
                            prepareOnly = false,
                            useV2 = true,
                            p8Evidence = true,
                        )
                    )
                    checkNotNull(
                        device.wait(
                            Until.findObject(By.res("memory.galaxy.canvas")),
                            20_000,
                        )
                    )
                    Thread.sleep(350)
                    device.waitForIdle()
                }

                fun capture(name: String) {
                    device.executeShellCommand(
                        "screencap -p /sdcard/Download/InfoSET-native-preview/InfoSET-" +
                            name +
                            ".png"
                    )
                }

                pressHome()
                startActivityAndWait(
                    benchmarkIntent(
                        packageName = packageName,
                        atomCount = 100,
                        prepareOnly = true,
                        useV2 = true,
                        p8Evidence = true,
                    )
                )
                checkNotNull(
                    device.wait(
                        Until.findObject(By.res("memory.benchmark.prepared")),
                        30_000,
                    )
                )

                pressHome()
                startEvidence()
                checkNotNull(
                    device.wait(
                        Until.findObject(By.res("memory.universe.review.count")),
                        10_000,
                    )
                ) {
                    "P8 REVIEW count evidence was not reachable"
                }
                val specialNames =
                    listOf(
                        "Memory-P8-12-galaxy-300-drifting",
                        "Memory-P8-current-focus-near-field",
                        "Memory-P8-dormant-far",
                        "Memory-P8-ring-galaxy",
                        "Memory-P8-tidal-bridge",
                        "Memory-P8-review-only-drifting",
                    )
                specialNames.forEach(::capture)

                device.executeShellCommand("settings put system font_scale 2.0")
                device.executeShellCommand("am force-stop " + packageName)
                startEvidence()
                capture("Memory-P8-font-200")

                device.executeShellCommand("settings put system font_scale 1.0")
                device.executeShellCommand("settings put global animator_duration_scale 0")
                device.executeShellCommand("settings put global transition_animation_scale 0")
                device.executeShellCommand("settings put global window_animation_scale 0")
                device.executeShellCommand("am force-stop " + packageName)
                startEvidence()
                capture("Memory-P8-reduced-motion")

                device.executeShellCommand("cmd uimode night yes")
                device.executeShellCommand("am force-stop " + packageName)
                startEvidence()
                capture("Memory-P8-night-host")

                device.executeShellCommand("cmd uimode night no")
                device.executeShellCommand("am force-stop " + packageName)
                startEvidence()
                capture("Memory-P8-day-host")

                device.executeShellCommand("settings put system font_scale 1.0")
            },
        )
    }

    private fun p13CpuMetrics(atomCount: Int) {
        val packageName =
            InstrumentationRegistry.getArguments().getString("targetAppId")
                ?: error("targetAppId not passed as instrumentation runner arg")

        rule.measureRepeated(
            packageName = packageName,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = 1,
            setupBlock = {
                pressHome()
                startActivityAndWait(
                    benchmarkIntent(
                        packageName = packageName,
                        atomCount = atomCount,
                        prepareOnly = true,
                        useV2 = true,
                    )
                )
                checkNotNull(
                    device.wait(
                        Until.findObject(By.res("memory.benchmark.prepared")),
                        45_000,
                    )
                ) { "P13 CPU fixture did not prepare for " + atomCount }
                pressHome()
            },
            measureBlock = {
                startActivityAndWait(
                    benchmarkIntent(
                        packageName = packageName,
                        atomCount = atomCount,
                        prepareOnly = false,
                        useV2 = true,
                        p13CpuMetrics = true,
                    )
                )
                val result =
                    checkNotNull(
                        device.wait(
                            Until.findObject(By.res("memory.benchmark.p13.metrics")),
                            if (atomCount >= 5_000) 180_000 else 90_000,
                        )
                    ) { "P13 CPU metrics missing for " + atomCount }
                val evidence = result.text
                check(evidence.contains("atoms=" + atomCount))
                Log.i("P13CpuPerf", evidence)
                println("P13_CPU_PERF " + evidence)
            },
        )
    }

    private fun p12EventBenchmark(
        atomCount: Int,
        animate: Boolean,
    ) {
        val packageName =
            InstrumentationRegistry.getArguments().getString("targetAppId")
                ?: error("targetAppId not passed as instrumentation runner arg")

        rule.measureRepeated(
            packageName = packageName,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = 1,
            setupBlock = {
                val scale = if (animate) "1" else "0"
                device.executeShellCommand("settings put global animator_duration_scale " + scale)
                device.executeShellCommand("settings put global transition_animation_scale " + scale)
                device.executeShellCommand("settings put global window_animation_scale " + scale)
                device.executeShellCommand("mkdir -p /sdcard/Download/InfoSET-native-preview")
                pressHome()
                startActivityAndWait(
                    benchmarkIntent(
                        packageName = packageName,
                        atomCount = atomCount,
                        prepareOnly = true,
                        useV2 = true,
                        p12EventHeavy = true,
                    )
                )
                checkNotNull(
                    device.wait(Until.findObject(By.res("memory.benchmark.prepared")), 30_000)
                ) { "P12 event-heavy fixture did not prepare for " + atomCount }
                pressHome()
            },
            measureBlock = {
                startActivityAndWait(
                    benchmarkIntent(
                        packageName = packageName,
                        atomCount = atomCount,
                        prepareOnly = false,
                        useV2 = true,
                        p12EventHeavy = true,
                    )
                )
                checkNotNull(
                    device.wait(Until.findObject(By.res("memory.galaxy.canvas")), 20_000)
                ) { "P12 event-heavy canvas missing for " + atomCount }
                checkNotNull(
                    device.wait(Until.findObject(By.res("memory.phenomena.recent")), 20_000)
                ) { "P12 recent phenomena entry missing for " + atomCount }
                if (animate) Thread.sleep(420) else Thread.sleep(180)
                if (atomCount == 1_000) {
                    val suffix = if (animate) "animation" else "static"
                    device.executeShellCommand(
                        "screencap -p /sdcard/Download/InfoSET-native-preview/" +
                            "InfoSET-Memory-P12-event-heavy-" + suffix + "-1000.png"
                    )
                    if (!animate) {
                        device.executeShellCommand(
                            "screencap -p /sdcard/Download/InfoSET-native-preview/" +
                                "InfoSET-Memory-P12-nebula-agsl.png"
                        )
                    }
                }
                val fingerprint =
                    device.executeShellCommand("getprop ro.build.fingerprint")
                        .trim()
                        .replace("\n", " ")
                val evidence =
                    "environment=API35_x86_64_pixel_6_swiftshader atoms=" + atomCount +
                        " events=20 nebula=4 mode=" + (if (animate) "one_animation" else "static") +
                        " fingerprint=" + fingerprint
                Log.i("P12EventPerf", evidence)
                println("P12_EVENT_PERF " + evidence)
            },
        )
    }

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
                val canvas = checkNotNull(device.wait(Until.findObject(By.res("memory.galaxy.canvas")), 15_000)) {
                    "memory galaxy canvas not found for " + atomCount + " atoms"
                }

                if (useV2) {
                    device.waitForIdle()
                    Thread.sleep(350)
                } else {
                    val bounds = canvas.visibleBounds
                    device.swipe(
                        bounds.right - bounds.width() / 5,
                        bounds.centerY(),
                        bounds.left + bounds.width() / 5,
                        bounds.centerY(),
                        40,
                    )
                    val refreshed =
                        checkNotNull(
                            device.wait(
                                Until.findObject(By.res("memory.galaxy.canvas")),
                                15_000,
                            )
                        )
                    refreshed.pinchOpen(0.35f)

                    if (enterAnyGalaxy(device, refreshed)) {
                        val focused =
                            checkNotNull(
                                device.wait(
                                    Until.findObject(By.res("memory.galaxy.canvas")),
                                    15_000,
                                )
                            )
                        val focusedBounds = focused.visibleBounds
                        device.swipe(
                            focusedBounds.left + focusedBounds.width() / 5,
                            focusedBounds.centerY(),
                            focusedBounds.right - focusedBounds.width() / 5,
                            focusedBounds.centerY(),
                            40,
                        )

                        val back = device.wait(Until.findObject(By.text("返回全部星系")), 2_000)
                            ?: device.wait(Until.findObject(By.descContains("返回全部星系")), 2_000)
                        back?.click()
                    }
                    device.waitForIdle()
                }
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
        p8Evidence: Boolean = false,
        p12EventHeavy: Boolean = false,
        startArchive: Boolean = false,
        p13CpuMetrics: Boolean = false,
    ) =
        Intent().apply {
            setClassName(packageName, "me.rerere.rikkahub.benchmark.MemoryUniverseBenchmarkActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            putExtra("atomCount", atomCount)
            putExtra("prepareOnly", prepareOnly)
            putExtra("useV2", useV2)
            putExtra("p8Evidence", p8Evidence)
            putExtra("p12EventHeavy", p12EventHeavy)
            putExtra("startArchive", startArchive)
            putExtra("p13CpuMetrics", p13CpuMetrics)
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
                val back =
                    device.wait(Until.findObject(By.text("返回全部星系")), 1_200)
                        ?: device.wait(Until.findObject(By.descContains("返回全部星系")), 1_200)
                if (
                    back != null ||
                    device.hasObject(By.descContains("单星系观察"))
                ) {
                    return true
                }
            }
        }
        return false
    }
}
