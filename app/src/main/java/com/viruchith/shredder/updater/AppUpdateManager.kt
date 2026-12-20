package com.viruchith.shredder.updater

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import com.viruchith.shredder.ShredderPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * AppUpdateManager handles checking GitHub Releases API for app updates,
 * version comparisons, downloading release APKs, and triggering the system package installer.
 */
object AppUpdateManager {

    private const val GITHUB_LATEST_RELEASE_URL =
        "https://api.github.com/repos/viruchith/AndroidShredder/releases/latest"

    /**
     * Checks GitHub API for the latest release on a background thread.
     */
    suspend fun checkLatestRelease(context: Context): UpdateCheckResult = withContext(Dispatchers.IO) {
        val currentVersion = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.7.0"
        } catch (_: Exception) {
            "1.7.0"
        }

        try {
            val url = URL(GITHUB_LATEST_RELEASE_URL)
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Shredder-Android-App")
            }

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext UpdateCheckResult.Error("Server returned HTTP ${connection.responseCode}")
            }

            val jsonText = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(jsonText)

            val tagName = json.optString("tag_name", "").trim()
            val name = json.optString("name", tagName)
            val body = json.optString("body", "")
            val publishedAt = json.optString("published_at", "")

            val assets = json.optJSONArray("assets")
            var apkUrl: String? = null
            var apkSize = 0L

            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val assetName = asset.optString("name", "").lowercase(Locale.ROOT)
                    if (assetName.endsWith(".apk")) {
                        if (asset.has("browser_download_url")) {
                            apkUrl = asset.getString("browser_download_url")
                        }
                        apkSize = asset.optLong("size", 0L)
                        break
                    }
                }
            }

            if (apkUrl.isNullOrBlank()) {
                return@withContext UpdateCheckResult.Error("No APK asset found in latest GitHub release.")
            }

            val release = GitHubRelease(
                tagName = tagName,
                name = name,
                body = body,
                apkUrl = apkUrl,
                apkSizeBytes = apkSize,
                publishedAt = publishedAt
            )

            ShredderPreferences.getInstance(context).setLastUpdateCheckTime(System.currentTimeMillis())

            if (isNewerVersion(currentVersion, tagName)) {
                UpdateCheckResult.UpdateAvailable(release, currentVersion)
            } else {
                UpdateCheckResult.UpToDate(currentVersion)
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Network error while checking for updates.")
        }
    }

    /**
     * Compares semantic versions (e.g., "1.6.2" vs "v1.7.0").
     * Returns true if latestTag is strictly newer than currentVersion.
     */
    fun isNewerVersion(currentVersion: String, latestTag: String): Boolean {
        val cClean = currentVersion.trim().lowercase(Locale.ROOT).removePrefix("v")
        val lClean = latestTag.trim().lowercase(Locale.ROOT).removePrefix("v")

        val cParts = parseVersionParts(cClean)
        val lParts = parseVersionParts(lClean)

        val maxLen = maxOf(cParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val c = cParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }
        return false
    }

    private fun parseVersionParts(versionStr: String): List<Int> {
        val sanitized = versionStr.split("-", "+")[0] // Strip build metadata
        return sanitized.split(".")
            .mapNotNull { part ->
                val numStr = part.takeWhile { it.isDigit() }
                numStr.toIntOrNull()
            }
    }

    /**
     * Triggers download of the release APK via System DownloadManager.
     */
    fun enqueueApkDownload(context: Context, release: GitHubRelease): Long {
        val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: return -1L

        val fileName = "Shredder_${release.tagName}.apk"
        val destinationFile = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), fileName)
        if (destinationFile.exists()) {
            destinationFile.delete()
        }

        val request = DownloadManager.Request(Uri.parse(release.apkUrl)).apply {
            setTitle("Shredder Update ${release.tagName}")
            setDescription("Downloading APK release...")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationUri(Uri.fromFile(destinationFile))
            setMimeType("application/vnd.android.package-archive")
        }

        return downloadManager.enqueue(request)
    }

    /**
     * Installs a downloaded APK file via FileProvider and system package installer.
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists()) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!context.packageManager.canRequestPackageInstalls()) {
                val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(settingsIntent)
                return false
            }
        }

        val authority = "${context.packageName}.fileprovider"
        val apkUri = FileProvider.getUriForFile(context, authority, apkFile)

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            context.startActivity(installIntent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
