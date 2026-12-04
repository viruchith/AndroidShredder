package com.viruchith.shredder.destructive

import android.content.Context
import android.os.Environment
import android.provider.DocumentsContract
import com.viruchith.shredder.storage.SafHelper
import com.viruchith.shredder.storage.StorageTarget
import java.io.File
import java.util.Locale

/**
 * DestructiveOrchestrator enforces safety constraints on shredding/deletion across
 * primary storage, external SD cards, and USB OTG volumes.
 * It prevents the standard shredder from wiping critical directories like storage volume roots,
 * /sdcard, /storage/<uuid>, /mnt/media_rw/<uuid>, top-level user directories, or system folders.
 */
object DestructiveOrchestrator {

    // A list of canonical paths representing critical or root storage levels.
    private val criticalPaths: Set<String> by lazy {
        val paths = mutableSetOf<String>()
        try {
            paths.add(Environment.getExternalStorageDirectory().canonicalPath.lowercase(Locale.ROOT))
            paths.add(Environment.getExternalStorageDirectory().absolutePath.lowercase(Locale.ROOT))
        } catch (_: Exception) {
        }
        paths.add("/")
        paths.add("/system")
        paths.add("/vendor")
        paths.add("/data")
        paths.add("/data/system")
        paths.add("/proc")
        paths.add("/dev")
        paths.add("/sys")
        paths.add("/mnt")
        paths.add("/mnt/media_rw")
        paths.add("/storage")
        paths.add("/storage/emulated")
        paths
    }

    // Suffixes of paths that should never be shredded (case-insensitive)
    private val protectedSuffixes = listOf(
        "/android",
        "/android/data",
        "/android/obb",
        "/android/media"
    )

    // Well-known user data directories that warrant extra caution at any volume root
    private val highRiskUserDirs = listOf(
        "/dcim",
        "/download",
        "/downloads",
        "/pictures",
        "/documents",
        "/music",
        "/movies"
    )

    /**
     * Checks if a specific file path is considered "high risk" to shred (like the root of any storage volume).
     */
    fun isHighRiskPath(file: File, extraVolumeRoots: Collection<File> = emptyList()): Boolean {
        return try {
            val canonical = file.canonicalPath.lowercase(Locale.ROOT)
            val allRoots = buildCanonicalRoots(extraVolumeRoots)
            isHighRiskCanonicalPath(canonical, allRoots)
        } catch (_: Exception) {
            true // Treat errors as high risk defensively
        }
    }

    /**
     * Pure testable check against canonicalized lower-case paths and known volume roots.
     */
    internal fun isHighRiskCanonicalPath(
        canonicalLower: String,
        knownVolumeRootsLower: Set<String>
    ): Boolean {
        if (criticalPaths.any { canonicalLower == it }) return true
        if (knownVolumeRootsLower.any { canonicalLower == it }) return true
        if (protectedSuffixes.any { canonicalLower.endsWith(it) }) return true
        if (isTopLevelUserDir(canonicalLower, knownVolumeRootsLower)) return true
        return false
    }

    /**
     * Checks if the path is a top-level user media directory on primary or any removable volume.
     */
    private fun isTopLevelUserDir(
        canonicalLower: String,
        knownVolumeRootsLower: Set<String>
    ): Boolean {
        return knownVolumeRootsLower.any { root ->
            val trimmedRoot = root.trimEnd('/')
            highRiskUserDirs.any { suffix -> canonicalLower == trimmedRoot + suffix }
        }
    }

    private fun buildCanonicalRoots(extraVolumeRoots: Collection<File>): Set<String> {
        val roots = mutableSetOf<String>()
        try {
            roots.add(Environment.getExternalStorageDirectory().canonicalPath.lowercase(Locale.ROOT))
        } catch (_: Exception) {
        }
        extraVolumeRoots.forEach { root ->
            try {
                roots.add(root.canonicalPath.lowercase(Locale.ROOT))
            } catch (_: Exception) {
                roots.add(root.absolutePath.lowercase(Locale.ROOT))
            }
        }
        return roots
    }

    /**
     * Checks if a StorageTarget (POSIX FileTarget or SAF SafTarget) is high-risk.
     */
    fun isHighRiskTarget(
        target: StorageTarget,
        extraVolumeRoots: Collection<File> = emptyList()
    ): Boolean {
        return when (target) {
            is StorageTarget.FileTarget -> isHighRiskPath(target.file, extraVolumeRoots)
            is StorageTarget.SafTarget -> isHighRiskSafTarget(target)
        }
    }

    private fun isHighRiskSafTarget(target: StorageTarget.SafTarget): Boolean {
        val docId = SafHelper.getDocumentIdOrNull(target.uri) ?: return true
        val treeDocId = try {
            DocumentsContract.getTreeDocumentId(target.treeUri)
        } catch (_: Exception) {
            null
        }
        // Selecting the root of the granted tree itself is always high-risk
        if (treeDocId != null && docId == treeDocId) return true

        val colonIdx = docId.indexOf(':')
        val relPart = if (colonIdx >= 0) docId.substring(colonIdx + 1) else docId
        val normalizedRel = ("/" + relPart.trimStart('/')).lowercase(Locale.ROOT)
        if (normalizedRel == "/") return true

        if (protectedSuffixes.any { normalizedRel == it || normalizedRel.endsWith(it) }) {
            return true
        }
        if (highRiskUserDirs.any { normalizedRel == it }) {
            return true
        }
        return false
    }

    /**
     * Checks if a list of files contains any high-risk paths.
     */
    fun hasHighRiskPaths(
        files: List<File>,
        extraVolumeRoots: Collection<File> = emptyList()
    ): Boolean {
        return files.any { isHighRiskPath(it, extraVolumeRoots) }
    }

    /**
     * Checks if a list of StorageTargets contains any high-risk paths.
     */
    fun hasHighRiskTargets(
        targets: List<StorageTarget>,
        extraVolumeRoots: Collection<File> = emptyList()
    ): Boolean {
        return targets.any { isHighRiskTarget(it, extraVolumeRoots) }
    }

    /**
     * Filters a list of selected files to extract only the safely shreddable files,
     * skipping any high-risk system or root directories.
     */
    fun filterSafelyShreddable(
        files: List<File>,
        extraVolumeRoots: Collection<File> = emptyList()
    ): List<File> {
        return files.filter { !isHighRiskPath(it, extraVolumeRoots) && it.exists() }
    }

    /**
     * Filters a list of selected StorageTargets to extract only safely shreddable existing items.
     */
    fun filterSafelyShreddableTargets(
        context: Context,
        targets: List<StorageTarget>,
        extraVolumeRoots: Collection<File> = emptyList()
    ): List<StorageTarget> {
        return targets.filter { target ->
            if (isHighRiskTarget(target, extraVolumeRoots)) return@filter false
            when (target) {
                is StorageTarget.FileTarget -> target.file.exists()
                is StorageTarget.SafTarget -> SafHelper.exists(context, target.uri)
            }
        }
    }
}
