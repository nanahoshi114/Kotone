package com.nanahoshi.lab

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test

private const val TARGET = "com.nanahoshi.audioplayer.lab"

private fun MacrobenchmarkScope.readerJourney() {
    fun click(text: String) {
        val node = checkNotNull(device.wait(Until.findObject(By.textContains(text)), 5000)) {
            "Missing lab fixture: $text"
        }
        node.click()
    }
    click("KotoneLabTrack")
    if (!device.wait(Until.hasObject(By.desc("更多播放操作")), 1500)) {
        val rows = device.findObjects(By.textContains("KotoneLabTrack"))
        check(rows.size >= 2) { "Expected the mini player" }
        rows.maxBy { it.visibleBounds.top }.click()
    }
    check(device.wait(Until.hasObject(By.desc("更多播放操作")), 5000))
    click("LabCue")
    check(device.wait(Until.hasObject(By.desc("搜索字幕")), 5000))
    device.waitForIdle()
}

class CollectProfile {
    @get:Rule val profile = BaselineProfileRule()
    @Test fun collect() = profile.collect(packageName = TARGET) {
        pressHome()
        startActivityAndWait()
        readerJourney()
    }
}

class MeasureProfile {
    @get:Rule val benchmark = MacrobenchmarkRule()
    private fun startup(mode: StartupMode) = benchmark.measureRepeated(
        packageName = TARGET,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require),
        startupMode = mode,
        iterations = 10,
        setupBlock = { pressHome() },
    ) { startActivityAndWait() }

    @Test fun cold() = startup(StartupMode.COLD)
    @Test fun hot() = startup(StartupMode.HOT)
    @Test fun reader() = benchmark.measureRepeated(
        packageName = TARGET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require),
        iterations = 10,
        setupBlock = { killProcess(); startActivityAndWait() },
    ) { readerJourney() }
}
