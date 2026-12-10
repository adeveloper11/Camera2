package com.gt7pro.camera.integration

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.gt7pro.camera.core.camera.DualCameraSessionManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class MultiCameraSyncTest {

    @get:Rule
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private lateinit var sessionManager: DualCameraSessionManager
    private val mainTimestamps = CopyOnWriteArrayList<Long>()
    private val teleTimestamps = CopyOnWriteArrayList<Long>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        sessionManager = DualCameraSessionManager(context)
    }

    @Test
    fun concurrentMainAndTeleTimestampsAlignWithin3Ms() = runBlocking {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@runBlocking

        val targetFrames = 120
        val latch = CountDownLatch(2)

        sessionManager.mainImageReader.setOnImageAvailableListener({ reader ->
            reader.acquireLatestImage()?.use { img ->
                if (mainTimestamps.size < targetFrames) {
                    mainTimestamps.add(img.timestamp)
                    if (mainTimestamps.size == targetFrames) latch.countDown()
                }
            }
        }, null)

        sessionManager.teleImageReader.setOnImageAvailableListener({ reader ->
            reader.acquireLatestImage()?.use { img ->
                if (teleTimestamps.size < targetFrames) {
                    teleTimestamps.add(img.timestamp)
                    if (teleTimestamps.size == targetFrames) latch.countDown()
                }
            }
        }, null)

        sessionManager.startConcurrentSession()

        val completed = latch.await(10, TimeUnit.SECONDS)
        assertTrue("Timed out waiting for 120 concurrent frames", completed)

        for (i in 5 until targetFrames) {
            val tsMain = mainTimestamps[i]
            val closestTele = teleTimestamps.minByOrNull { abs(it - tsMain) }!!
            val driftMs = abs(tsMain - closestTele) / 1_000_000.0
            assertTrue("Frame $i drift ${"%.2f".format(driftMs)} ms exceeded ±3.0 ms", driftMs <= 3.0)
        }
    }

    @After
    fun tearDown() {
        sessionManager.close()
    }
}
