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

    // Well-known user data directories on primary internal storage that warrant extra caution
    private val highRiskUserDirs = listOf(
        "/dcim",
        "/download",
        "/downloads",
        "/pictures",
        "/documents",
        "/music",
        "/movies"
    )

    enum class RiskLevel {
        NONE,
        OVERRIDABLE_HIGH_RISK,
        CRITICAL_BLOCKED
    }

    /**
     * Classifies a specific file path into RiskLevel.
     */
    fun classifyPathRisk(
        file: File,
        extraVolumeRoots: Collection<File> = emptyList()
    ): RiskLevel {
        return try {
            val canonical = file.canonicalPath.lowercase(Locale.ROOT)
            val primaryRoot = getPrimaryRootCanonicalLower()
            val allRoots = buildCanonicalRoots(primaryRoot, extraVolumeRoots)
            classifyCanonicalPathRisk(canonical, allRoots, primaryRoot)
        } catch (_: Exception) {
            RiskLevel.CRITICAL_BLOCKED // Treat errors as critical defensively
        }
    }

    /**
     * Checks if a specific file path is considered "high risk" to shred.
     * When [allowOverridable] is true, primary top-level user media dirs and /Android subtrees
     * are permitted, while OS paths and storage volume roots remain strictly blocked.
     */
    fun isHighRiskPath(
        file: File,
        extraVolumeRoots: Collection<File> = emptyList(),
        allowOverridable: Boolean = false
    ): Boolean {
        val risk = classifyPathRisk(file, extraVolumeRoots)
        return isBlockedForMode(risk, allowOverridable)
    }

    /**
     * Pure testable check against canonicalized lower-case paths and known volume roots.
     * Top-level user media directories (/Download, /DCIM, etc.) are only flagged on primary storage;
     * removable volumes (USB OTG / SD cards) only protect the volume root and /Android system paths.
     */
    internal fun isHighRiskCanonicalPath(
        canonicalLower: String,
        knownVolumeRootsLower: Set<String>,
        primaryRootLower: String? = getPrimaryRootCanonicalLower(),
        allowOverridable: Boolean = false
    ): Boolean {
        val risk = classifyCanonicalPathRisk(canonicalLower, knownVolumeRootsLower, primaryRootLower)
        return isBlockedForMode(risk, allowOverridable)
    }

    internal fun classifyCanonicalPathRisk(
        canonicalLower: String,
        knownVolumeRootsLower: Set<String>,
        primaryRootLower: String? = getPrimaryRootCanonicalLower()
    ): RiskLevel {
        if (criticalPaths.any { canonicalLower == it }) return RiskLevel.CRITICAL_BLOCKED
        if (knownVolumeRootsLower.any { canonicalLower == it }) return RiskLevel.CRITICAL_BLOCKED
        if (protectedSuffixes.any { canonicalLower.endsWith(it) }) return RiskLevel.OVERRIDABLE_HIGH_RISK
        if (primaryRootLower != null && isTopLevelUserDir(canonicalLower, primaryRootLower)) {
            return RiskLevel.OVERRIDABLE_HIGH_RISK
        }
        return RiskLevel.NONE
    }

    private fun isBlockedForMode(risk: RiskLevel, allowOverridable: Boolean): Boolean {
        return when (risk) {
            RiskLevel.NONE -> false
            RiskLevel.OVERRIDABLE_HIGH_RISK -> !allowOverridable
            RiskLevel.CRITICAL_BLOCKED -> true
        }
    }

    /**
     * Checks if the path is a top-level user media directory on primary internal storage.
     */
    private fun isTopLevelUserDir(
        canonicalLower: String,
        primaryRootLower: String
    ): Boolean {
        val trimmedRoot = primaryRootLower.trimEnd('/')
        return highRiskUserDirs.any { suffix -> canonicalLower == trimmedRoot + suffix }
    }

    private fun getPrimaryRootCanonicalLower(): String? {
        return try {
            Environment.getExternalStorageDirectory()?.canonicalPath?.lowercase(Locale.ROOT)
        } catch (_: Exception) {
            null
        }
    }

    private fun buildCanonicalRoots(
        primaryRootLower: String?,
        extraVolumeRoots: Collection<File>
    ): Set<String> {
        val roots = mutableSetOf<String>()
        if (primaryRootLower != null) {
            roots.add(primaryRootLower)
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

    fun classifyTargetRisk(
        target: StorageTarget,
        extraVolumeRoots: Collection<File> = emptyList()
    ): RiskLevel {
        return when (target) {
            is StorageTarget.FileTarget -> classifyPathRisk(target.file, extraVolumeRoots)
            is StorageTarget.SafTarget -> classifySafTargetRisk(target)
        }
    }

    /**
     * Checks if a StorageTarget (POSIX FileTarget or SAF SafTarget) is high-risk.
     */
    fun isHighRiskTarget(
        target: StorageTarget,
        extraVolumeRoots: Collection<File> = emptyList(),
        allowOverridable: Boolean = false
    ): Boolean {
        val risk = classifyTargetRisk(target, extraVolumeRoots)
        return isBlockedForMode(risk, allowOverridable)
    }

    private fun classifySafTargetRisk(target: StorageTarget.SafTarget): RiskLevel {
        val docId = SafHelper.getDocumentIdOrNull(target.uri) ?: return RiskLevel.CRITICAL_BLOCKED
        val treeDocId = try {
            DocumentsContract.getTreeDocumentId(target.treeUri)
        } catch (_: Exception) {
            null
        }
        val volumeUuid = SafHelper.extractVolumeUuidFromTreeUri(target.treeUri)
        return classifySafDocIdRisk(docId, treeDocId, volumeUuid)
    }

    internal fun isHighRiskSafDocId(
        docId: String,
        treeDocId: String?,
        volumeUuid: String?,
        allowOverridable: Boolean = false
    ): Boolean {
        val risk = classifySafDocIdRisk(docId, treeDocId, volumeUuid)
        return isBlockedForMode(risk, allowOverridable)
    }

    internal fun classifySafDocIdRisk(
        docId: String,
        treeDocId: String?,
        volumeUuid: String?
    ): RiskLevel {
        // Selecting the root of the granted tree itself is always critically blocked
        if (treeDocId != null && docId == treeDocId) return RiskLevel.CRITICAL_BLOCKED

        val colonIdx = docId.indexOf(':')
        val relPart = if (colonIdx >= 0) docId.substring(colonIdx + 1) else docId
        val normalizedRel = ("/" + relPart.trimStart('/')).lowercase(Locale.ROOT)
        if (normalizedRel == "/") return RiskLevel.CRITICAL_BLOCKED

        if (protectedSuffixes.any { normalizedRel == it || normalizedRel.endsWith(it) }) {
            return RiskLevel.OVERRIDABLE_HIGH_RISK
        }
        val isPrimaryVolume = volumeUuid.equals("primary", ignoreCase = true)
        if (isPrimaryVolume && highRiskUserDirs.any { normalizedRel == it }) {
            return RiskLevel.OVERRIDABLE_HIGH_RISK
        }
        return RiskLevel.NONE
    }

    /**
     * Checks if a list of files contains any high-risk paths.
     */
    fun hasHighRiskPaths(
        files: List<File>,
        extraVolumeRoots: Collection<File> = emptyList(),
        allowOverridable: Boolean = false
    ): Boolean {
        return files.any { isHighRiskPath(it, extraVolumeRoots, allowOverridable) }
    }

    /**
     * Checks if a list of StorageTargets contains any high-risk paths.
     */
    fun hasHighRiskTargets(
        targets: List<StorageTarget>,
        extraVolumeRoots: Collection<File> = emptyList(),
        allowOverridable: Boolean = false
    ): Boolean {
        return targets.any { isHighRiskTarget(it, extraVolumeRoots, allowOverridable) }
    }

    /**
     * Checks if a list of StorageTargets contains any non-overridable OS or volume root paths.
     */
    fun hasCriticalBlockedTargets(
        targets: List<StorageTarget>,
        extraVolumeRoots: Collection<File> = emptyList()
    ): Boolean {
        return targets.any { classifyTargetRisk(it, extraVolumeRoots) == RiskLevel.CRITICAL_BLOCKED }
    }

    /**
     * Filters a list of selected files to extract only the safely shreddable files,
     * skipping any high-risk system or root directories.
     */
    fun filterSafelyShreddable(
        files: List<File>,
        extraVolumeRoots: Collection<File> = emptyList(),
        allowOverridable: Boolean = false
    ): List<File> {
        return files.filter { !isHighRiskPath(it, extraVolumeRoots, allowOverridable) && it.exists() }
    }

    /**
     * Filters a list of selected StorageTargets to extract only safely shreddable existing items.
     */
    fun filterSafelyShreddableTargets(
        context: Context,
        targets: List<StorageTarget>,
        extraVolumeRoots: Collection<File> = emptyList(),
        allowOverridable: Boolean = false
    ): List<StorageTarget> {
        return targets.filter { target ->
            if (isHighRiskTarget(target, extraVolumeRoots, allowOverridable)) return@filter false
            when (target) {
                is StorageTarget.FileTarget -> target.file.exists()
                is StorageTarget.SafTarget -> SafHelper.exists(context, target.uri)
            }
        }
    }
}
