package com.viruchith.shredder.updater

/**
 * Data class representing GitHub release metadata returned by the GitHub API.
 */
data class GitHubRelease(
    val tagName: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val publishedAt: String
)

/**
 * Sealed class representing the result of an update check.
 */
sealed class UpdateCheckResult {
    data class UpdateAvailable(
        val release: GitHubRelease,
        val currentVersion: String
    ) : UpdateCheckResult()

    data class UpToDate(
        val currentVersion: String
    ) : UpdateCheckResult()

    data class Error(
        val message: String
    ) : UpdateCheckResult()
}
