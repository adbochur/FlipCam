package app.flipcam.probe

/** Delivery statistics for one camera during one streaming test. */
data class StreamStats(
    val cameraId: String,
    val frames: Int,
    val seconds: Double,
    val maxGapMs: Double,
    /** Time from the last frame to the end of the test; large means the stream died. */
    val tailGapMs: Double,
    /** Average change of the sensor timestamp between frames. */
    val meanSensorIntervalMs: Double,
) {
    val fps: Double get() = if (seconds > 0) frames / seconds else 0.0
}

object Verdict {
    const val MIN_FPS = 27.0
    const val MAX_TAIL_GAP_MS = 1000.0

    /** A gap over this is reported as a warning: the flip switches on frames under 100 ms old. */
    const val WARN_GAP_MS = 100.0

    fun passed(stats: List<StreamStats>, errors: List<String>): Boolean =
        errors.isEmpty() && stats.size == 2 &&
            stats.all { it.fps >= MIN_FPS && it.tailGapMs <= MAX_TAIL_GAP_MS }

    fun warnings(stats: List<StreamStats>): List<String> = stats
        .filter { it.maxGapMs > WARN_GAP_MS }
        .map { "camera ${it.cameraId} had a gap of %.0f ms between frames".format(java.util.Locale.US, it.maxGapMs) }

    /** Plain-words conclusion from the two real tests. */
    fun summary(pass1080: Boolean, pass720: Boolean): String = when {
        pass1080 -> "MODE A: both cameras streamed together at 1920x1080. The seamless flip can be built."
        pass720 -> "PARTLY: both cameras streamed together at 1280x720 only, not at 1920x1080. " +
            "You need to choose: 1080p with a short pause at each flip, or 720p seamless."
        else -> "MODE B: the two cameras did not stream together. A no-freeze flip is not possible " +
            "on this phone with these tests."
    }
}
