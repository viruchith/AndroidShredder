package com.viruchith.shredder.browser

/**
 * FileSelectionLogic isolates file-selection and state mutation rules
 * from Jetpack Compose UI state management.
 * Generic over item type so both java.io.File and StorageTarget are supported cleanly.
 */
object FileSelectionLogic {

    /**
     * Toggles an item's selection state within a list of selected items.
     */
    fun <T> toggleSelection(selectedItems: List<T>, item: T): List<T> {
        val selectedSet = selectedItems.toHashSet()
        return if (selectedSet.contains(item)) {
            selectedItems.filter { it != item }
        } else {
            selectedItems + item
        }
    }

    /**
     * Selects all current items, adding them to the selected list if not already present.
     */
    fun <T> selectAll(selectedItems: List<T>, currentItems: List<T>): List<T> {
        val selectedSet = selectedItems.toHashSet()
        val mutable = selectedItems.toMutableList()
        currentItems.forEach { item ->
            if (selectedSet.add(item)) {
                mutable.add(item)
            }
        }
        return mutable
    }

    /**
     * Deselects all items present in the current view from the selected list.
     */
    fun <T> deselectAll(selectedItems: List<T>, currentItems: List<T>): List<T> {
        val currentSet = currentItems.toHashSet()
        return selectedItems.filter { !currentSet.contains(it) }
    }

    /**
     * Checks if all items in the current directory listing are selected.
     */
    fun <T> isAllSelected(selectedItems: List<T>, currentItems: List<T>): Boolean {
        if (currentItems.isEmpty()) return false
        val selectedSet = selectedItems.toHashSet()
        return currentItems.all { selectedSet.contains(it) }
    }
}
