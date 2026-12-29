package app.flipcam.probe

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Range
import android.util.Size
import android.view.Surface
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Opens two cameras and streams both into OpenGL textures, the same way the real recorder
 * will consume them, then counts the frames that actually arrive. Blocking; call it off the
 * main thread. CAMERA permission must already be granted.
 */
class ConcurrentTest(
    context: Context,
    /** Ids in the order they are opened. */
    private val ids: List<String>,
    private val size: Size,
    private val seconds: Int,
    private val isCancelled: () -> Boolean,
    private val progress: (String) -> Unit,
) {
    class Result(val stats: List<StreamStats>, val errors: List<String>, val log: List<String>, val cancelled: Boolean)

    private val manager = context.getSystemService(CameraManager::class.java)
    private val glThread = HandlerThread("probe-gl")
    private val cameraThread = HandlerThread("probe-camera")
    private lateinit var gl: Handler
    private lateinit var camera: Handler

    private val errors = ArrayList<String>()
    private val log = ArrayList<String>()
    private var startMs = 0L

    @Volatile private var counting = false
    @Volatile private var closing = false

    private class Stream(val id: String) {
        var texture: SurfaceTexture? = null
        var surface: Surface? = null
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var textureName = 0

        // Written on the GL thread only.
        var frames = 0
        var lastNs = 0L
        var maxGapNs = 0L
        var firstSensorNs = 0L
        var lastSensorNs = 0L

        // Written on the camera thread only.
        var captured = 0
        var failed = 0
    }

    private fun note(message: String) {
        synchronized(log) { log.add("+${SystemClock.elapsedRealtime() - startMs} ms  $message") }
    }

    private fun error(message: String) {
        note("ERROR $message")
        synchronized(errors) { errors.add(message) }
    }

    fun run(): Result {
        startMs = SystemClock.elapsedRealtime()
        glThread.start()
        cameraThread.start()
        gl = Handler(glThread.looper)
        camera = Handler(cameraThread.looper)
        val streams = ids.map { Stream(it) }
        var stats = emptyList<StreamStats>()
        try {
            onGl { setUpGl(streams) }
            for (s in streams) if (!open(s)) break
            if (errors.isEmpty()) for (s in streams) if (!startSession(s)) break
            if (errors.isEmpty()) stats = measure(streams)
        } catch (e: Exception) {
            error("${e.javaClass.name}: ${e.message}")
        } finally {
            tearDown(streams)
        }
        val cancelled = isCancelled()
        return Result(stats, synchronized(errors) { errors.toList() }, synchronized(log) { log.toList() }, cancelled)
    }

    private fun measure(streams: List<Stream>): List<StreamStats> {
        // Skip the first second so exposure ramp-up is not counted as dropped frames.
        SystemClock.sleep(1000)
        val beginNs = SystemClock.elapsedRealtimeNanos()
        onGl { streams.forEach { it.lastNs = beginNs } }
        counting = true
        var elapsed = 0
        while (elapsed < seconds && !isCancelled()) {
            SystemClock.sleep(1000)
            elapsed++
            if (elapsed % 5 == 0 || elapsed == seconds) {
                val counts = streams.joinToString { "cam ${it.id}: ${it.frames}" }
                note("t=${elapsed}s frames $counts")
                progress("$size  ${elapsed}s / ${seconds}s  $counts")
            }
            // A dead camera will not come back; no point waiting out the minute.
            if (synchronized(errors) { errors.isNotEmpty() }) break
        }
        counting = false
        val endNs = SystemClock.elapsedRealtimeNanos()
        var result = emptyList<StreamStats>()
        onGl {
            result = streams.map {
                StreamStats(
                    cameraId = it.id,
                    frames = it.frames,
                    seconds = (endNs - beginNs) / 1e9,
                    maxGapMs = maxOf(it.maxGapNs, endNs - it.lastNs) / 1e6,
                    tailGapMs = (endNs - it.lastNs) / 1e6,
                    meanSensorIntervalMs =
                        if (it.frames > 1) (it.lastSensorNs - it.firstSensorNs) / 1e6 / (it.frames - 1) else 0.0,
                )
            }
        }
        for (s in streams) note("cam ${s.id}: capture results ${s.captured}, capture failures ${s.failed}")
        return result
    }

    private fun setUpGl(streams: List<Stream>) {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val attributes = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            "no EGL config"
        }
        val context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        val pbuffer = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        check(EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) { "eglMakeCurrent failed" }

        for (s in streams) {
            val name = IntArray(1)
            GLES20.glGenTextures(1, name, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, name[0])
            s.textureName = name[0]
            val texture = SurfaceTexture(name[0])
            texture.setDefaultBufferSize(size.width, size.height)
            texture.setOnFrameAvailableListener({ onFrame(s, it) }, gl)
            s.texture = texture
            s.surface = Surface(texture)
        }
    }

    private fun onFrame(s: Stream, texture: SurfaceTexture) {
        if (closing) return
        try {
            texture.updateTexImage()
        } catch (e: RuntimeException) {
            error("cam ${s.id} updateTexImage: ${e.message}")
            return
        }
        if (!counting) return
        val now = SystemClock.elapsedRealtimeNanos()
        s.maxGapNs = maxOf(s.maxGapNs, now - s.lastNs)
        s.lastNs = now
        if (s.frames == 0) s.firstSensorNs = texture.timestamp
        s.lastSensorNs = texture.timestamp
        s.frames++
    }

    @SuppressLint("MissingPermission")
    private fun open(s: Stream): Boolean {
        val latch = CountDownLatch(1)
        note("opening cam ${s.id}")
        val callback = object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                note("cam ${s.id} opened")
                // An open that timed out can still arrive during teardown.
                if (closing) device.close() else s.device = device
                latch.countDown()
            }

            override fun onDisconnected(device: CameraDevice) {
                if (!closing) error("cam ${s.id} disconnected by the system")
                device.close()
                latch.countDown()
            }

            override fun onError(device: CameraDevice, code: Int) {
                if (!closing) error("cam ${s.id} ${CameraInfo.errorName(code)}")
                device.close()
                latch.countDown()
            }
        }
        try {
            manager.openCamera(s.id, callback, camera)
        } catch (e: Exception) {
            error("cam ${s.id} openCamera threw ${e.javaClass.simpleName}: ${e.message}")
            return false
        }
        if (!latch.await(10, TimeUnit.SECONDS)) error("cam ${s.id} open timed out after 10 s")
        return s.device != null && synchronized(errors) { errors.isEmpty() }
    }

    private fun startSession(s: Stream): Boolean {
        val device = s.device ?: return false
        val surface = s.surface ?: return false
        val characteristics = manager.getCameraCharacteristics(s.id)
        val supported = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(SurfaceTexture::class.java)
        if (supported == null || size !in supported) {
            error("cam ${s.id} does not support $size")
            return false
        }
        val fps = chooseFps(characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES))
        note("cam ${s.id} configuring $size, FPS range $fps")
        val latch = CountDownLatch(1)
        var ok = false
        val results = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(cs: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                if (counting) s.captured++
                if (s.captured == 30) {
                    note("cam ${s.id} AE state ${result.get(CaptureResult.CONTROL_AE_STATE)}")
                }
            }

            override fun onCaptureFailed(cs: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                if (counting) s.failed++
            }
        }
        val state = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                s.session = session
                try {
                    val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                    request.addTarget(surface)
                    request.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                    if (fps != null) request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
                    session.setRepeatingRequest(request.build(), results, camera)
                    ok = true
                    note("cam ${s.id} streaming")
                } catch (e: Exception) {
                    error("cam ${s.id} setRepeatingRequest: ${e.javaClass.simpleName}: ${e.message}")
                }
                latch.countDown()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                error("cam ${s.id} session configuration failed")
                latch.countDown()
            }
        }
        try {
            device.createCaptureSession(
                SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(OutputConfiguration(surface)),
                    { camera.post(it) },
                    state,
                ),
            )
        } catch (e: Exception) {
            error("cam ${s.id} createCaptureSession threw ${e.javaClass.simpleName}: ${e.message}")
            return false
        }
        if (!latch.await(10, TimeUnit.SECONDS)) error("cam ${s.id} session timed out after 10 s")
        return ok
    }

    private fun tearDown(streams: List<Stream>) {
        counting = false
        closing = true
        for (s in streams) {
            runCatching { s.session?.close() }
            runCatching { s.device?.close() }
        }
        runCatching {
            onGl {
                for (s in streams) {
                    s.surface?.release()
                    s.texture?.release()
                }
                val display = EGL14.eglGetCurrentDisplay()
                val context = EGL14.eglGetCurrentContext()
                val surface = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, context)
            }
        }
        glThread.quitSafely()
        cameraThread.quitSafely()
        glThread.join()
        cameraThread.join()
        // Give the camera service time to release the devices before the next test.
        SystemClock.sleep(1500)
    }

    private fun onGl(block: () -> Unit) {
        val latch = CountDownLatch(1)
        var failure: Throwable? = null
        gl.post {
            try {
                block()
            } catch (t: Throwable) {
                failure = t
            }
            latch.countDown()
        }
        check(latch.await(10, TimeUnit.SECONDS)) { "GL thread did not respond" }
        failure?.let { throw it }
    }

    private fun chooseFps(ranges: Array<Range<Int>>?): Range<Int>? {
        if (ranges == null) return null
        return ranges.firstOrNull { it.lower == 30 && it.upper == 30 }
            ?: ranges.filter { it.upper == 30 }.maxByOrNull { it.lower }
    }

    companion object {
        fun format(result: Result, out: StringBuilder) {
            for (s in result.stats) {
                out.appendLine(
                    String.format(
                        Locale.US,
                        "Camera %s: %d frames in %.1f s = %.2f fps, longest gap %.0f ms, sensor interval %.2f ms",
                        s.cameraId, s.frames, s.seconds, s.fps, s.maxGapMs, s.meanSensorIntervalMs,
                    ),
                )
            }
            result.errors.forEach { out.appendLine("ERROR: $it") }
            Verdict.warnings(result.stats).forEach { out.appendLine("WARNING: $it") }
            out.appendLine("Log:")
            result.log.forEach { out.appendLine("  $it") }
        }
    }
}
