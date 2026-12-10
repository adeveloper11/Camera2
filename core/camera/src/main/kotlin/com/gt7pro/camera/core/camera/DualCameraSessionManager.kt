package com.gt7pro.camera.core.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.annotation.RequiresApi
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class DualCameraSessionManager(
    context: Context,
    private val streamSize: Size = Size(1920, 1080),
    private val targetFps: Range<Int> = Range(30, 60)
) : AutoCloseable {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val cameraExecutor: Executor = Executors.newFixedThreadPool(2)
    private val callbackThread = HandlerThread("Camera2DualCallback").apply { start() }
    private val callbackHandler = Handler(callbackThread.looper)

    private var mainDevice: CameraDevice? = null
    private var teleDevice: CameraDevice? = null
    private var mainSession: CameraCaptureSession? = null
    private var teleSession: CameraCaptureSession? = null

    private val bufferUsageFlags = HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
            HardwareBuffer.USAGE_VIDEO_ENCODE

    val mainImageReader: ImageReader = ImageReader.newInstance(
        streamSize.width, streamSize.height, ImageFormat.YUV_420_888, 6, bufferUsageFlags
    )

    val teleImageReader: ImageReader = ImageReader.newInstance(
        streamSize.width, streamSize.height, ImageFormat.YUV_420_888, 6, bufferUsageFlags
    )

    fun findConcurrentWideAndTeleIds(): Pair<String, String> {
        for (cameraSet in cameraManager.concurrentCameraIds) {
            var wideId: String? = null
            var teleId: String? = null
            for (id in cameraSet) {
                val chars = cameraManager.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
                val minFocal = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull() ?: continue
                if (minFocal < 9.0f) wideId = id
                else if (minFocal >= 14.0f) teleId = id
            }
            if (wideId != null && teleId != null) return Pair(wideId, teleId)
        }
        throw IllegalStateException("Concurrent rear pair not exposed; using primary rear camera.")
    }

    private fun findPrimaryBackCameraId(): String {
        for (id in cameraManager.cameraIdList) {
            val chars = cameraManager.getCameraCharacteristics(id)
            if (chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
                return id
            }
        }
        throw IllegalStateException("No rear camera found on device.")
    }

    @SuppressLint("MissingPermission")
    suspend fun startConcurrentSession(
        mainNativeSurface: Surface? = null,
        teleNativeSurface: Surface? = null
    ) {
        try {
            val (mainId, teleId) = findConcurrentWideAndTeleIds()
            mainDevice = openCameraAsync(mainId)
            teleDevice = openCameraAsync(teleId)

            val mainTargets = listOfNotNull(mainNativeSurface ?: mainImageReader.surface)
            val teleTargets = listOfNotNull(teleNativeSurface ?: teleImageReader.surface)

            mainSession = createSessionAsync(mainDevice!!, mainTargets)
            teleSession = createSessionAsync(teleDevice!!, teleTargets)

            startSyncedRepeatingRequests(mainDevice!!, mainSession!!, mainTargets)
            startSyncedRepeatingRequests(teleDevice!!, teleSession!!, teleTargets)
        } catch (e: Exception) {
            Log.w("DualCamera", "Concurrent dual-cam unavailable (${e.message}), falling back to primary rear.")
            closeSessionsOnly()
            startSingleBackCamera(mainNativeSurface ?: mainImageReader.surface)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun startSingleBackCamera(targetSurface: Surface) {
        val backId = findPrimaryBackCameraId()
        mainDevice = openCameraAsync(backId)
        val targets = listOf(targetSurface)
        mainSession = createSessionAsync(mainDevice!!, targets)
        startSyncedRepeatingRequests(mainDevice!!, mainSession!!, targets)
    }

    @SuppressLint("MissingPermission")
    private suspend fun openCameraAsync(cameraId: String): CameraDevice =
        suspendCancellableCoroutine { cont ->
            cameraManager.openCamera(cameraId, cameraExecutor, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (cont.isActive) cont.resume(camera)
                }
                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (cont.isActive) cont.resumeWithException(RuntimeException("Camera $cameraId disconnected"))
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (cont.isActive) cont.resumeWithException(RuntimeException("Camera $cameraId error: $error"))
                }
            })
        }

    private suspend fun createSessionAsync(
        device: CameraDevice,
        targets: List<Surface>
    ): CameraCaptureSession = suspendCancellableCoroutine { cont ->
        val outputConfigs = targets.map { OutputConfiguration(it) }
        val sessionConfig = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            outputConfigs,
            cameraExecutor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cont.isActive) cont.resume(session)
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (cont.isActive) cont.resumeWithException(RuntimeException("Session config failed for ${device.id}"))
                }
            }
        )
        device.createCaptureSession(sessionConfig)
    }

    private fun startSyncedRepeatingRequests(
        device: CameraDevice,
        session: CameraCaptureSession,
        targets: List<Surface>
    ) {
        val requestBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            targets.forEach { addTarget(it) }
            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
        }
        session.setRepeatingRequest(requestBuilder.build(), null, callbackHandler)
    }

    private fun closeSessionsOnly() {
        mainSession?.close()
        teleSession?.close()
        mainDevice?.close()
        teleDevice?.close()
        mainSession = null
        teleSession = null
        mainDevice = null
        teleDevice = null
    }

    override fun close() {
        closeSessionsOnly()
        mainImageReader.close()
        teleImageReader.close()
        callbackThread.quitSafely()
    }
}
