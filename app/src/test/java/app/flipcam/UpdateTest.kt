package app.flipcam

import app.flipcam.update.UpdatePolicy
import app.flipcam.update.VersionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTest {
    private val sha = "a".repeat(64)
    private fun json(url: String = "https://example.com/a.apk", hash: String = sha) =
        """{"versionCode":1001,"versionName":"0.1.1","apkUrl":"$url","sha256":"$hash","notes":"n","minSdk":30}"""

    @Test fun parsesAllFields() {
        val info = VersionInfo.parse(json())
        assertEquals(VersionInfo(1001, "0.1.1", "https://example.com/a.apk", sha, "n", 30), info)
    }

    @Test fun rejectsPlainHttpAndBadHash() {
        assertThrows(IllegalArgumentException::class.java) { VersionInfo.parse(json(url = "http://example.com/a.apk")) }
        assertThrows(IllegalArgumentException::class.java) { VersionInfo.parse(json(hash = "abc")) }
    }

    @Test fun onlyNewerAndCompatibleIsOffered() {
        val info = VersionInfo.parse(json())
        assertTrue(UpdatePolicy.isNewer(info, 1000, 30))
        assertFalse(UpdatePolicy.isNewer(info, 1001, 30))
        assertFalse(UpdatePolicy.isNewer(info, 1000, 29))
    }

    @Test fun checksAtMostEverySixHours() {
        val hour = 3_600_000L
        assertFalse(UpdatePolicy.shouldAutoCheck(10 * hour, 15 * hour))
        assertTrue(UpdatePolicy.shouldAutoCheck(10 * hour, 16 * hour))
        assertTrue(UpdatePolicy.shouldAutoCheck(10 * hour, 9 * hour))
    }

    @Test fun channelsReadDifferentFiles() {
        assertEquals("https://github.com/o/r/releases/latest/download/version.json", UpdatePolicy.versionUrl("o/r", "stable"))
        assertEquals("https://github.com/o/r/releases/latest/download/version-debug.json", UpdatePolicy.versionUrl("o/r", "debug"))
    }
}
