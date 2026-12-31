package com.viruchith.shredder.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.system.Os
import androidx.documentfile.provider.DocumentFile

/**
 * Result wrapper for SAF children query operations.
 */
sealed class SafListResult {
    data class Success(
        val children: List<StorageTarget.SafTarget>,
        val isLoading: Boolean = false
    ) : SafListResult()

    data class Error(val throwable: Throwable) : SafListResult()
}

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

    fun listChildrenDetailed(
        context: Context,
        treeUri: Uri,
        parentDocumentUri: Uri
    ): SafListResult {
        val parentDocId = try {
            DocumentsContract.getDocumentId(parentDocumentUri)
        } catch (_: Exception) {
            try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (e: Exception) {
                return SafListResult.Error(e)
            }
        }

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val results = mutableListOf<StorageTarget.SafTarget>()

        try {
            val resolver = context.contentResolver
            val cursor = resolver.query(childrenUri, CHILD_PROJECTION, null, null, null)
                ?: return SafListResult.Error(IllegalStateException("Query returned null cursor"))

            cursor.use { c ->
                val isLoading = c.extras?.getBoolean(DocumentsContract.EXTRA_LOADING) ?: false
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (c.moveToNext()) {
                    if (idIdx < 0) continue
                    val docId = c.getString(idIdx) ?: continue
                    val name = if (nameIdx >= 0) c.getString(nameIdx) ?: docId else docId
                    val mime = if (mimeIdx >= 0) c.getString(mimeIdx) else null
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (isDir) {
                        0L
                    } else if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                        c.getLong(sizeIdx).coerceAtLeast(0L)
                    } else {
                        -1L // Unknown size (Finding 3: distinguish unknown size from explicit 0L)
                    }
                    val lastMod = if (modIdx >= 0 && !c.isNull(modIdx)) {
                        c.getLong(modIdx).coerceAtLeast(0L)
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
                return SafListResult.Success(results, isLoading)
            }
        } catch (e: Exception) {
            // Fallback to DocumentFile if custom provider rejects explicit projection query
            try {
                val parentDoc = DocumentFile.fromTreeUri(context, parentDocumentUri)
                    ?: return SafListResult.Error(e)
                parentDoc.listFiles().forEach { doc ->
                    val name = doc.name ?: return@forEach
                    val isDir = doc.isDirectory
                    val docLen = if (isDir) 0L else doc.length()
                    val size = if (isDir) 0L else if (docLen >= 0L) docLen else -1L
                    results.add(
                        StorageTarget.SafTarget(
                            uri = doc.uri,
                            name = name,
                            isDirectory = isDir,
                            size = size,
                            lastModified = doc.lastModified().coerceAtLeast(0L),
                            treeUri = treeUri
                        )
                    )
                }
                return SafListResult.Success(results, false)
            } catch (fallbackEx: Exception) {
                return SafListResult.Error(fallbackEx)
            }
        }
    }

    fun listChildren(
        context: Context,
        treeUri: Uri,
        parentDocumentUri: Uri
    ): List<StorageTarget.SafTarget> {
        return when (val res = listChildrenDetailed(context, treeUri, parentDocumentUri)) {
            is SafListResult.Success -> res.children
            is SafListResult.Error -> emptyList()
        }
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
            } else if (target.size > 0L) {
                total += target.size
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
