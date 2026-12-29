package app.flipcam.update

import org.json.JSONObject

data class VersionInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String,
    val minSdk: Int,
) {
    companion object {
        /** Throws on anything missing or malformed. */
        fun parse(json: String): VersionInfo {
            val o = JSONObject(json)
            val info = VersionInfo(
                versionCode = o.getLong("versionCode"),
                versionName = o.getString("versionName"),
                apkUrl = o.getString("apkUrl"),
                sha256 = o.getString("sha256").lowercase(),
                notes = o.optString("notes"),
                minSdk = o.getInt("minSdk"),
            )
            require(info.apkUrl.startsWith("https://")) { "apkUrl is not HTTPS" }
            require(Regex("[0-9a-f]{64}").matches(info.sha256)) { "sha256 is malformed" }
            return info
        }
    }
}

object UpdatePolicy {
    const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

    fun versionFileName(channel: String): String = when (channel) {
        "stable" -> "version.json"
        "debug" -> "version-debug.json"
        else -> error("unknown channel $channel")
    }

    fun versionUrl(repo: String, channel: String): String =
        "https://github.com/$repo/releases/latest/download/${versionFileName(channel)}"

    fun shouldAutoCheck(lastCheckMs: Long, nowMs: Long): Boolean =
        nowMs - lastCheckMs >= CHECK_INTERVAL_MS || nowMs < lastCheckMs

    fun isNewer(info: VersionInfo, installedCode: Long, deviceSdk: Int): Boolean =
        info.versionCode > installedCode && deviceSdk >= info.minSdk
}
