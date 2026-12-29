package app.flipcam

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.flipcam.probe.ProbeRunner
import app.flipcam.update.Updater
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var runButton: Button
    private lateinit var shareButton: Button
    private lateinit var statusView: TextView
    private lateinit var reportView: TextView
    private lateinit var updater: Updater

    private val reportFile by lazy { File(filesDir, "report.txt") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildLayout())
        updater = Updater(this, isBusy = { testRunning }, status = { statusView.text = it })
        if (reportFile.exists()) reportView.text = reportFile.readText()
        setButtons()
        updater.autoCheck()
    }

    override fun onResume() {
        super.onResume()
        updater.resume()
    }

    override fun onStop() {
        super.onStop()
        // The camera is taken away from background apps, which would falsify the result.
        if (testRunning) cancelled = true
    }

    private fun buildLayout(): ScrollView {
        val pad = (12 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { onClick() }
            column.addView(this, MATCH_PARENT, WRAP_CONTENT)
        }
        column.addView(
            TextView(this).apply {
                text = "FlipCam camera probe ${BuildConfig.VERSION_NAME} (${BuildConfig.UPDATE_CHANNEL})\n" +
                    "Tests whether this phone can run both cameras at once. It takes 2 to 5 minutes. " +
                    "Keep the app open. No video is saved."
                textSize = 16f
            },
        )
        runButton = button("Run camera test") { requestTest() }
        shareButton = button("Share report") { share() }
        button("Check for updates") { updater.check(manual = true) }
        statusView = TextView(this).apply {
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
        }
        column.addView(statusView)
        reportView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        column.addView(reportView)
        return ScrollView(this).apply { addView(column, MATCH_PARENT, WRAP_CONTENT) }
    }

    private fun setButtons() {
        runButton.isEnabled = !testRunning
        shareButton.isEnabled = !testRunning && reportFile.exists()
    }

    private fun requestTest() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            runTest()
        } else {
            statusView.text = "The test needs the camera permission to open both cameras. " +
                "Pictures are only counted, never saved or sent."
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        if (requestCode != REQUEST_CAMERA) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            runTest()
        } else {
            statusView.text = "Camera permission was refused. Allow it in Android settings to run the test."
        }
    }

    private fun runTest() {
        if (testRunning) return
        testRunning = true
        cancelled = false
        setButtons()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        reportView.text = ""
        statusView.text = "Starting…"
        val app = applicationContext
        thread(name = "probe") {
            val text = try {
                ProbeRunner(app, { cancelled }) { message -> runOnUiThread { statusView.text = message } }
                    .run().text
            } catch (e: Exception) {
                "RESULT: the probe itself crashed. Please share this.\n\n${e.stackTraceToString()}"
            }
            reportFile.writeText("Probe ${BuildConfig.VERSION_NAME} (${BuildConfig.UPDATE_CHANNEL})\n$text")
            runOnUiThread {
                testRunning = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                reportView.text = reportFile.readText()
                statusView.text = "Finished. Tap Share report."
                setButtons()
            }
        }
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "FlipCam camera report")
            .putExtra(Intent.EXTRA_TEXT, reportFile.readText())
        startActivity(Intent.createChooser(send, "Share report"))
    }

    private companion object {
        const val REQUEST_CAMERA = 1

        // Kept outside the activity so a recreated screen does not start a second test.
        @Volatile var testRunning = false
        @Volatile var cancelled = false
    }
}
