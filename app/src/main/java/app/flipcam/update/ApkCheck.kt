package app.flipcam.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import java.io.File
import java.security.MessageDigest

/** Refuses a downloaded APK unless it is a newer build of this app signed with the same key. */
object ApkCheck {
    @Suppress("DEPRECATION")
    private const val FLAGS = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES

    /** Returns null if the APK is acceptable, otherwise the reason it is not. */
    fun problem(context: Context, apk: File): String? {
        val pm = context.packageManager
        val downloaded = pm.getPackageArchiveInfo(apk.path, FLAGS) ?: return "the file is not a readable APK"
        val installed = pm.getPackageInfo(context.packageName, FLAGS)
        if (downloaded.packageName != context.packageName) {
            return "wrong package name: ${downloaded.packageName}"
        }
        if (downloaded.longVersionCode <= installed.longVersionCode) return "it is not newer than this build"
        val theirs = certificates(downloaded)
        if (theirs.isEmpty()) return "no signing certificate found"
        if (theirs != certificates(installed)) return "it is signed with a different key"
        return null
    }

    @Suppress("DEPRECATION")
    private fun certificates(info: PackageInfo): Set<String> {
        val signers = info.signingInfo?.apkContentsSigners ?: info.signatures ?: emptyArray()
        val digest = MessageDigest.getInstance("SHA-256")
        return signers.map { Download.hex(digest.digest(it.toByteArray())) }.toSet()
    }
}
