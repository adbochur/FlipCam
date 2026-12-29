package app.flipcam.probe

import android.content.Context
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.util.Size

/** The whole Phase 0 probe: what the phone claims, then what it really does. Blocking. */
class ProbeRunner(
    private val context: Context,
    private val isCancelled: () -> Boolean,
    private val progress: (String) -> Unit,
) {
    class Report(val text: String, val completed: Boolean)

    fun run(): Report {
        val body = StringBuilder()
        CameraInfo.report(context, body)

        val manager = context.getSystemService(CameraManager::class.java)
        val back = CameraInfo.idFacing(manager, CameraMetadata.LENS_FACING_BACK)
        val front = CameraInfo.idFacing(manager, CameraMetadata.LENS_FACING_FRONT)
        if (back == null || front == null) {
            body.appendLine("No back/front pair found (back=$back front=$front).")
            return Report("RESULT: could not test, a camera is missing.\n\n$body", false)
        }

        val pass1080 = test(manager, back, front, Size(1920, 1080), body)
        val pass720 = test(manager, back, front, Size(1280, 720), body)
        body.appendLine()
        body.appendLine("Thermal status after tests: ${CameraInfo.thermal(context)}")

        if (isCancelled()) {
            return Report(
                "RESULT: TEST INTERRUPTED. Keep the app open for the whole test and run it again.\n\n$body",
                false,
            )
        }
        val summary = Verdict.summary(pass1080, pass720)
        return Report("RESULT: $summary\n\n$body", true)
    }

    /**
     * Back camera first; if that fails, front first, because some phones only refuse in one
     * order. A pass in either order counts.
     */
    private fun test(manager: CameraManager, back: String, front: String, size: Size, out: StringBuilder): Boolean {
        out.appendLine()
        out.appendLine("== Real test $size, 60 s ==")
        CameraInfo.claimedSessionSupport(manager, listOf(back, front), size, out)
        for ((label, ids) in listOf("back first" to listOf(back, front), "front first" to listOf(front, back))) {
            if (isCancelled()) return false
            progress("$size ($label): opening cameras")
            val result = ConcurrentTest(context, ids, size, SECONDS, isCancelled, progress).run()
            val passed = !result.cancelled && Verdict.passed(result.stats, result.errors)
            out.appendLine()
            out.appendLine("-- $label: ${if (result.cancelled) "INTERRUPTED" else if (passed) "PASS" else "FAIL"} --")
            ConcurrentTest.format(result, out)
            if (passed) return true
        }
        return false
    }

    private companion object {
        const val SECONDS = 60
    }
}
