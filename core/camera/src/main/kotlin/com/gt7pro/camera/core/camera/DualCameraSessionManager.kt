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
    private val streamSize: Size = Size(3840, 2160),
    private val targetFps: Range<Int> = Range(60, 60)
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
        val concurrentSets = cameraManager.concurrentCameraIds
        for (cameraSet in concurrentSets) {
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
        throw IllegalStateException("Device does not expose concurrent Main + Periscope streams.")
    }

    @SuppressLint("MissingPermission")
    suspend fun startConcurrentSession(
        mainNativeSurface: Surface? = null,
        teleNativeSurface: Surface? = null
    ) {
        val (mainId, teleId) = findConcurrentWideAndTeleIds()
        verifyTimestampAlignmentSource(mainId, teleId)

        mainDevice = openCameraAsync(mainId)
        teleDevice = openCameraAsync(teleId)

        val mainTargets = listOfNotNull(mainNativeSurface ?: mainImageReader.surface)
        val teleTargets = listOfNotNull(teleNativeSurface ?: teleImageReader.surface)

        mainSession = createSessionAsync(mainDevice!!, mainTargets)
        teleSession = createSessionAsync(teleDevice!!, teleTargets)

        startSyncedRepeatingRequests(mainDevice!!, mainSession!!, mainTargets)
        startSyncedRepeatingRequests(teleDevice!!, teleSession!!, teleTargets)
    }

    private fun verifyTimestampAlignmentSource(mainId: String, teleId: String) {
        listOf(mainId, teleId).forEach { id ->
            val src = cameraManager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
            check(src == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) {
                "Camera $id does not use REALTIME timestamp source."
            }
        }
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
        val requestBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            targets.forEach { addTarget(it) }
            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, targetFps)
            set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_OFF)
            set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF)
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
        }
        session.setRepeatingRequest(requestBuilder.build(), null, callbackHandler)
    }

    override fun close() {
        mainSession?.close()
        teleSession?.close()
        mainDevice?.close()
        teleDevice?.close()
        mainImageReader.close()
        teleImageReader.close()
        callbackThread.quitSafely()
    }
}
