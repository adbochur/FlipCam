package app.flipcam.update

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.flipcam.BuildConfig
import java.io.File
import kotlin.concurrent.thread

/**
 * Checks GitHub Releases for this channel, downloads, verifies and installs through
 * PackageInstaller. Android asks the user to confirm every install.
 *
 * Nothing is checked, downloaded or installed while [isBusy] returns true (camera in use).
 */
class Updater(
    private val activity: Activity,
    private val isBusy: () -> Boolean,
    private val status: (String) -> Unit,
) {
    private val prefs = activity.getSharedPreferences("updater", Context.MODE_PRIVATE)
    private var working = false
    private var waitingForPermission: VersionInfo? = null

    fun autoCheck() {
        val now = System.currentTimeMillis()
        if (UpdatePolicy.shouldAutoCheck(prefs.getLong(KEY_LAST_CHECK, 0), now)) check(manual = false)
    }

    fun check(manual: Boolean) {
        if (working) return
        if (isBusy()) {
            if (manual) status("Updates are paused while the camera is in use.")
            return
        }
        if (BuildConfig.UPDATE_REPO.isEmpty()) {
            if (manual) status("This build has no update source (it was not built by GitHub Actions).")
            return
        }
        working = true
        if (manual) status("Checking for updates…")
        thread {
            val result = runCatching {
                val url = UpdatePolicy.versionUrl(BuildConfig.UPDATE_REPO, BuildConfig.UPDATE_CHANNEL)
                VersionInfo.parse(Download.text(url))
            }
            activity.runOnUiThread {
                working = false
                result.onSuccess { info ->
                    if (UpdatePolicy.isNewer(info, BuildConfig.VERSION_CODE.toLong(), Build.VERSION.SDK_INT)) {
                        offer(info)
                    } else {
                        // Only an up-to-date answer starts the 6 hour wait, so a pending update is
                        // offered again next launch.
                        prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
                        if (manual) status("You have the latest version (${BuildConfig.VERSION_NAME}).")
                    }
                }.onFailure {
                    if (manual) status("Update check failed: ${it.message}")
                }
            }
        }
    }

    /** Call from onResume: continues after the user returns from the permission screen. */
    fun resume() {
        val info = waitingForPermission ?: return
        waitingForPermission = null
        if (activity.packageManager.canRequestPackageInstalls()) {
            downloadAndInstall(info)
        } else {
            status("Update not installed: permission to install was not given.")
        }
    }

    private fun offer(info: VersionInfo) {
        if (activity.isFinishing || isBusy()) return
        status("Version ${info.versionName} is available.")
        AlertDialog.Builder(activity)
            .setTitle("Update to ${info.versionName}")
            .setMessage(info.notes.ifBlank { "No release notes." })
            .setPositiveButton("Download") { _, _ -> start(info) }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun start(info: VersionInfo) {
        if (activity.packageManager.canRequestPackageInstalls()) {
            downloadAndInstall(info)
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Allow installing updates")
            .setMessage("Android needs you to allow this app to install apps, once. Turn the switch on, then come back.")
            .setPositiveButton("Open settings") { _, _ ->
                waitingForPermission = info
                activity.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}"),
                    ),
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun downloadAndInstall(info: VersionInfo) {
        if (working || isBusy()) return
        working = true
        status("Downloading ${info.versionName}…")
        val app = activity.applicationContext
        thread {
            val result = runCatching {
                val apk = File(app.cacheDir, "update.apk")
                try {
                    val sha = Download.file(info.apkUrl, apk)
                    check(sha == info.sha256) { "checksum does not match, file rejected" }
                    ApkCheck.problem(app, apk)?.let { error("file rejected: $it") }
                    // The camera may have been started during the download.
                    check(!isBusy()) { "camera in use; check for updates again when it is finished" }
                    install(app, apk)
                } finally {
                    apk.delete()
                }
            }
            activity.runOnUiThread {
                working = false
                result.onFailure { status("Update failed: ${it.message}") }
                    .onSuccess { status("Waiting for Android to confirm the install…") }
            }
        }
    }

    private fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(
                    context, id, Intent(context, InstallReceiver::class.java), flags,
                )
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private companion object {
        const val KEY_LAST_CHECK = "lastUpToDateCheck"
    }
}
