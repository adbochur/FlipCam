package app.flipcam

import app.flipcam.probe.StreamStats
import app.flipcam.probe.Verdict
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerdictTest {
    private fun stats(frames: Int = 1800, tail: Double = 30.0, gap: Double = 40.0) =
        StreamStats("0", frames, 60.0, gap, tail, 33.3)

    @Test fun twoHealthyStreamsPass() = assertTrue(Verdict.passed(listOf(stats(), stats()), emptyList()))

    @Test fun errorsMissingSlowOrStalledStreamsFail() {
        assertFalse(Verdict.passed(listOf(stats(), stats()), listOf("boom")))
        assertFalse(Verdict.passed(listOf(stats()), emptyList()))
        assertFalse(Verdict.passed(listOf(stats(), stats(frames = 900)), emptyList()))
        assertFalse(Verdict.passed(listOf(stats(), stats(tail = 5000.0)), emptyList()))
    }

    @Test fun summaryNamesTheMode() {
        assertTrue(Verdict.summary(true, true).startsWith("MODE A"))
        assertTrue(Verdict.summary(false, true).startsWith("PARTLY"))
        assertTrue(Verdict.summary(false, false).startsWith("MODE B"))
    }
}
