package com.proteinscan.a2waycamera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.lifecycle.LifecycleOwner
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class CameraController(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var mediaRecorder: MediaRecorder? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    private var primaryTextureView: TextureView? = null
    private var secondaryTextureView: TextureView? = null
    private var previewSize: Size? = null
    private var videoSize: Size? = null
    private var cameraId: String? = null
    private var sensorOrientation: Int = 90
    private var activeArraySize: Rect? = null
    private var hasFlashUnit: Boolean = false
    private var maxAfRegions: Int = 0
    private var maxAeRegions: Int = 0
    private var targetFpsRange: Range<Int>? = null

    private var onCameraReady: ((flashAvailable: Boolean, isFrontCamera: Boolean, torchEnabled: Boolean) -> Unit)? = null
    private var onVideoSaved: ((File) -> Unit)? = null
    private var onError: ((Exception) -> Unit)? = null
    private var outputFile: File? = null

    private var isRecordingActive = false
    private var isRecordingPaused = false

    var useFrontCamera: Boolean = false
        private set

    var torchEnabled: Boolean = false
        private set

    val isRecording: Boolean
        get() = isRecordingActive

    private val textureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            if (arePreviewSurfacesReady()) {
                openCamera()
            }
        }

        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
            configureTransforms()
        }

        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            closeCamera()
            return true
        }

        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    }

    fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        primaryTextureView: TextureView,
        secondaryTextureView: TextureView,
        onCameraReady: (flashAvailable: Boolean, isFrontCamera: Boolean, torchEnabled: Boolean) -> Unit = { _, _, _ -> }
    ) {
        this.primaryTextureView = primaryTextureView
        this.secondaryTextureView = secondaryTextureView
        this.onCameraReady = onCameraReady

        ensureBackgroundThread()
        attachTextureListeners()

        if (arePreviewSurfacesReady()) {
            openCamera()
        }
    }

    fun flipCamera(
        onCameraReady: (flashAvailable: Boolean, isFrontCamera: Boolean, torchEnabled: Boolean) -> Unit = { _, _, _ -> }
    ) {
        if (isRecordingActive) return
        useFrontCamera = !useFrontCamera
        if (useFrontCamera) {
            torchEnabled = false
        }
        this.onCameraReady = onCameraReady
        openCamera()
    }

    fun setTorchEnabled(
        enabled: Boolean,
        onCameraReady: (flashAvailable: Boolean, isFrontCamera: Boolean, torchEnabled: Boolean) -> Unit = { _, _, _ -> }
    ) {
        this.onCameraReady = onCameraReady
        if (!hasFlashUnit || useFrontCamera) {
            torchEnabled = false
            notifyCameraReady()
            return
        }

        torchEnabled = enabled
        updateRepeatingRequest()
        notifyCameraReady()
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        val primary = primaryTextureView ?: return
        val secondary = secondaryTextureView ?: return
        if (!primary.isAvailable || !secondary.isAvailable) return

        ensureBackgroundThread()
        closeCamera()

        try {
            cameraId = resolveCameraId()
            val selectedCameraId = cameraId ?: return
            val characteristics = cameraManager.getCameraCharacteristics(selectedCameraId)
            val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return

            sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            activeArraySize = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            hasFlashUnit = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true && !useFrontCamera
            maxAfRegions = characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
            maxAeRegions = characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
            targetFpsRange = pickTargetFpsRange(characteristics)
            videoSize = chooseVideoSize(map)
            previewSize = choosePreviewSize(map, videoSize ?: Size(1920, 1080))

            configureTransforms()

            cameraManager.openCamera(
                selectedCameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        createCaptureSession(includeRecorder = false)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        cameraDevice = null
                        notifyError(RuntimeException("Camera error: $error"))
                    }
                },
                backgroundHandler
            )
        } catch (e: Exception) {
            e.printStackTrace()
            notifyError(e)
        }
    }

    private fun createCaptureSession(includeRecorder: Boolean) {
        val device = cameraDevice ?: return
        val currentPreviewSize = previewSize ?: return
        val primaryTexture = primaryTextureView?.surfaceTexture ?: return
        val secondaryTexture = secondaryTextureView?.surfaceTexture ?: return

        primaryTexture.setDefaultBufferSize(currentPreviewSize.width, currentPreviewSize.height)
        secondaryTexture.setDefaultBufferSize(currentPreviewSize.width, currentPreviewSize.height)

        val primarySurface = Surface(primaryTexture)
        val secondarySurface = Surface(secondaryTexture)
        val surfaces = mutableListOf(primarySurface, secondarySurface)

        val template = if (includeRecorder) {
            CameraDevice.TEMPLATE_RECORD
        } else {
            CameraDevice.TEMPLATE_PREVIEW
        }

        try {
            previewRequestBuilder = device.createCaptureRequest(template).apply {
                addTarget(primarySurface)
                addTarget(secondarySurface)
                if (includeRecorder) {
                    mediaRecorder?.surface?.let {
                        addTarget(it)
                        surfaces.add(it)
                    }
                }
                set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                targetFpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                if (hasFlashUnit && torchEnabled) {
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                } else {
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
                set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
            }

            device.createCaptureSession(
                surfaces,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        captureSession = session
                        try {
                            val request = previewRequestBuilder?.build() ?: return
                            session.setRepeatingRequest(request, null, backgroundHandler)
                            if (includeRecorder) {
                                mediaRecorder?.start()
                                isRecordingActive = true
                                isRecordingPaused = false
                            }
                            notifyCameraReady()
                        } catch (e: Exception) {
                            e.printStackTrace()
                            notifyError(e)
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        notifyError(RuntimeException("Camera preview configuration failed"))
                    }
                },
                backgroundHandler
            )
        } catch (e: Exception) {
            e.printStackTrace()
            notifyError(e)
        }
    }

    @SuppressLint("MissingPermission")
    fun startRecording(
        outputFile: File,
        onVideoSaved: (File) -> Unit,
        onError: (Exception) -> Unit
    ) {
        if (cameraDevice == null) {
            onError(IllegalStateException("Camera is not ready"))
            return
        }

        this.outputFile = outputFile
        this.onVideoSaved = onVideoSaved
        this.onError = onError

        try {
            setUpMediaRecorder(outputFile)
            createCaptureSession(includeRecorder = true)
        } catch (e: Exception) {
            e.printStackTrace()
            releaseRecorder()
            notifyError(e)
        }
    }

    fun stopRecording() {
        if (!isRecordingActive) return

        try {
            captureSession?.stopRepeating()
            captureSession?.abortCaptures()
        } catch (_: Exception) {
        }

        val recorder = mediaRecorder
        val savedFile = outputFile

        try {
            recorder?.stop()
            if (savedFile != null) {
                onVideoSaved?.invoke(savedFile)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            savedFile?.delete()
            notifyError(RuntimeException("Video stop failed: ${e.message}", e))
        } finally {
            releaseRecorder()
            createCaptureSession(includeRecorder = false)
        }
    }

    fun pauseRecording(): Boolean {
        val recorder = mediaRecorder ?: return false
        if (!isRecordingActive || isRecordingPaused) return false
        return try {
            recorder.pause()
            isRecordingPaused = true
            true
        } catch (_: Exception) {
            false
        }
    }

    fun resumeRecording(): Boolean {
        val recorder = mediaRecorder ?: return false
        if (!isRecordingActive || !isRecordingPaused) return false
        return try {
            recorder.resume()
            isRecordingPaused = false
            true
        } catch (_: Exception) {
            false
        }
    }

    fun focusAt(textureView: TextureView, x: Float, y: Float): Boolean {
        val session = captureSession ?: return false
        val builder = previewRequestBuilder ?: return false
        val focusArea = meteringRectangleForTap(textureView, x, y) ?: return false

        return try {
            if (maxAfRegions > 0) {
                builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(focusArea))
            }
            if (maxAeRegions > 0) {
                builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(focusArea))
            }
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            session.capture(builder.build(), null, backgroundHandler)

            backgroundHandler?.postDelayed({
                try {
                    builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
                    builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                    updateRepeatingRequest()
                } catch (_: Exception) {
                }
            }, 1_000L)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun release() {
        closeCamera()
        stopBackgroundThread()
    }

    private fun releaseRecorder() {
        isRecordingActive = false
        isRecordingPaused = false
        mediaRecorder?.reset()
        mediaRecorder?.release()
        mediaRecorder = null
        outputFile = null
    }

    private fun closeCamera() {
        captureSession?.close()
        captureSession = null
        cameraDevice?.close()
        cameraDevice = null
        previewRequestBuilder = null
        releaseRecorder()
    }

    private fun ensureBackgroundThread() {
        if (backgroundThread != null) return
        backgroundThread = HandlerThread("CameraControllerThread").also { it.start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        backgroundThread?.join()
        backgroundThread = null
        backgroundHandler = null
    }

    private fun attachTextureListeners() {
        primaryTextureView?.surfaceTextureListener = textureListener
        secondaryTextureView?.surfaceTextureListener = textureListener
    }

    private fun arePreviewSurfacesReady(): Boolean {
        return primaryTextureView?.isAvailable == true && secondaryTextureView?.isAvailable == true
    }

    private fun notifyCameraReady() {
        onCameraReady?.invoke(hasFlashUnit, useFrontCamera, torchEnabled && hasFlashUnit)
    }

    private fun notifyError(exception: Exception) {
        onError?.invoke(exception)
    }

    private fun configureTransforms() {
        val currentPreviewSize = previewSize ?: return
        primaryTextureView?.let { configureTransform(it, currentPreviewSize) }
        secondaryTextureView?.let { configureTransform(it, currentPreviewSize) }
    }

    private fun configureTransform(textureView: TextureView, bufferSize: Size) {
        if (!textureView.isAvailable || textureView.width == 0 || textureView.height == 0) return

        val displayRotation = textureView.display?.rotation ?: Surface.ROTATION_0
        val matrix = Matrix()
        val viewWidth = textureView.width.toFloat()
        val viewHeight = textureView.height.toFloat()
        val viewRect = RectF(0f, 0f, viewWidth, viewHeight)
        val centerX = viewWidth / 2f
        val centerY = viewHeight / 2f
        val rotationDegrees = getPreviewRotationDegrees(displayRotation)
        val isRightAngleRotation = rotationDegrees == 90 || rotationDegrees == 270
        val bufferRect = if (isRightAngleRotation) {
            RectF(0f, 0f, bufferSize.height.toFloat(), bufferSize.width.toFloat())
        } else {
            RectF(0f, 0f, bufferSize.width.toFloat(), bufferSize.height.toFloat())
        }

        bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
        matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)

        val scale = if (isRightAngleRotation) {
            max(viewHeight / bufferSize.height.toFloat(), viewWidth / bufferSize.width.toFloat())
        } else {
            max(viewWidth / bufferSize.width.toFloat(), viewHeight / bufferSize.height.toFloat())
        }
        matrix.postScale(scale, scale, centerX, centerY)

        if (rotationDegrees == 180) {
            matrix.postRotate(180f, centerX, centerY)
        }

        if (useFrontCamera) {
            matrix.postScale(-1f, 1f, centerX, centerY)
        }

        textureView.rotation = 0f
        textureView.scaleX = 1f
        textureView.scaleY = 1f
        textureView.setTransform(matrix)
    }

    private fun meteringRectangleForTap(textureView: TextureView, x: Float, y: Float): MeteringRectangle? {
        val sensorRect = activeArraySize ?: return null
        if (textureView.width == 0 || textureView.height == 0) return null

        val currentTransform = Matrix()
        val inverse = Matrix()
        val point = floatArrayOf(x, y)
        textureView.getTransform(currentTransform)
        currentTransform.invert(inverse)
        inverse.mapPoints(point)

        val normalizedX = (point[0] / textureView.width.toFloat()).coerceIn(0f, 1f)
        val normalizedY = (point[1] / textureView.height.toFloat()).coerceIn(0f, 1f)
        val sensorX = sensorRect.left + (sensorRect.width() * normalizedX).roundToInt()
        val sensorY = sensorRect.top + (sensorRect.height() * normalizedY).roundToInt()
        val areaSize = (min(sensorRect.width(), sensorRect.height()) * 0.12f).roundToInt().coerceAtLeast(80)
        val halfArea = areaSize / 2
        val left = (sensorX - halfArea).coerceIn(sensorRect.left, sensorRect.right - areaSize)
        val top = (sensorY - halfArea).coerceIn(sensorRect.top, sensorRect.bottom - areaSize)

        return MeteringRectangle(left, top, areaSize, areaSize, MeteringRectangle.METERING_WEIGHT_MAX)
    }

    private fun getPreviewRotationDegrees(displayRotation: Int): Int {
        val deviceDegrees = when (displayRotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }

        return if (useFrontCamera) {
            (sensorOrientation + deviceDegrees) % 360
        } else {
            (sensorOrientation - deviceDegrees + 360) % 360
        }
    }

    private fun resolveCameraId(): String? {
        val targetLensFacing = if (useFrontCamera) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }

        return cameraManager.cameraIdList.firstOrNull { id ->
            val characteristics = cameraManager.getCameraCharacteristics(id)
            characteristics.get(CameraCharacteristics.LENS_FACING) == targetLensFacing
        } ?: cameraManager.cameraIdList.firstOrNull()
    }

    private fun pickTargetFpsRange(characteristics: CameraCharacteristics): Range<Int>? {
        val ranges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return null
        return ranges
            .sortedWith(compareByDescending<Range<Int>> { it.upper }.thenByDescending { it.lower })
            .firstOrNull { it.upper >= 30 }
    }

    private fun chooseVideoSize(map: StreamConfigurationMap): Size {
        val sizes = map.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty()
        val fullHd = sizes.firstOrNull { it.width == 1920 && it.height == 1080 }
        if (fullHd != null) return fullHd

        val hd = sizes.firstOrNull { it.width == 1280 && it.height == 720 }
        if (hd != null) return hd

        return sizes.maxByOrNull { it.width * it.height } ?: Size(1280, 720)
    }

    private fun choosePreviewSize(map: StreamConfigurationMap, targetVideoSize: Size): Size {
        val sizes = map.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        val preferred = sizes.firstOrNull { it.width == 1280 && it.height == 720 }
        if (preferred != null) return preferred

        val sameAspect = sizes
            .filter { it.width * targetVideoSize.height == it.height * targetVideoSize.width }
            .maxByOrNull { it.width * it.height }
        if (sameAspect != null) return sameAspect

        return sizes.maxByOrNull { it.width * it.height } ?: Size(1280, 720)
    }

    private fun setUpMediaRecorder(outputFile: File) {
        val selectedVideoSize = videoSize ?: Size(1920, 1080)
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        recorder.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(outputFile.absolutePath)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setVideoEncodingBitRate(calculateBitrate(selectedVideoSize))
            setVideoFrameRate(30)
            setVideoSize(selectedVideoSize.width, selectedVideoSize.height)
            setAudioEncodingBitRate(128_000)
            setAudioSamplingRate(44_100)
            setOrientationHint(calculateOrientationHint())
            prepare()
        }

        mediaRecorder = recorder
    }

    private fun calculateBitrate(size: Size): Int {
        val pixels = size.width * size.height
        return when {
            pixels >= 1920 * 1080 -> 16_000_000
            pixels >= 1280 * 720 -> 10_000_000
            else -> 6_000_000
        }
    }

    private fun calculateOrientationHint(): Int {
        val rotation = primaryTextureView?.display?.rotation ?: Surface.ROTATION_0
        val deviceDegrees = when (rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }

        return if (useFrontCamera) {
            (sensorOrientation + deviceDegrees) % 360
        } else {
            (sensorOrientation - deviceDegrees + 360) % 360
        }
    }

    private fun updateRepeatingRequest() {
        val session = captureSession ?: return
        val builder = previewRequestBuilder ?: return

        if (hasFlashUnit && torchEnabled) {
            builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
        } else {
            builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
        }

        try {
            session.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
