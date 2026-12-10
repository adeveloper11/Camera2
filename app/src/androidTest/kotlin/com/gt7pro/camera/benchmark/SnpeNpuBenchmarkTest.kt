package com.gt7pro.camera.benchmark

import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SnpeNpuBenchmarkTest {

    companion object {
        init {
            System.loadLibrary("gt7pro_native_pipeline")
        }
        private const val BUDGET_MS = 16.6
        private const val WARMUP_RUNS = 10
        private const val BENCHMARK_RUNS = 100
    }

    private external fun nativeInitSnpeContext(dlcPath: String, width: Int, height: Int): Long
    private external fun nativeVerifyHexagonDspRuntime(handle: Long): Boolean
    private external fun nativeBenchmarkSingle4kFrame(handle: Long): Double
    private external fun nativeReleaseSnpeContext(handle: Long)

    private var nativeHandle: Long = 0L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dlcFile = File(context.filesDir, "night_restore_int8.dlc")
        if (!dlcFile.exists()) {
            context.assets.open("models/night_restore_int8.dlc").use { input ->
                dlcFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
        nativeHandle = nativeInitSnpeContext(dlcFile.absolutePath, 3840, 2160)
        assertTrue("Failed to initialize SNPE context", nativeHandle != 0L)
        assertTrue("SNPE did not bind to Hexagon NPU (DSP) runtime", nativeVerifyHexagonDspRuntime(nativeHandle))
    }

    @Test
    fun benchmark4kFrameInferenceMeets60FpsBudget() {
        repeat(WARMUP_RUNS) {
            nativeBenchmarkSingle4kFrame(nativeHandle)
        }

        val latenciesMs = DoubleArray(BENCHMARK_RUNS)
        for (i in 0 until BENCHMARK_RUNS) {
            val startNs = SystemClock.elapsedRealtimeNanos()
            val nativeMs = nativeBenchmarkSingle4kFrame(nativeHandle)
            val endNs = SystemClock.elapsedRealtimeNanos()
            val totalMs = (endNs - startNs) / 1_000_000.0
            latenciesMs[i] = maxOf(nativeMs, totalMs)
        }

        latenciesMs.sort()
        val meanMs = latenciesMs.average()
        val p95Ms = latenciesMs[(BENCHMARK_RUNS * 0.95).toInt()]

        assertTrue("Mean latency (${"%.2f".format(meanMs)} ms) exceeded 16.6ms", meanMs <= BUDGET_MS)
        assertTrue("P95 latency (${"%.2f".format(p95Ms)} ms) exceeded 16.6ms", p95Ms <= BUDGET_MS)
    }

    @After
    fun tearDown() {
        if (nativeHandle != 0L) {
            nativeReleaseSnpeContext(nativeHandle)
            nativeHandle = 0L
        }
    }
}
