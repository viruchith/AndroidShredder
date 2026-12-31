package com.viruchith.shredder.storage

import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory target repository to prevent TransactionTooLargeException when passing
 * target selections to ShredderService via Intent extras.
 */
object StorageTargetRepository {

    private val targetBatches = ConcurrentHashMap<String, List<StorageTarget>>()

    fun putTargets(sessionId: String, targets: List<StorageTarget>) {
        targetBatches[sessionId] = targets
    }

    fun getTargets(sessionId: String): List<StorageTarget>? {
        return targetBatches[sessionId]
    }

    fun removeTargets(sessionId: String): List<StorageTarget>? {
        return targetBatches.remove(sessionId)
    }

    fun clear() {
        targetBatches.clear()
    }
}
