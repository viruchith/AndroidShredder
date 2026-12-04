package com.viruchith.shredder.storage

import android.net.Uri
import android.os.storage.StorageVolume
import java.io.File

enum class VolumeKind {
    PRIMARY,
    SD_CARD,
    USB_OTG,
    OTHER
}

enum class VolumeAccessMode {
    DIRECT_FILE,
    SAF_TREE,
    NEEDS_PERMISSION,
    UNMOUNTED_OR_UNSUPPORTED
}

/**
 * Represents a detected storage volume (Internal Primary, external SD Card, or USB OTG drive)
 * along with its current mount state, access method, and capacity metrics.
 */
data class StorageVolumeInfo(
    val id: String,
    val uuid: String?,
    val label: String,
    val kind: VolumeKind,
    val mountState: String,
    val isRemovable: Boolean,
    val isPrimary: Boolean,
    val directRoot: File?,
    val isDirectWritable: Boolean,
    val safTreeUri: Uri?,
    val accessMode: VolumeAccessMode,
    val freeBytes: Long?,
    val totalBytes: Long?,
    val needsAppRestartForDirectAccess: Boolean = false,
    val storageVolume: StorageVolume? = null
)
