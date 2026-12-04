package com.viruchith.shredder.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.system.Os
import androidx.documentfile.provider.DocumentFile

/**
 * Fast, cursor-based Storage Access Framework (SAF) helper utilities for listing,
 * sizing, counting, and resolving external SD card / USB OTG document trees.
 */
object SafHelper {

    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    private val CHILD_PROJECTION = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED
    )

    fun getRootDocumentUri(treeUri: Uri): Uri {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
    }

    fun getDocumentIdOrNull(uri: Uri): String? {
        return try {
            DocumentsContract.getDocumentId(uri)
        } catch (_: Exception) {
            try {
                DocumentsContract.getTreeDocumentId(uri)
            } catch (_: Exception) {
                null
            }
        }
    }

    fun extractVolumeUuidFromTreeUri(treeUri: Uri): String? {
        if (treeUri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val colonIdx = docId.indexOf(':')
            if (colonIdx > 0) docId.substring(0, colonIdx) else null
        } catch (_: Exception) {
            null
        }
    }

    fun isTreeRootPath(treeUri: Uri): Boolean {
        if (treeUri.authority != EXTERNAL_STORAGE_AUTHORITY) return true
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val colonIdx = docId.indexOf(':')
            colonIdx >= 0 && colonIdx == docId.length - 1
        } catch (_: Exception) {
            false
        }
    }

    fun exists(context: Context, uri: Uri): Boolean {
        return try {
            val doc = DocumentFile.fromSingleUri(context, uri)
            doc != null && doc.exists()
        } catch (_: Exception) {
            false
        }
    }

    fun isTreeAccessible(context: Context, treeUri: Uri): Boolean {
        return try {
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            rootDoc != null && rootDoc.exists() && rootDoc.canRead()
        } catch (_: Exception) {
            false
        }
    }

    fun listChildren(
        context: Context,
        treeUri: Uri,
        parentDocumentUri: Uri
    ): List<StorageTarget.SafTarget> {
        val parentDocId = try {
            DocumentsContract.getDocumentId(parentDocumentUri)
        } catch (_: Exception) {
            try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (_: Exception) {
                return emptyList()
            }
        }

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val results = mutableListOf<StorageTarget.SafTarget>()

        try {
            context.contentResolver.query(childrenUri, CHILD_PROJECTION, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    if (idIdx < 0) continue
                    val docId = cursor.getString(idIdx) ?: continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: docId else docId
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (!isDir && sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    } else {
                        0L
                    }
                    val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                        cursor.getLong(modIdx).coerceAtLeast(0L)
                    } else {
                        0L
                    }
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    results.add(
                        StorageTarget.SafTarget(
                            uri = childUri,
                            name = name,
                            isDirectory = isDir,
                            size = size,
                            lastModified = lastMod,
                            treeUri = treeUri
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // Fallback to DocumentFile if a custom provider rejects explicit projection
            try {
                val parentDoc = DocumentFile.fromTreeUri(context, parentDocumentUri)
                    ?: return emptyList()
                parentDoc.listFiles().forEach { doc ->
                    val name = doc.name ?: return@forEach
                    results.add(
                        StorageTarget.SafTarget(
                            uri = doc.uri,
                            name = name,
                            isDirectory = doc.isDirectory,
                            size = if (doc.isDirectory) 0L else doc.length().coerceAtLeast(0L),
                            lastModified = doc.lastModified().coerceAtLeast(0L),
                            treeUri = treeUri
                        )
                    )
                }
            } catch (_: Exception) {
                return emptyList()
            }
        }
        return results
    }

    fun calculateTotalSize(
        context: Context,
        targets: List<StorageTarget.SafTarget>,
        visited: MutableSet<String> = mutableSetOf()
    ): Long {
        var total = 0L
        targets.forEach { target ->
            if (!visited.add(target.uri.toString())) return@forEach
            if (target.isDirectory) {
                val children = listChildren(context, target.treeUri, target.uri)
                total += calculateTotalSize(context, children, visited)
            } else {
                total += target.size.coerceAtLeast(0L)
            }
        }
        return total
    }

    fun countFiles(
        context: Context,
        targets: List<StorageTarget.SafTarget>,
        visited: MutableSet<String> = mutableSetOf()
    ): Int {
        var count = 0
        targets.forEach { target ->
            if (!visited.add(target.uri.toString())) return@forEach
            if (target.isDirectory) {
                val children = listChildren(context, target.treeUri, target.uri)
                count += countFiles(context, children, visited)
            } else {
                count++
            }
        }
        return count
    }

    fun queryAvailableBytes(context: Context, treeUri: Uri): Long? {
        return try {
            val rootUri = getRootDocumentUri(treeUri)
            context.contentResolver.openFileDescriptor(rootUri, "r")?.use { pfd ->
                val stat = Os.fstatvfs(pfd.fileDescriptor)
                stat.f_bavail * stat.f_bsize
            }
        } catch (_: Exception) {
            null
        }
    }

    fun queryTotalBytes(context: Context, treeUri: Uri): Long? {
        return try {
            val rootUri = getRootDocumentUri(treeUri)
            context.contentResolver.openFileDescriptor(rootUri, "r")?.use { pfd ->
                val stat = Os.fstatvfs(pfd.fileDescriptor)
                stat.f_blocks * stat.f_bsize
            }
        } catch (_: Exception) {
            null
        }
    }
}
