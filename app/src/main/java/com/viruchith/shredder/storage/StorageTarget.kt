package com.viruchith.shredder.storage

import android.net.Uri
import android.os.Parcel
import android.os.Parcelable
import java.io.File

/**
 * Unified abstraction representing a file or directory across both direct POSIX File paths
 * and Storage Access Framework (SAF) document URIs (used for SD cards & USB OTG on Android 7–17).
 */
sealed class StorageTarget : Parcelable {
    abstract val id: String
    abstract val name: String
    abstract val isDirectory: Boolean
    abstract val size: Long
    abstract val lastModified: Long

    data class FileTarget(val file: File) : StorageTarget() {
        override val id: String
            get() = "file:${file.absolutePath}"
        override val name: String
            get() = file.name
        override val isDirectory: Boolean
            get() = file.isDirectory
        override val size: Long
            get() = if (file.isDirectory) 0L else file.length()
        override val lastModified: Long
            get() = file.lastModified()

        override fun describeContents(): Int = 0

        override fun writeToParcel(dest: Parcel, flags: Int) {
            dest.writeString(file.absolutePath)
        }

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<FileTarget> = object : Parcelable.Creator<FileTarget> {
                override fun createFromParcel(source: Parcel): FileTarget {
                    val path = source.readString().orEmpty()
                    return FileTarget(File(path))
                }

                override fun newArray(size: Int): Array<FileTarget?> = arrayOfNulls(size)
            }
        }
    }

    class SafTarget(
        val uri: Uri,
        override val name: String,
        override val isDirectory: Boolean,
        override val size: Long,
        override val lastModified: Long,
        val treeUri: Uri
    ) : StorageTarget() {
        override val id: String
            get() = "saf:$uri"

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SafTarget) return false
            return uri == other.uri
        }

        override fun hashCode(): Int = uri.hashCode()

        override fun toString(): String = "SafTarget(name=$name, isDirectory=$isDirectory, uri=$uri)"

        override fun describeContents(): Int = 0

        override fun writeToParcel(dest: Parcel, flags: Int) {
            dest.writeParcelable(uri, flags)
            dest.writeString(name)
            dest.writeInt(if (isDirectory) 1 else 0)
            dest.writeLong(size)
            dest.writeLong(lastModified)
            dest.writeParcelable(treeUri, flags)
        }

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<SafTarget> = object : Parcelable.Creator<SafTarget> {
                @Suppress("DEPRECATION")
                override fun createFromParcel(source: Parcel): SafTarget {
                    val uri = source.readParcelable<Uri>(Uri::class.java.classLoader) ?: Uri.EMPTY
                    val name = source.readString().orEmpty()
                    val isDir = source.readInt() == 1
                    val size = source.readLong()
                    val lastMod = source.readLong()
                    val treeUri = source.readParcelable<Uri>(Uri::class.java.classLoader) ?: Uri.EMPTY
                    return SafTarget(uri, name, isDir, size, lastMod, treeUri)
                }

                override fun newArray(size: Int): Array<SafTarget?> = arrayOfNulls(size)
            }
        }
    }
}
