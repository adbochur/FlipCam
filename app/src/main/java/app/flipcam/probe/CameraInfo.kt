package app.flipcam.probe

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.PowerManager
import android.util.Size
import android.view.Surface

object CameraInfo {

    fun report(context: Context, out: StringBuilder) {
        val manager = context.getSystemService(CameraManager::class.java)
        out.appendLine("== Device ==")
        out.appendLine("${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        out.appendLine("Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT}")
        out.appendLine("Hardware ${Build.HARDWARE}, build ${Build.DISPLAY}")
        out.appendLine("Thermal status ${thermal(context)}")

        out.appendLine()
        out.appendLine("== What the phone claims ==")
        val feature = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_CONCURRENT)
        out.appendLine("FEATURE_CAMERA_CONCURRENT: $feature")
        attempt(out, "getConcurrentCameraIds") {
            out.appendLine("getConcurrentCameraIds: ${manager.concurrentCameraIds}")
        }
        attempt(out, "cameraIdList") {
            out.appendLine("cameraIdList: ${manager.cameraIdList.toList()}")
            for (id in manager.cameraIdList) camera(manager, id, out)
        }
    }

    fun thermal(context: Context): Int =
        context.getSystemService(PowerManager::class.java).currentThermalStatus

    /** First camera id with the given LENS_FACING value, or null. */
    fun idFacing(manager: CameraManager, facing: Int): String? = manager.cameraIdList.firstOrNull {
        manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing
    }

    private fun camera(manager: CameraManager, id: String, out: StringBuilder) = attempt(out, "camera $id") {
        val c = manager.getCameraCharacteristics(id)
        out.appendLine()
        val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
            CameraMetadata.LENS_FACING_BACK -> "back"
            CameraMetadata.LENS_FACING_FRONT -> "front"
            else -> "external"
        }
        out.appendLine("== Camera $id ($facing) ==")
        val level = when (val l = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "unknown($l)"
        }
        out.appendLine("Hardware level: $level")
        out.appendLine("Sensor orientation: ${c.get(CameraCharacteristics.SENSOR_ORIENTATION)}")
        val source = when (val s = c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)) {
            CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME -> "REALTIME"
            CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_UNKNOWN -> "UNKNOWN"
            else -> "$s"
        }
        out.appendLine("Timestamp source: $source")
        out.appendLine("Capabilities: ${c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList()}")
        out.appendLine("Physical ids: ${c.physicalCameraIds}")
        out.appendLine("AE FPS ranges: ${c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList()}")
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return@attempt
        val sizes: Array<Size> = map.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
        out.appendLine("SurfaceTexture sizes: ${sizes.joinToString(" ")}")
        for (size in listOf(Size(1920, 1080), Size(1280, 720))) {
            if (size in sizes) {
                val ns = map.getOutputMinFrameDuration(SurfaceTexture::class.java, size)
                out.appendLine("Min frame duration $size: ${ns / 1_000_000.0} ms")
            } else {
                out.appendLine("Size $size: NOT SUPPORTED")
            }
        }
    }

    /**
     * Asks the framework whether this pair of session setups is supported together. It only
     * answers for ids listed by getConcurrentCameraIds and throws otherwise.
     */
    @SuppressLint("MissingPermission") // Only called after CAMERA is granted; errors are caught.
    fun claimedSessionSupport(
        manager: CameraManager,
        ids: List<String>,
        size: Size,
        out: StringBuilder,
    ) {
        val textures = ids.map { SurfaceTexture(false).apply { setDefaultBufferSize(size.width, size.height) } }
        val surfaces = textures.map { Surface(it) }
        try {
            val configs = ids.mapIndexed { i, id ->
                id to SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(OutputConfiguration(surfaces[i])),
                    { it.run() },
                    object : android.hardware.camera2.CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: android.hardware.camera2.CameraCaptureSession) {}
                        override fun onConfigureFailed(s: android.hardware.camera2.CameraCaptureSession) {}
                    },
                )
            }.toMap()
            out.appendLine(
                "isConcurrentSessionConfigurationSupported $size: " +
                    manager.isConcurrentSessionConfigurationSupported(configs),
            )
        } catch (e: Exception) {
            out.appendLine("isConcurrentSessionConfigurationSupported $size: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            surfaces.forEach { it.release() }
            textures.forEach { it.release() }
        }
    }

    fun errorName(code: Int): String = when (code) {
        CameraDevice.StateCallback.ERROR_CAMERA_IN_USE -> "ERROR_CAMERA_IN_USE"
        CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> "ERROR_MAX_CAMERAS_IN_USE"
        CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> "ERROR_CAMERA_DISABLED"
        CameraDevice.StateCallback.ERROR_CAMERA_DEVICE -> "ERROR_CAMERA_DEVICE"
        CameraDevice.StateCallback.ERROR_CAMERA_SERVICE -> "ERROR_CAMERA_SERVICE"
        else -> "error $code"
    }

    private inline fun attempt(out: StringBuilder, what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            out.appendLine("$what failed: ${e.javaClass.name}: ${e.message}")
        }
    }
}
