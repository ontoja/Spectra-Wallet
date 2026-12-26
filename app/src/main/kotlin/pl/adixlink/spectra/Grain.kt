package pl.adixlink.spectra

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import java.nio.ByteOrder
import kotlin.math.abs

class Grain(val samples: ShortArray, val light: Float)

interface GrainSource {
    fun start(onGrain: (Grain) -> Unit, onFail: () -> Unit)
    fun stop()
}

class CameraGrain(context: Context) : GrainSource {
    private val manager = context.getSystemService(CameraManager::class.java)
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var reader: ImageReader? = null
    private var heard = false
    private var raw = true
    private var round = 0

    override fun start(onGrain: (Grain) -> Unit, onFail: () -> Unit) {
        stop()
        val worker = HandlerThread("grain").apply { start() }
        thread = worker
        handler = Handler(worker.looper).also { it.post { open(onGrain, onFail) } }
    }

    override fun stop() {
        val worker = thread ?: return
        handler?.post {
            close()
            worker.quitSafely()
        }
        thread = null
        handler = null
    }

    private fun close() {
        round++
        device?.close()
        device = null
        reader?.close()
        reader = null
    }

    @SuppressLint("MissingPermission")
    private fun open(onGrain: (Grain) -> Unit, onFail: () -> Unit) {
        close()
        heard = false
        val mine = round
        val post = handler ?: return
        try {
            val id = manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_BACK } ?: return onFail()
            val traits = manager.getCameraCharacteristics(id)
            val shape = shape(traits) ?: return onFail()
            val images = ImageReader.newInstance(shape.size.width, shape.size.height, shape.format, 3)
            reader = images
            images.setOnImageAvailableListener({ from ->
                val grain = runCatching { from.acquireLatestImage()?.use { read(it, shape) } }.getOrNull() ?: return@setOnImageAvailableListener
                heard = true
                if (mine == round) onGrain(grain)
            }, post)
            val again = {
                if (mine == round) {
                    if (raw) {
                        raw = false
                        open(onGrain, onFail)
                    } else {
                        close()
                        onFail()
                    }
                }
            }
            manager.openCamera(id, { post.post(it) }, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (mine != round) return camera.close()
                    device = camera
                    try {
                        connect(camera, images, traits, again)
                    } catch (_: CameraAccessException) {
                        again()
                    } catch (_: IllegalArgumentException) {
                        again()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (mine == round) onFail()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    again()
                }
            })
            post.postDelayed({ if (!heard) again() }, SILENCE_MILLIS)
        } catch (_: CameraAccessException) {
            onFail()
        } catch (_: SecurityException) {
            onFail()
        } catch (_: IllegalArgumentException) {
            onFail()
        }
    }

    private fun connect(camera: CameraDevice, images: ImageReader, traits: CameraCharacteristics, again: () -> Unit) {
        val post = handler ?: return
        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(images.surface)
            blind(this, traits)
        }.build()
        camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(images.surface)), { post.post(it) }, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                try {
                    session.setRepeatingRequest(request, null, post)
                } catch (_: CameraAccessException) {
                    again()
                } catch (_: IllegalStateException) {
                    again()
                }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) = again()
        }))
    }

    private fun blind(request: CaptureRequest.Builder, traits: CameraCharacteristics) {
        val able = traits.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        val gain = traits.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val time = traits.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in able && gain != null && time != null) {
            request.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            request.set(CaptureRequest.SENSOR_SENSITIVITY, gain.upper)
            request.set(CaptureRequest.SENSOR_EXPOSURE_TIME, time.clamp(EXPOSURE_NANOS))
        }
        if (CameraMetadata.NOISE_REDUCTION_MODE_OFF in (traits.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf())) {
            request.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF)
        }
        if (CameraMetadata.EDGE_MODE_OFF in (traits.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf())) {
            request.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF)
        }
        request.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
    }

    private class Shape(val format: Int, val size: Size, val floor: Int, val ceiling: Int, val dark: Float)

    private fun shape(traits: CameraCharacteristics): Shape? {
        val map = traits.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
        val able = traits.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        val white = traits.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL)
        val black = traits.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)
        if (raw && CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW in able && white != null && black != null) {
            map.getOutputSizes(ImageFormat.RAW_SENSOR)?.minByOrNull { it.width * it.height }?.let {
                return Shape(ImageFormat.RAW_SENSOR, it, black.getOffsetForIndex(0, 0), white, RAW_DARK)
            }
        }
        raw = false
        val size = map.getOutputSizes(ImageFormat.YUV_420_888)?.minByOrNull { abs(it.width * it.height - PLAIN_PIXELS) } ?: return null
        return Shape(ImageFormat.YUV_420_888, size, 0, 255, PLAIN_DARK)
    }

    private fun read(image: Image, shape: Shape): Grain {
        val plane = image.planes[0]
        val buffer = plane.buffer.order(ByteOrder.nativeOrder())
        val samples = ShortArray(SIDE * SIDE)
        var sum = 0L
        for (row in 0 until SIDE) {
            val start = row * image.height / SIDE * plane.rowStride
            for (column in 0 until SIDE) {
                val at = start + column * image.width / SIDE * plane.pixelStride
                val value = if (shape.format == ImageFormat.RAW_SENSOR) buffer.getShort(at).toInt() and 0xFFFF else buffer.get(at).toInt() and 0xFF
                samples[row * SIDE + column] = value.toShort()
                sum += value
            }
        }
        val mean = (sum.toFloat() / samples.size - shape.floor) / (shape.ceiling - shape.floor)
        return Grain(samples, (mean / shape.dark).coerceAtLeast(0f))
    }

    companion object {
        const val SIDE = 256
        private const val EXPOSURE_NANOS = 33_000_000L
        private const val PLAIN_PIXELS = 1280 * 720
        private const val RAW_DARK = 0.07f
        private const val PLAIN_DARK = 0.18f
        private const val SILENCE_MILLIS = 3_000L
    }
}
