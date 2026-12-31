package com.viruchith.shredder.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.viruchith.shredder.ShredderPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * AppUpdateManager handles checking GitHub Releases API for app updates,
 * version comparisons, and launching web browser links for release downloads.
 */
object AppUpdateManager {

    private const val GITHUB_LATEST_RELEASE_URL =
        "https://api.github.com/repos/viruchith/AndroidShredder/releases/latest"

    /**
     * Checks GitHub API for the latest release on a background thread.
     */
    suspend fun checkLatestRelease(context: Context): UpdateCheckResult = withContext(Dispatchers.IO) {
        val currentVersion = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.8.0"
        } catch (_: Exception) {
            "1.8.0"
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
            val htmlUrl = json.optString("html_url", "https://github.com/viruchith/AndroidShredder/releases/latest")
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

            val release = GitHubRelease(
                tagName = tagName,
                name = name,
                body = body,
                htmlUrl = htmlUrl,
                apkUrl = apkUrl ?: htmlUrl,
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
     * Compares semantic versions following SemVer 2.0 precedence rules (e.g., "1.7.0-rc.1" vs "v1.7.0").
     * Returns true if latestTag is strictly newer than currentVersion.
     */
    fun isNewerVersion(currentVersion: String, latestTag: String): Boolean {
        val cClean = currentVersion.trim().lowercase(Locale.ROOT).removePrefix("v")
        val lClean = latestTag.trim().lowercase(Locale.ROOT).removePrefix("v")

        val cSplit = cClean.split("-", limit = 2)
        val lSplit = lClean.split("-", limit = 2)

        val cParts = parseVersionParts(cSplit[0])
        val lParts = parseVersionParts(lSplit[0])

        val maxLen = maxOf(cParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val c = cParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }

        val cPre = cSplit.getOrNull(1)
        val lPre = lSplit.getOrNull(1)

        // SemVer precedence rule: A version with a pre-release tag has lower precedence than a release without one.
        if (cPre != null && lPre == null) return true // latest is full release, current is pre-release
        if (cPre == null && lPre != null) return false // latest is pre-release, current is full release

        if (cPre != null && lPre != null) {
            return lPre > cPre
        }

        return false
    }

    private fun parseVersionParts(versionStr: String): List<Int> {
        val sanitized = versionStr.split("+")[0] // Strip build metadata
        return sanitized.split(".")
            .mapNotNull { part ->
                val numStr = part.takeWhile { it.isDigit() }
                numStr.toIntOrNull()
            }
    }

    /**
     * Opens the GitHub Release page in the default web browser for safe downloading and installation.
     */
    fun openReleasePageInBrowser(context: Context, release: GitHubRelease) {
        val targetUrl = release.htmlUrl.ifBlank { "https://github.com/viruchith/AndroidShredder/releases/latest" }
        openUrlInBrowser(context, targetUrl)
    }

    fun openUrlInBrowser(context: Context, url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }
}
