package com.viruchith.shredder.browser

import com.viruchith.shredder.MainActivity.SortOrder
import com.viruchith.shredder.MainActivity.SortType
import java.io.File

/**
 * Pure Kotlin representation of a browsable item (file or directory) across direct POSIX files
 * and Storage Access Framework (SAF) document trees.
 */
data class BrowserNode<T>(
    val id: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val exists: Boolean = true,
    val item: T
)

/**
 * FileBrowserModel encapsulates pure, testable logic for listing, searching, and sorting files
 * and generic storage entries (both POSIX Files and SAF documents).
 */
object FileBrowserModel {

    /**
     * Filters, searches, and sorts generic browser nodes.
     * Ensures folders/directories always appear at the top, followed by files,
     * each sorted according to the requested sort type and order.
     */
    fun <T> processNodes(
        nodes: List<BrowserNode<T>>,
        searchQuery: String,
        sortType: SortType,
        sortOrder: SortOrder
    ): List<BrowserNode<T>> {
        var list = nodes.filter { it.exists }

        if (searchQuery.isNotEmpty()) {
            list = list.filter { it.name.contains(searchQuery, ignoreCase = true) }
        }

        list = when (sortType) {
            SortType.NAME -> list.sortedBy { it.name.lowercase() }
            SortType.SIZE -> list.sortedBy { it.size }
            SortType.DATE -> list.sortedBy { it.lastModified }
        }

        if (sortOrder == SortOrder.DESC) {
            list = list.reversed()
        }

        return list.sortedWith(compareBy { !it.isDirectory })
    }

    /**
     * Filters, searches, and sorts a list of files.
     * Ensures folders/directories always appear at the top, followed by files,
     * each sorted according to the requested sort type and order.
     */
    fun processFiles(
        files: List<File>,
        searchQuery: String,
        sortType: SortType,
        sortOrder: SortOrder
    ): List<File> {
        val nodes = files.map { file ->
            BrowserNode(
                id = file.absolutePath,
                name = file.name,
                isDirectory = file.isDirectory,
                size = if (file.isDirectory) 0L else file.length(),
                lastModified = file.lastModified(),
                exists = file.exists(),
                item = file
            )
        }
        return processNodes(nodes, searchQuery, sortType, sortOrder).map { it.item }
    }

    /**
     * Safely lists files within a given directory.
     * Returns an empty list if directory is missing, unreadable, or not a directory.
     */
    fun listDirContent(dir: File): List<File> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles()?.toList() ?: emptyList()
    }
}
