package com.viruchith.shredder

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.DocumentsContract
import android.system.ErrnoException
import android.system.OsConstants
import androidx.documentfile.provider.DocumentFile
import com.viruchith.shredder.storage.SafHelper
import com.viruchith.shredder.storage.StorageTarget
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.io.SyncFailedException
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.log10
import kotlin.math.pow

/**
 * ShredderEngine is the core logic provider for secure file deletion.
 * It implements configurable multi-pass overwrite algorithms designed to thwart data recovery
 * from magnetic and solid-state storage media, supporting both direct POSIX files and
 * Storage Access Framework (SAF) document URIs on SD cards and USB OTG devices.
 */
object ShredderEngine {
    // Buffer size for overwrite operations (1 MB)
    private const val SHRED_BUFFER_BYTES = 1024 * 1024

    // Maximum console log entries retained in memory
    private const val MAX_CONSOLE_LOG_ENTRIES = 200

    // Maximum files queued for parallel shredding
    private const val MAX_SHRED_QUEUE_SIZE = 1024

    // SecureRandom is used for cryptographic-strength entropy in random passes.
    private val random = SecureRandom()

    /**
     * ThreadPoolExecutor manages parallel shredding of multiple files.
     * Uses a bounded queue to prevent OOM when shredding large file lists.
     * CallerRunsPolicy ensures no tasks are silently dropped.
     */
    private val executor = ThreadPoolExecutor(
        Runtime.getRuntime().availableProcessors(),
        Runtime.getRuntime().availableProcessors(),
        60L, TimeUnit.SECONDS,
        ArrayBlockingQueue(MAX_SHRED_QUEUE_SIZE),
        ThreadPoolExecutor.CallerRunsPolicy()
    )

    // State flows for real-time UI updates.
    val progressFlow = MutableStateFlow(0f)
    val currentPassFlow = MutableStateFlow("")
    val consoleLogFlow = MutableStateFlow<List<String>>(emptyList())
    val refreshTrigger = MutableStateFlow(0)
    val freeSpaceWipeStateFlow = MutableStateFlow(FreeSpaceWipeState())
    val freeSpaceWipeProgressFlow = MutableStateFlow(0f)
    val freeSpaceWipeStatusFlow = MutableStateFlow("")
    val freeSpaceWipeLogFlow = MutableStateFlow<List<String>>(emptyList())
    val destructiveOperationFlow = MutableStateFlow<String?>(null)
    val currentAlgorithmFlow = MutableStateFlow<ShredAlgorithm>(ShredAlgorithm.Standard)
    val deleteAfterShredFlow = MutableStateFlow(false)
    val allowHighRiskOverrideFlow = MutableStateFlow(false)

    // AtomicLongs ensure thread-safe progress tracking across parallel shredding tasks.
    private var totalBytesToShred = AtomicLong(0L)
    private var shreddedBytes = AtomicLong(0L)
    private val cancelTokens = ConcurrentHashMap<String, Boolean>()
    private val operationLock = Any()
    private val initLock = Any()

    // The currently selected secure deletion algorithm
    var currentAlgorithm: ShredAlgorithm = ShredAlgorithm.Standard
        private set

    // Whether individual shred runs delete files and folders after overwriting (default: false / in-place only)
    var deleteAfterShred: Boolean = false
        private set

    // Whether overridable high-risk paths (primary top-level user dirs & Android subdirs) bypass the warning filter
    var allowHighRiskOverride: Boolean = false
        private set

    private var preferences: ShredderPreferences? = null

    private const val WIPE_BUFFER_BYTES = 1024 * 1024
    private const val WIPE_CHUNK_BYTES = 512L * 1024L * 1024L
    private const val WIPE_SYNC_INTERVAL_BYTES = 64L * 1024L * 1024L
    private const val WIPE_PROGRESS_UPDATE_INTERVAL_BYTES = 8L * 1024L * 1024L
    private const val WIPE_YIELD_INTERVAL_BYTES = 32L * 1024L * 1024L
    private const val WIPE_YIELD_SLEEP_MS = 10L

    /**
     * Initializes the ShredderEngine, loading previously persisted algorithm and deletion settings.
     * Safe and idempotent across MainActivity and ShredderService entry points.
     */
    fun init(context: Context) {
        synchronized(initLock) {
            if (preferences != null) return
            val prefs = ShredderPreferences.getInstance(context.applicationContext)
            preferences = prefs
            val savedAlgorithm = prefs.getSelectedAlgorithm()
            currentAlgorithm = savedAlgorithm
            currentAlgorithmFlow.value = savedAlgorithm
            val deleteEnabled = prefs.isDeleteAfterShredEnabled()
            deleteAfterShred = deleteEnabled
            deleteAfterShredFlow.value = deleteEnabled
            val overrideEnabled = prefs.isAllowHighRiskOverrideEnabled()
            allowHighRiskOverride = overrideEnabled
            allowHighRiskOverrideFlow.value = overrideEnabled
        }
    }

    /**
     * Updates the active shredding algorithm and persists the configuration.
     */
    fun setAlgorithm(algo: ShredAlgorithm, context: Context? = null) {
        synchronized(initLock) {
            if (preferences == null && context != null) {
                init(context)
            }
            currentAlgorithm = algo
            currentAlgorithmFlow.value = algo
            preferences?.setSelectedAlgorithm(algo)
        }
    }

    /**
     * Updates whether individual shred runs delete files/folders after overwriting and persists it.
     */
    fun setDeleteAfterShred(enabled: Boolean, context: Context? = null) {
        synchronized(initLock) {
            if (preferences == null && context != null) {
                init(context)
            }
            deleteAfterShred = enabled
            deleteAfterShredFlow.value = enabled
            preferences?.setDeleteAfterShredEnabled(enabled)
        }
    }

    /**
     * Updates whether overridable high-risk paths can proceed without the warning filter and persists it.
     */
    fun setAllowHighRiskOverride(enabled: Boolean, context: Context? = null) {
        synchronized(initLock) {
            if (preferences == null && context != null) {
                init(context)
            }
            allowHighRiskOverride = enabled
            allowHighRiskOverrideFlow.value = enabled
            preferences?.setAllowHighRiskOverrideEnabled(enabled)
        }
    }

    /**
     * Entry point for a shredding session on POSIX files.
     */
    fun shredFiles(
        files: List<File>,
        deleteAfterShred: Boolean = this.deleteAfterShred,
        onComplete: () -> Unit
    ) {
        if (!tryAcquireOperation("FILE_SHRED")) {
            addConsoleLog("[Blocked] Another destructive operation is already running.")
            onComplete()
            return
        }

        val sessionAlgorithm = currentAlgorithm
        val modeLabel = if (deleteAfterShred) "Shred & Delete" else "Shred in place"
        val totalSize = calculateTotalSize(files)
        totalBytesToShred.set(totalSize)
        shreddedBytes.set(0L)
        progressFlow.value = 0f
        currentPassFlow.value = "Preparing..."
        addConsoleLog(
            "[Started Session] Algorithm: ${sessionAlgorithm.name} | Mode: $modeLabel | Total size: ${formatSize(totalSize)}"
        )

        if (files.isEmpty()) {
            releaseOperation("FILE_SHRED")
            onComplete()
            return
        }

        val remaining = AtomicInteger(files.size)
        files.forEach { file ->
            executor.execute {
                try {
                    recursiveShred(file, mutableSetOf(), sessionAlgorithm, deleteAfterShred)
                } finally {
                    if (remaining.decrementAndGet() == 0) {
                        finishShredSession(onComplete)
                    }
                }
            }
        }
    }

    /**
     * Unified entry point for shredding both POSIX FileTarget and SAF SafTarget items.
     */
    fun shredTargets(
        context: Context,
        targets: List<StorageTarget>,
        deleteAfterShred: Boolean = this.deleteAfterShred,
        onComplete: () -> Unit
    ) {
        if (!tryAcquireOperation("FILE_SHRED")) {
            addConsoleLog("[Blocked] Another destructive operation is already running.")
            onComplete()
            return
        }

        val appContext = context.applicationContext
        val sessionAlgorithm = currentAlgorithm
        val modeLabel = if (deleteAfterShred) "Shred & Delete" else "Shred in place"
        val totalSize = calculateTotalSizeForTargets(appContext, targets)
        totalBytesToShred.set(totalSize)
        shreddedBytes.set(0L)
        progressFlow.value = 0f
        currentPassFlow.value = "Preparing..."
        addConsoleLog(
            "[Started Session] Algorithm: ${sessionAlgorithm.name} | Mode: $modeLabel | Total size: ${formatSize(totalSize)}"
        )

        if (targets.isEmpty()) {
            releaseOperation("FILE_SHRED")
            onComplete()
            return
        }

        val remaining = AtomicInteger(targets.size)
        targets.forEach { target ->
            executor.execute {
                try {
                    when (target) {
                        is StorageTarget.FileTarget ->
                            recursiveShred(
                                target.file,
                                mutableSetOf(),
                                sessionAlgorithm,
                                deleteAfterShred
                            )
                        is StorageTarget.SafTarget ->
                            recursiveShredSaf(
                                appContext,
                                target,
                                mutableSetOf(),
                                sessionAlgorithm,
                                deleteAfterShred
                            )
                    }
                } finally {
                    if (remaining.decrementAndGet() == 0) {
                        finishShredSession(onComplete)
                    }
                }
            }
        }
    }

    private fun finishShredSession(onComplete: () -> Unit) {
        progressFlow.value = 1.0f
        currentPassFlow.value = ""
        refreshTrigger.value += 1
        releaseOperation("FILE_SHRED")
        onComplete()
        addConsoleLog("[Session Completed]")
    }

    fun isAnyDestructiveOperationRunning(): Boolean = destructiveOperationFlow.value != null

    fun requestCancelFreeSpaceWipe(sessionId: String): Boolean {
        if (!cancelTokens.containsKey(sessionId)) return false
        cancelTokens[sessionId] = true
        addFreeSpaceWipeLog("[session=$sessionId] Cancellation requested by user.")
        return true
    }

    fun cancelFreeSpaceWipe(sessionId: String) {
        cancelTokens[sessionId] = true
    }

    fun newSessionId(): String = UUID.randomUUID().toString()

    fun computeFreeSpaceWipeProgress(writtenBytes: Long, estimatedFreeBytes: Long): Float {
        if (estimatedFreeBytes <= 0L) return 0f
        val ratio = writtenBytes.toDouble() / estimatedFreeBytes.toDouble()
        return minOf(0.99f, ratio.toFloat())
    }

    fun wipeFreeSpaceSafely(
        wipeDir: File,
        sessionId: String,
        onProgress: (bytesWritten: Long, totalEstimated: Long) -> Unit,
        onComplete: (FreeSpaceWipeResult) -> Unit
    ) {
        val operationId = "FREE_SPACE_WIPE_ONLY:$sessionId"
        if (!tryAcquireOperation(operationId)) {
            val reason = "Another destructive operation is already running."
            updateFreeSpaceState(
                sessionId = sessionId,
                status = FreeSpaceWipeStatus.FAILED,
                writtenBytes = 0L,
                estimatedFreeBytes = 0L,
                progress = 0f,
                message = reason
            )
            onComplete(FreeSpaceWipeResult.Failed(sessionId, 0L, 0L, reason))
            return
        }

        cancelTokens[sessionId] = false
        if (!wipeDir.exists() && !wipeDir.mkdirs()) {
            val reason = "Unable to create wipe directory."
            updateFreeSpaceState(
                sessionId = sessionId,
                status = FreeSpaceWipeStatus.FAILED,
                writtenBytes = 0L,
                estimatedFreeBytes = 0L,
                progress = 0f,
                message = "Failed: $reason"
            )
            onComplete(FreeSpaceWipeResult.Failed(sessionId, 0L, 0L, reason))
            releaseOperation(operationId)
            cancelTokens.remove(sessionId)
            return
        }

        val estimatedFreeBytes = try {
            StatFs(wipeDir.absolutePath).availableBytes.coerceAtLeast(1L)
        } catch (_: Exception) {
            wipeDir.usableSpace.coerceAtLeast(1L)
        }

        updateFreeSpaceState(
            sessionId = sessionId,
            status = FreeSpaceWipeStatus.WRITING,
            writtenBytes = 0L,
            estimatedFreeBytes = estimatedFreeBytes,
            progress = 0f,
            message = "Writing..."
        )
        freeSpaceWipeStatusFlow.value = "Writing... 0 B"
        addFreeSpaceWipeLog("[session=$sessionId] Started. Estimated free bytes: $estimatedFreeBytes")

        executor.execute {
            val writtenBytes = AtomicLong(0L)
            var completedByEnospc = false
            var failure: Throwable? = null
            val sessionDir = File(wipeDir, sessionId)

            try {
                ensureWipeSessionDir(wipeDir, sessionDir)
                val pass = currentAlgorithm.passes.firstOrNull() ?: ShredPass(
                    PassType.RANDOM,
                    "Random entropy"
                )
                var chunkIndex = 0
                var shouldStop = false

                while (!shouldStop) {
                    if (isCancelRequested(sessionId)) break

                    val chunkFile = File(sessionDir, "wipe_${chunkIndex++}.bin")
                    ensurePathWithin(sessionDir, chunkFile)

                    try {
                        RandomAccessFile(chunkFile, "rw").use { raf ->
                            val buffer = ByteArray(WIPE_BUFFER_BYTES)
                            var chunkWritten = 0L

                            while (chunkWritten < WIPE_CHUNK_BYTES) {
                                if (isCancelRequested(sessionId)) {
                                    shouldStop = true
                                    break
                                }

                                val toWrite = minOf(
                                    buffer.size.toLong(),
                                    WIPE_CHUNK_BYTES - chunkWritten
                                ).toInt()
                                fillBufferForPass(
                                    buffer,
                                    toWrite,
                                    pass,
                                    writtenBytes.get() + chunkWritten
                                )
                                raf.write(buffer, 0, toWrite)

                                chunkWritten += toWrite
                                val totalWritten = writtenBytes.addAndGet(toWrite.toLong())

                                if (totalWritten % WIPE_SYNC_INTERVAL_BYTES < toWrite ||
                                    totalWritten >= estimatedFreeBytes - WIPE_SYNC_INTERVAL_BYTES
                                ) {
                                    raf.fd.sync()
                                }

                                if (totalWritten % WIPE_YIELD_INTERVAL_BYTES < toWrite) {
                                    try {
                                        Thread.sleep(WIPE_YIELD_SLEEP_MS)
                                    } catch (_: InterruptedException) {
                                        Thread.currentThread().interrupt()
                                    }
                                }

                                if (totalWritten % WIPE_PROGRESS_UPDATE_INTERVAL_BYTES < toWrite ||
                                    totalWritten >= estimatedFreeBytes - WIPE_PROGRESS_UPDATE_INTERVAL_BYTES
                                ) {
                                    val progress =
                                        computeFreeSpaceWipeProgress(totalWritten, estimatedFreeBytes)
                                    freeSpaceWipeProgressFlow.value = progress
                                    freeSpaceWipeStatusFlow.value =
                                        "Writing... ${formatSize(totalWritten)}"
                                    onProgress(totalWritten, estimatedFreeBytes)
                                    updateFreeSpaceState(
                                        sessionId = sessionId,
                                        status = FreeSpaceWipeStatus.WRITING,
                                        writtenBytes = totalWritten,
                                        estimatedFreeBytes = estimatedFreeBytes,
                                        progress = progress,
                                        message = "Writing... ${formatSize(totalWritten)}"
                                    )
                                }
                            }

                            raf.fd.sync()
                        }
                    } catch (io: Throwable) {
                        val remaining = try {
                            StatFs(wipeDir.absolutePath).availableBytes
                        } catch (_: Exception) {
                            null
                        }
                        if (isOutOfSpaceFailure(io, remaining)) {
                            completedByEnospc = true
                            shouldStop = true
                        } else {
                            throw io
                        }
                    }
                }
            } catch (t: Throwable) {
                val remaining = try {
                    StatFs(wipeDir.absolutePath).availableBytes
                } catch (_: Exception) {
                    null
                }
                if (isOutOfSpaceFailure(t, remaining)) {
                    completedByEnospc = true
                } else {
                    failure = t
                }
            }

            updateFreeSpaceState(
                sessionId = sessionId,
                status = FreeSpaceWipeStatus.CLEANING_UP,
                writtenBytes = writtenBytes.get(),
                estimatedFreeBytes = estimatedFreeBytes,
                progress = freeSpaceWipeProgressFlow.value,
                message = "Cleaning up..."
            )
            freeSpaceWipeStatusFlow.value = "Cleaning up..."

            val cleanupErrors = cleanupWipeArtifacts(sessionDir)
            val result = finalizeFreeSpaceResult(
                sessionId = sessionId,
                writtenBytes = writtenBytes.get(),
                estimatedFreeBytes = estimatedFreeBytes,
                completedByEnospc = completedByEnospc,
                finalFailure = failure ?: cleanupErrors.firstOrNull()
            )

            cancelTokens.remove(sessionId)
            releaseOperation(operationId)
            onComplete(result)
        }
    }

    /**
     * Executes a Free Space Wipe on an external SD card or USB OTG volume accessed via SAF.
     * Uses 512 MB chunk files (compatible with FAT32/exFAT/ext4) inside a temporary hidden session
     * folder and cleans up all created SAF documents on completion or cancellation.
     */
    fun wipeFreeSpaceSafelySaf(
        context: Context,
        treeUri: Uri,
        sessionId: String,
        onComplete: (FreeSpaceWipeResult) -> Unit
    ) {
        val operationId = "FREE_SPACE_WIPE_ONLY:$sessionId"
        if (!tryAcquireOperation(operationId)) {
            val reason = "Another destructive operation is already running."
            updateFreeSpaceState(sessionId, FreeSpaceWipeStatus.FAILED, 0L, 0L, 0f, reason)
            onComplete(FreeSpaceWipeResult.Failed(sessionId, 0L, 0L, reason))
            return
        }

        val appContext = context.applicationContext
        cancelTokens[sessionId] = false

        val estimatedFreeBytes =
            (SafHelper.queryAvailableBytes(appContext, treeUri) ?: 1L).coerceAtLeast(1L)

        updateFreeSpaceState(
            sessionId = sessionId,
            status = FreeSpaceWipeStatus.WRITING,
            writtenBytes = 0L,
            estimatedFreeBytes = estimatedFreeBytes,
            progress = 0f,
            message = "Writing..."
        )
        freeSpaceWipeStatusFlow.value = "Writing... 0 B"
        addFreeSpaceWipeLog("[session=$sessionId] Started SAF free space wipe.")

        executor.execute {
            val resolver = appContext.contentResolver
            val rootDocUri = SafHelper.getRootDocumentUri(treeUri)
            val writtenBytes = AtomicLong(0L)
            var completedByEnospc = false
            var failure: Throwable? = null
            var sessionDirUri: Uri? = null
            val createdChunkUris = mutableListOf<Uri>()

            try {
                sessionDirUri = DocumentsContract.createDocument(
                    resolver,
                    rootDocUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    ".shredder_wipe_$sessionId"
                ) ?: throw IOException("Unable to create wipe directory on external storage.")

                val pass = currentAlgorithm.passes.firstOrNull() ?: ShredPass(
                    PassType.RANDOM,
                    "Random entropy"
                )
                var chunkIndex = 0
                var shouldStop = false

                while (!shouldStop) {
                    if (isCancelRequested(sessionId)) break

                    val chunkUri = DocumentsContract.createDocument(
                        resolver,
                        sessionDirUri,
                        "application/octet-stream",
                        "wipe_${chunkIndex++}.bin"
                    ) ?: throw IOException("Unable to allocate temporary wipe file on external storage.")
                    createdChunkUris.add(chunkUri)

                    try {
                        val mode = "rw"
                        val pfd = try {
                            resolver.openFileDescriptor(chunkUri, mode)
                        } catch (_: Exception) {
                            resolver.openFileDescriptor(chunkUri, "w")
                        } ?: throw IOException("Unable to open external wipe file for writing.")

                        pfd.use { descriptor ->
                            FileOutputStream(descriptor.fileDescriptor).use { fos ->
                                val buffer = ByteArray(WIPE_BUFFER_BYTES)
                                var chunkWritten = 0L

                                while (chunkWritten < WIPE_CHUNK_BYTES) {
                                    if (isCancelRequested(sessionId)) {
                                        shouldStop = true
                                        break
                                    }

                                    val toWrite = minOf(
                                        buffer.size.toLong(),
                                        WIPE_CHUNK_BYTES - chunkWritten
                                    ).toInt()
                                    fillBufferForPass(
                                        buffer,
                                        toWrite,
                                        pass,
                                        writtenBytes.get() + chunkWritten
                                    )
                                    fos.write(buffer, 0, toWrite)

                                    chunkWritten += toWrite
                                    val totalWritten = writtenBytes.addAndGet(toWrite.toLong())

                                    if (totalWritten % WIPE_SYNC_INTERVAL_BYTES < toWrite ||
                                        totalWritten >= estimatedFreeBytes - WIPE_SYNC_INTERVAL_BYTES
                                    ) {
                                        fos.flush()
                                        descriptor.fileDescriptor.sync()
                                    }

                                    if (totalWritten % WIPE_YIELD_INTERVAL_BYTES < toWrite) {
                                        try {
                                            Thread.sleep(WIPE_YIELD_SLEEP_MS)
                                        } catch (_: InterruptedException) {
                                            Thread.currentThread().interrupt()
                                        }
                                    }

                                    if (totalWritten % WIPE_PROGRESS_UPDATE_INTERVAL_BYTES < toWrite ||
                                        totalWritten >= estimatedFreeBytes - WIPE_PROGRESS_UPDATE_INTERVAL_BYTES
                                    ) {
                                        val progress = computeFreeSpaceWipeProgress(
                                            totalWritten,
                                            estimatedFreeBytes
                                        )
                                        freeSpaceWipeProgressFlow.value = progress
                                        freeSpaceWipeStatusFlow.value =
                                            "Writing... ${formatSize(totalWritten)}"
                                        updateFreeSpaceState(
                                            sessionId = sessionId,
                                            status = FreeSpaceWipeStatus.WRITING,
                                            writtenBytes = totalWritten,
                                            estimatedFreeBytes = estimatedFreeBytes,
                                            progress = progress,
                                            message = "Writing... ${formatSize(totalWritten)}"
                                        )
                                    }
                                }

                                fos.flush()
                                descriptor.fileDescriptor.sync()
                            }
                        }
                    } catch (t: Throwable) {
                        val remaining = SafHelper.queryAvailableBytes(appContext, treeUri)
                        if (isOutOfSpaceFailure(t, remaining)) {
                            completedByEnospc = true
                            shouldStop = true
                        } else {
                            throw t
                        }
                    }
                }
            } catch (t: Throwable) {
                val remaining = SafHelper.queryAvailableBytes(appContext, treeUri)
                if (isOutOfSpaceFailure(t, remaining)) {
                    completedByEnospc = true
                } else {
                    failure = t
                }
            }

            updateFreeSpaceState(
                sessionId = sessionId,
                status = FreeSpaceWipeStatus.CLEANING_UP,
                writtenBytes = writtenBytes.get(),
                estimatedFreeBytes = estimatedFreeBytes,
                progress = freeSpaceWipeProgressFlow.value,
                message = "Cleaning up..."
            )
            freeSpaceWipeStatusFlow.value = "Cleaning up..."

            var cleanupError: Throwable? = null
            createdChunkUris.forEach { chunkUri ->
                try {
                    secureDeleteSafTempFile(appContext, chunkUri)
                } catch (t: Throwable) {
                    if (cleanupError == null) cleanupError = t
                }
            }
            sessionDirUri?.let { dirUri ->
                try {
                    if (!DocumentsContract.deleteDocument(resolver, dirUri)) {
                        DocumentFile.fromSingleUri(appContext, dirUri)?.delete()
                    }
                } catch (t: Throwable) {
                    if (cleanupError == null) cleanupError = t
                }
            }

            val result = finalizeFreeSpaceResult(
                sessionId = sessionId,
                writtenBytes = writtenBytes.get(),
                estimatedFreeBytes = estimatedFreeBytes,
                completedByEnospc = completedByEnospc,
                finalFailure = failure ?: cleanupError
            )

            cancelTokens.remove(sessionId)
            releaseOperation(operationId)
            onComplete(result)
        }
    }

    private fun finalizeFreeSpaceResult(
        sessionId: String,
        writtenBytes: Long,
        estimatedFreeBytes: Long,
        completedByEnospc: Boolean,
        finalFailure: Throwable?
    ): FreeSpaceWipeResult {
        val cancelled = isCancelRequested(sessionId)
        return when {
            finalFailure != null -> {
                val msg = finalFailure.message ?: "Unknown error"
                updateFreeSpaceState(
                    sessionId = sessionId,
                    status = FreeSpaceWipeStatus.FAILED,
                    writtenBytes = writtenBytes,
                    estimatedFreeBytes = estimatedFreeBytes,
                    progress = freeSpaceWipeProgressFlow.value,
                    message = "Failed: $msg"
                )
                freeSpaceWipeStatusFlow.value = "Failed: $msg"
                addFreeSpaceWipeLog("[session=$sessionId] Failed: $msg")
                FreeSpaceWipeResult.Failed(sessionId, writtenBytes, estimatedFreeBytes, msg)
            }

            cancelled -> {
                updateFreeSpaceState(
                    sessionId = sessionId,
                    status = FreeSpaceWipeStatus.CANCELLED,
                    writtenBytes = writtenBytes,
                    estimatedFreeBytes = estimatedFreeBytes,
                    progress = freeSpaceWipeProgressFlow.value,
                    message = "Cancelled"
                )
                freeSpaceWipeStatusFlow.value = "Cancelled"
                addFreeSpaceWipeLog("[session=$sessionId] Cancelled after writing $writtenBytes bytes.")
                FreeSpaceWipeResult.Cancelled(sessionId, writtenBytes, estimatedFreeBytes)
            }

            completedByEnospc || writtenBytes > 0L -> {
                updateFreeSpaceState(
                    sessionId = sessionId,
                    status = FreeSpaceWipeStatus.COMPLETED,
                    writtenBytes = writtenBytes,
                    estimatedFreeBytes = estimatedFreeBytes,
                    progress = 1.0f,
                    message = "Completed"
                )
                freeSpaceWipeProgressFlow.value = 1.0f
                freeSpaceWipeStatusFlow.value = "Completed"
                addFreeSpaceWipeLog("[session=$sessionId] Completed. Written bytes: $writtenBytes")
                FreeSpaceWipeResult.Completed(sessionId, writtenBytes, estimatedFreeBytes)
            }

            else -> {
                val msg = "No bytes were written before termination."
                updateFreeSpaceState(
                    sessionId = sessionId,
                    status = FreeSpaceWipeStatus.FAILED,
                    writtenBytes = writtenBytes,
                    estimatedFreeBytes = estimatedFreeBytes,
                    progress = freeSpaceWipeProgressFlow.value,
                    message = "Failed: No bytes were written"
                )
                freeSpaceWipeStatusFlow.value = "Failed: No bytes were written"
                addFreeSpaceWipeLog("[session=$sessionId] Failed: $msg")
                FreeSpaceWipeResult.Failed(sessionId, writtenBytes, estimatedFreeBytes, msg)
            }
        }
    }

    fun wipeFreeSpaceSafely(
        storageDir: File,
        sessionId: String,
        onComplete: (FreeSpaceWipeResult) -> Unit
    ) {
        wipeFreeSpaceSafely(
            wipeDir = storageDir,
            sessionId = sessionId,
            onProgress = { _, _ -> },
            onComplete = onComplete
        )
    }

    private fun addConsoleLog(message: String) {
        val currentLogs = consoleLogFlow.value.toMutableList()
        currentLogs.add(message)
        if (currentLogs.size > MAX_CONSOLE_LOG_ENTRIES) {
            consoleLogFlow.value = currentLogs.drop(currentLogs.size - MAX_CONSOLE_LOG_ENTRIES)
        } else {
            consoleLogFlow.value = currentLogs
        }
    }

    /**
     * Recursively calculates the total byte size of all files in a list.
     */
    fun calculateTotalSize(files: List<File>, visited: MutableSet<String> = mutableSetOf()): Long {
        var size = 0L
        files.forEach { file ->
            try {
                if (!file.exists()) return@forEach
                val canonical = file.canonicalPath
                if (visited.add(canonical)) {
                    if (file.isDirectory) {
                        val children = file.listFiles()
                        if (children != null) {
                            size += calculateTotalSize(children.toList(), visited)
                        }
                    } else {
                        size += file.length()
                    }
                }
            } catch (_: Exception) {
            }
        }
        return size
    }

    fun calculateTotalSizeForTargets(context: Context, targets: List<StorageTarget>): Long {
        val files = targets.filterIsInstance<StorageTarget.FileTarget>().map { it.file }
        val safTargets = targets.filterIsInstance<StorageTarget.SafTarget>()
        val fileBytes = if (files.isNotEmpty()) calculateTotalSize(files) else 0L
        val safBytes = if (safTargets.isNotEmpty()) SafHelper.calculateTotalSize(context, safTargets) else 0L
        return fileBytes + safBytes
    }

    /**
     * Recursively counts the total number of files safely, guarding against recursion loops.
     */
    fun countFiles(files: List<File>, visited: MutableSet<String> = mutableSetOf()): Int {
        var count = 0
        files.forEach { file ->
            try {
                if (!file.exists()) return@forEach
                val canonical = file.canonicalPath
                if (visited.add(canonical)) {
                    if (file.isDirectory) {
                        val children = file.listFiles()
                        if (children != null) {
                            count += countFiles(children.toList(), visited)
                        }
                    } else {
                        count++
                    }
                }
            } catch (_: Exception) {
            }
        }
        return count
    }

    fun countFilesForTargets(context: Context, targets: List<StorageTarget>): Int {
        val files = targets.filterIsInstance<StorageTarget.FileTarget>().map { it.file }
        val safTargets = targets.filterIsInstance<StorageTarget.SafTarget>()
        val fileCount = if (files.isNotEmpty()) countFiles(files) else 0
        val safCount = if (safTargets.isNotEmpty()) SafHelper.countFiles(context, safTargets) else 0
        return fileCount + safCount
    }

    private fun recursiveShred(
        file: File,
        visited: MutableSet<String>,
        algorithm: ShredAlgorithm,
        deleteAfterShred: Boolean
    ) {
        try {
            if (!file.exists()) {
                addConsoleLog("[Warning] Skipping non-existent file/folder: ${file.name}")
                return
            }

            val canonical = file.canonicalPath
            if (!visited.add(canonical)) {
                addConsoleLog("[Warning] Circular path or duplicate file ignored: ${file.name}")
                return
            }

            if (file.isDirectory) {
                val children = file.listFiles()
                if (children == null) {
                    addConsoleLog("[Error] Directory unreadable or access denied: ${file.name}")
                    return
                }
                children.forEach { recursiveShred(it, visited, algorithm, deleteAfterShred) }
                if (deleteAfterShred && !file.delete()) {
                    addConsoleLog("[Error] Failed to delete directory: ${file.name}")
                }
            } else {
                secureShred(file, algorithm, deleteAfterShred)
            }
        } catch (e: Exception) {
            addConsoleLog("[Failed] Error shredding ${file.name}: ${e.message}")
        }
    }

    private fun recursiveShredSaf(
        context: Context,
        target: StorageTarget.SafTarget,
        visited: MutableSet<String>,
        algorithm: ShredAlgorithm,
        deleteAfterShred: Boolean
    ) {
        try {
            if (!visited.add(target.uri.toString())) {
                addConsoleLog("[Warning] Duplicate SAF document ignored: ${target.name}")
                return
            }

            if (target.isDirectory) {
                val children = SafHelper.listChildren(context, target.treeUri, target.uri)
                children.forEach { child ->
                    recursiveShredSaf(context, child, visited, algorithm, deleteAfterShred)
                }
                if (deleteAfterShred) {
                    val deleted = try {
                        DocumentsContract.deleteDocument(context.contentResolver, target.uri)
                    } catch (_: Exception) {
                        DocumentFile.fromSingleUri(context, target.uri)?.delete() ?: false
                    }
                    if (!deleted) {
                        addConsoleLog("[Error] Failed to delete SAF directory: ${target.name}")
                    }
                }
            } else {
                secureShredSaf(context, target, algorithm, deleteAfterShred)
            }
        } catch (e: Exception) {
            addConsoleLog("[Failed] Error shredding ${target.name}: ${e.message}")
        }
    }

    private fun secureShred(file: File, algorithm: ShredAlgorithm, deleteAfterShred: Boolean) {
        val fileName = file.name
        val length = file.length()
        addConsoleLog("[Started] $fileName")

        val totalPasses = algorithm.passes.size
        var currentPassIndex = 0

        try {
            if (length > 0) {
                RandomAccessFile(file, "rw").use { raf ->
                    algorithm.passes.forEachIndexed { index, pass ->
                        currentPassIndex = index
                        val passIndex = index + 1
                        currentPassFlow.value = "Pass $passIndex of $totalPasses (${pass.label})"
                        addConsoleLog("[Pass $passIndex/$totalPasses | ${pass.label}] $fileName")
                        performPass(raf, length, pass, algorithm)
                        raf.fd.sync()
                    }
                }
            } else {
                updateProgress(0, algorithm)
            }

            if (deleteAfterShred) {
                val randomName = randomAlphaNumeric(16)
                val renamedFile = File(file.parent, randomName)
                if (file.renameTo(renamedFile)) {
                    RandomAccessFile(renamedFile, "rw").use { it.setLength(0) }
                    if (!renamedFile.delete()) {
                        renamedFile.deleteOnExit()
                    }
                } else {
                    if (!file.delete()) {
                        file.deleteOnExit()
                    }
                }
                addConsoleLog("[Deleted] $fileName")
            } else {
                addConsoleLog("[Shredded in place] $fileName")
            }
        } catch (e: Exception) {
            addConsoleLog("[Failed] $fileName: ${e.message}")
            val remaining = (length * totalPasses) - (length * currentPassIndex)
            updateProgress(maxOf(0, remaining), algorithm)
            if (deleteAfterShred && !file.delete()) {
                file.deleteOnExit()
            }
        }
    }

    private fun secureShredSaf(
        context: Context,
        target: StorageTarget.SafTarget,
        algorithm: ShredAlgorithm,
        deleteAfterShred: Boolean
    ) {
        val resolver = context.contentResolver
        val fileName = target.name
        var length = target.size
        addConsoleLog("[Started] $fileName")

        val totalPasses = algorithm.passes.size
        var currentPassIndex = 0

        try {
            val rwPfd: ParcelFileDescriptor? = try {
                resolver.openFileDescriptor(target.uri, "rw")
            } catch (_: Exception) {
                null
            }

            if (rwPfd != null) {
                rwPfd.use { pfd ->
                    FileOutputStream(pfd.fileDescriptor).channel.use { channel ->
                        val actualSize = try {
                            channel.size()
                        } catch (_: Exception) {
                            length
                        }
                        if (actualSize > 0) length = actualSize

                        if (length > 0) {
                            algorithm.passes.forEachIndexed { index, pass ->
                                currentPassIndex = index
                                val passIndex = index + 1
                                currentPassFlow.value =
                                    "Pass $passIndex of $totalPasses (${pass.label})"
                                addConsoleLog("[Pass $passIndex/$totalPasses | ${pass.label}] $fileName")
                                channel.position(0)
                                performPassChannel(channel, length, pass, algorithm)
                                channel.force(true)
                            }
                        } else {
                            updateProgress(0, algorithm)
                        }
                    }
                }
            } else if (length > 0) {
                // Fallback for SAF providers that disallow "rw" and only support write-only "w"
                algorithm.passes.forEachIndexed { index, pass ->
                    currentPassIndex = index
                    val passIndex = index + 1
                    currentPassFlow.value = "Pass $passIndex of $totalPasses (${pass.label})"
                    addConsoleLog("[Pass $passIndex/$totalPasses | ${pass.label}] $fileName")
                    val writePfd = resolver.openFileDescriptor(target.uri, "w")
                        ?: throw IOException("Provider refused write access.")
                    writePfd.use { pfd ->
                        FileOutputStream(pfd.fileDescriptor).use { fos ->
                            performPassStream(fos, length, pass, algorithm)
                            fos.flush()
                            pfd.fileDescriptor.sync()
                        }
                    }
                }
            } else {
                updateProgress(0, algorithm)
            }

            if (deleteAfterShred) {
                // Metadata Wiping via SAF rename + truncate + delete
                var activeUri = target.uri
                try {
                    val renamedUri = DocumentsContract.renameDocument(
                        resolver,
                        target.uri,
                        randomAlphaNumeric(16)
                    )
                    if (renamedUri != null) {
                        activeUri = renamedUri
                    }
                } catch (_: Exception) {
                    // Some SAF providers do not support renameDocument; proceed to truncate/delete
                }

                try {
                    resolver.openFileDescriptor(activeUri, "rw")?.use { pfd ->
                        FileOutputStream(pfd.fileDescriptor).channel.use { channel ->
                            channel.truncate(0)
                            channel.force(true)
                        }
                    } ?: resolver.openFileDescriptor(activeUri, "wt")?.close()
                } catch (_: Exception) {
                    try {
                        resolver.openFileDescriptor(activeUri, "wt")?.close()
                    } catch (_: Exception) {
                    }
                }

                val deleted = try {
                    DocumentsContract.deleteDocument(resolver, activeUri)
                } catch (_: Exception) {
                    DocumentFile.fromSingleUri(context, activeUri)?.delete() ?: false
                }

                if (deleted) {
                    addConsoleLog("[Deleted] $fileName")
                } else {
                    addConsoleLog("[Error] Failed to delete SAF file: $fileName")
                }
            } else {
                addConsoleLog("[Shredded in place] $fileName")
            }
        } catch (e: Exception) {
            addConsoleLog("[Failed] $fileName: ${e.message}")
            val remaining = (length * totalPasses) - (length * currentPassIndex)
            updateProgress(maxOf(0, remaining), algorithm)
            if (deleteAfterShred) {
                try {
                    DocumentsContract.deleteDocument(resolver, target.uri)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun performPass(
        raf: RandomAccessFile,
        length: Long,
        pass: ShredPass,
        algorithm: ShredAlgorithm
    ) {
        raf.seek(0)
        val buffer = ByteArray(SHRED_BUFFER_BYTES)
        var written = 0L
        while (written < length) {
            val toWrite = minOf(buffer.size.toLong(), length - written).toInt()
            fillBufferForPass(buffer, toWrite, pass, written)
            raf.write(buffer, 0, toWrite)
            written += toWrite
            updateProgress(toWrite.toLong(), algorithm)
        }
    }

    private fun performPassChannel(
        channel: java.nio.channels.FileChannel,
        length: Long,
        pass: ShredPass,
        algorithm: ShredAlgorithm
    ) {
        val buffer = ByteArray(SHRED_BUFFER_BYTES)
        var written = 0L
        while (written < length) {
            val toWrite = minOf(buffer.size.toLong(), length - written).toInt()
            fillBufferForPass(buffer, toWrite, pass, written)
            val byteBuffer = ByteBuffer.wrap(buffer, 0, toWrite)
            while (byteBuffer.hasRemaining()) {
                channel.write(byteBuffer)
            }
            written += toWrite
            updateProgress(toWrite.toLong(), algorithm)
        }
    }

    private fun performPassStream(
        fos: FileOutputStream,
        length: Long,
        pass: ShredPass,
        algorithm: ShredAlgorithm
    ) {
        val buffer = ByteArray(SHRED_BUFFER_BYTES)
        var written = 0L
        while (written < length) {
            val toWrite = minOf(buffer.size.toLong(), length - written).toInt()
            fillBufferForPass(buffer, toWrite, pass, written)
            fos.write(buffer, 0, toWrite)
            written += toWrite
            updateProgress(toWrite.toLong(), algorithm)
        }
    }

    private fun fillBufferForPass(buffer: ByteArray, toWrite: Int, pass: ShredPass, offset: Long) {
        when (val type = pass.type) {
            is PassType.RANDOM -> fillRandomBuffer(buffer, toWrite, offset)
            is PassType.ZEROS -> buffer.fill(0, 0, toWrite)
            is PassType.ONES -> buffer.fill(0xFF.toByte(), 0, toWrite)
            is PassType.PATTERN -> {
                val patternBytes = type.bytes
                val pLen = patternBytes.size
                if (pLen == 1) {
                    buffer.fill(patternBytes[0], 0, toWrite)
                } else {
                    for (i in 0 until toWrite) {
                        buffer[i] = patternBytes[((offset + i) % pLen).toInt()]
                    }
                }
            }
        }
    }

    private fun fillRandomBuffer(buffer: ByteArray, toWrite: Int, offset: Long) {
        var seed = offset xor 0x5DEECE66DL xor (offset shl 13)
        if (seed == 0L) seed = 0x243F6A8885A308D3L
        var i = 0
        while (i < toWrite) {
            seed = seed xor (seed ushr 12)
            seed = seed xor (seed shl 25)
            seed = seed xor (seed ushr 27)
            val v = seed * 0x2545F4914F6CDD1DL
            buffer[i] = v.toByte()
            if (i + 1 < toWrite) buffer[i + 1] = (v ushr 8).toByte()
            if (i + 2 < toWrite) buffer[i + 2] = (v ushr 16).toByte()
            if (i + 3 < toWrite) buffer[i + 3] = (v ushr 24).toByte()
            if (i + 4 < toWrite) buffer[i + 4] = (v ushr 32).toByte()
            if (i + 5 < toWrite) buffer[i + 5] = (v ushr 40).toByte()
            if (i + 6 < toWrite) buffer[i + 6] = (v ushr 48).toByte()
            if (i + 7 < toWrite) buffer[i + 7] = (v ushr 56).toByte()
            i += 8
        }
    }

    private fun secureDeleteTempFile(file: File) {
        if (!file.exists() || file.isDirectory) return

        val randomName = randomAlphaNumeric(16)
        val parentDir = file.parentFile
        val renamedFile = if (parentDir != null) File(parentDir, randomName) else file

        val targetFile = if (file.renameTo(renamedFile)) renamedFile else file
        try {
            RandomAccessFile(targetFile, "rw").use { raf ->
                raf.setLength(0)
                raf.fd.sync()
            }
        } catch (_: IOException) {
            // FUSE/VFAT may throw SyncFailedException on inodes that previously hit ENOSPC;
            // still proceed with unlinking the temporary wipe file.
        }
        if (!targetFile.delete()) {
            targetFile.deleteOnExit()
        }
    }

    private fun secureDeleteSafTempFile(context: Context, uri: Uri) {
        val resolver = context.contentResolver
        var activeUri = uri
        try {
            val renamed = DocumentsContract.renameDocument(resolver, uri, randomAlphaNumeric(16))
            if (renamed != null) activeUri = renamed
        } catch (_: Exception) {
        }
        try {
            resolver.openFileDescriptor(activeUri, "rw")?.use { pfd ->
                FileOutputStream(pfd.fileDescriptor).channel.use { channel ->
                    channel.truncate(0)
                    channel.force(true)
                }
            } ?: resolver.openFileDescriptor(activeUri, "wt")?.close()
        } catch (_: Exception) {
        }
        if (!DocumentsContract.deleteDocument(resolver, activeUri)) {
            DocumentFile.fromSingleUri(context, activeUri)?.delete()
        }
    }

    private fun cleanupWipeArtifacts(wipeDir: File): List<Throwable> {
        val failures = mutableListOf<Throwable>()
        if (!wipeDir.exists()) return failures

        val children = wipeDir.listFiles() ?: emptyArray()
        children.forEach { child ->
            try {
                ensurePathWithin(wipeDir, child)
                if (child.isDirectory) {
                    failures.addAll(cleanupWipeArtifacts(child))
                    if (child.exists() && !child.delete()) {
                        addFreeSpaceWipeLog("[Warning] Temporary directory cleanup failed.")
                    }
                } else {
                    secureDeleteTempFile(child)
                }
            } catch (t: Throwable) {
                failures.add(t)
                addFreeSpaceWipeLog("[Warning] Temporary wipe artifact cleanup failed.")
            }
        }

        if (wipeDir.exists() && !wipeDir.delete()) {
            addFreeSpaceWipeLog("[Warning] Wipe session directory cleanup incomplete.")
        }

        return failures
    }

    private fun ensureWipeSessionDir(expectedBase: File, sessionDir: File) {
        if (!expectedBase.exists() && !expectedBase.mkdirs()) {
            throw IOException("Unable to create wipe base directory.")
        }
        if (!sessionDir.exists() && !sessionDir.mkdirs()) {
            throw IOException("Unable to create wipe session directory.")
        }
        ensurePathWithin(expectedBase, sessionDir)
    }

    private fun ensurePathWithin(baseDir: File, target: File) {
        val baseCanonical = baseDir.canonicalFile
        val targetCanonical = target.canonicalFile
        val within = targetCanonical.path == baseCanonical.path ||
            targetCanonical.path.startsWith(baseCanonical.path + File.separator)
        if (!within) {
            val sessionId = freeSpaceWipeStateFlow.value.sessionId ?: "unknown"
            addFreeSpaceWipeLog("[session=$sessionId] Security error: path escaped wipe directory.")
            throw SecurityException("Path escaped wipe directory.")
        }
    }

    internal fun isOutOfSpaceFailure(throwable: Throwable, remainingBytes: Long?): Boolean {
        if (isNoSpaceLeft(throwable)) return true
        if (remainingBytes == null || remainingBytes > WIPE_SYNC_INTERVAL_BYTES * 2) return false
        var current: Throwable? = throwable
        while (current != null) {
            if (current is SyncFailedException) return true
            if (current is ErrnoException && current.errno == OsConstants.EIO) return true
            val message = current.message?.lowercase(Locale.getDefault()).orEmpty()
            if (message.contains("sync failed")) return true
            current = current.cause
        }
        return false
    }

    private fun isNoSpaceLeft(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        while (current != null) {
            if (current is ErrnoException && current.errno == OsConstants.ENOSPC) {
                return true
            }
            val message = current.message?.lowercase(Locale.getDefault()).orEmpty()
            if (message.contains("enospc") || message.contains("no space left")) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private fun isCancelRequested(sessionId: String): Boolean = cancelTokens[sessionId] == true

    private fun addFreeSpaceWipeLog(message: String) {
        val currentLogs = freeSpaceWipeLogFlow.value.toMutableList()
        currentLogs.add(message)
        if (currentLogs.size > MAX_CONSOLE_LOG_ENTRIES) {
            freeSpaceWipeLogFlow.value = currentLogs.drop(currentLogs.size - MAX_CONSOLE_LOG_ENTRIES)
        } else {
            freeSpaceWipeLogFlow.value = currentLogs
        }
    }

    private fun updateFreeSpaceState(
        sessionId: String,
        status: FreeSpaceWipeStatus,
        writtenBytes: Long,
        estimatedFreeBytes: Long,
        progress: Float,
        message: String
    ) {
        freeSpaceWipeProgressFlow.value = progress
        freeSpaceWipeStatusFlow.value = message
        freeSpaceWipeStateFlow.value = FreeSpaceWipeState(
            sessionId = sessionId,
            status = status,
            writtenBytes = writtenBytes,
            estimatedFreeBytes = estimatedFreeBytes,
            progress = progress,
            message = message
        )
    }

    private fun tryAcquireOperation(operationId: String): Boolean {
        synchronized(operationLock) {
            if (destructiveOperationFlow.value != null) return false
            destructiveOperationFlow.value = operationId
            return true
        }
    }

    private fun releaseOperation(operationId: String) {
        synchronized(operationLock) {
            if (destructiveOperationFlow.value == operationId ||
                (operationId == "FILE_SHRED" && destructiveOperationFlow.value == "FILE_SHRED")
            ) {
                destructiveOperationFlow.value = null
            }
        }
    }

    private fun updateProgress(bytes: Long, algorithm: ShredAlgorithm) {
        val currentShredded = shreddedBytes.addAndGet(bytes)
        val total = totalBytesToShred.get()
        if (total > 0) {
            val totalPasses = algorithm.passes.size
            progressFlow.value = minOf(
                1.0f,
                (currentShredded.toDouble() / (total.toDouble() * totalPasses)).toFloat()
            )
        }
    }

    private fun randomAlphaNumeric(length: Int): String {
        val chars = ('a'..'z') + ('A'..'Z') + ('0'..'9')
        return (1..length).map { chars[random.nextInt(chars.size)] }.joinToString("")
    }

    /**
     * Wipes all available free space on the partition by creating a temporary file
     * and filling it until the storage is exhausted (ENOSPC).
     */
    fun wipeFreeSpace(storageDir: File) {
        addConsoleLog("[Wiping Free Space]")
        val wipeFile = File(storageDir, "wipe_free_space_${System.currentTimeMillis()}.tmp")
        try {
            val firstPass = currentAlgorithm.passes.firstOrNull() ?: ShredPass(
                PassType.RANDOM,
                "Random entropy"
            )
            RandomAccessFile(wipeFile, "rw").use { raf ->
                val buffer = ByteArray(SHRED_BUFFER_BYTES)
                while (true) {
                    fillBufferForPass(buffer, buffer.size, firstPass, 0L)
                    raf.write(buffer)
                }
            }
        } catch (_: IOException) {
            // Expected when storage is full (ENOSPC).
        } finally {
            secureDeleteTempFile(wipeFile)
            addConsoleLog("[Free Space Wiped]")
        }
    }

    private fun formatSize(size: Long): String {
        if (size <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (log10(size.toDouble()) / log10(1024.0)).toInt()
        return String.format(
            Locale.getDefault(),
            "%.1f %s",
            size / 1024.0.pow(digitGroups.toDouble()),
            units[digitGroups]
        )
    }
}
