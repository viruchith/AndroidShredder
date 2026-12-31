package com.viruchith.shredder.storage

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Monitors primary storage, removable SD cards, USB OTG drives, and persisted SAF document trees
 * across Android 7–17 (API 24–37). Combines StorageVolumeCallback (API 30+), dynamic media & USB
 * broadcast receivers, and on-demand manual refreshes.
 */
class StorageVolumeMonitor private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val callbackExecutor = Executors.newSingleThreadExecutor()

    private val _volumesFlow = MutableStateFlow<List<StorageVolumeInfo>>(emptyList())
    val volumesFlow: StateFlow<List<StorageVolumeInfo>> = _volumesFlow.asStateFlow()

    private val _reloadSignalFlow = MutableStateFlow(0L)
    val reloadSignalFlow: StateFlow<Long> = _reloadSignalFlow.asStateFlow()

    private val listenerLock = Any()
    private var activeListeners = 0
    private var mediaReceiver: BroadcastReceiver? = null
    private var usbReceiver: BroadcastReceiver? = null
    private var volumeCallback: Any? = null
    private var debounceJob: Job? = null

    fun startListening() {
        synchronized(listenerLock) {
            activeListeners++
            if (activeListeners == 1) {
                registerPlatformListeners()
            }
        }
        refreshVolumes()
    }

    fun stopListening() {
        synchronized(listenerLock) {
            if (activeListeners > 0) {
                activeListeners--
                if (activeListeners == 0) {
                    unregisterPlatformListeners()
                }
            }
        }
    }

    private var refreshJob: Job? = null

    fun refreshVolumes() {
        synchronized(listenerLock) {
            refreshJob?.cancel()
            refreshJob = scope.launch {
                val updated = discoverVolumes()
                _volumesFlow.value = updated
                _reloadSignalFlow.value += 1L
            }
        }
    }

    private fun scheduleDelayedRefresh(includeFollowUps: Boolean = false) {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(250L)
            _volumesFlow.value = discoverVolumes()
            _reloadSignalFlow.value += 1L
            if (includeFollowUps) {
                delay(850L)
                _volumesFlow.value = discoverVolumes()
                _reloadSignalFlow.value += 1L
                delay(1500L)
                _volumesFlow.value = discoverVolumes()
                _reloadSignalFlow.value += 1L
            }
        }
    }

    private fun registerPlatformListeners() {
        val mReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                scheduleDelayedRefresh(includeFollowUps = false)
            }
        }
        val mediaFilter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addAction(Intent.ACTION_MEDIA_CHECKING)
            addAction(Intent.ACTION_MEDIA_SCANNER_FINISHED)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(
            appContext,
            mReceiver,
            mediaFilter,
            ContextCompat.RECEIVER_EXPORTED
        )
        mediaReceiver = mReceiver

        val uReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                // USB OTG mounting/unmounting lags behind USB attachment by 300–2000ms.
                scheduleDelayedRefresh(includeFollowUps = true)
            }
        }
        val usbFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(
            appContext,
            uReceiver,
            usbFilter,
            ContextCompat.RECEIVER_EXPORTED
        )
        usbReceiver = uReceiver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            registerStorageVolumeCallbackApi30()
        }
    }

    private fun unregisterPlatformListeners() {
        mediaReceiver?.let {
            try {
                appContext.unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        mediaReceiver = null

        usbReceiver?.let {
            try {
                appContext.unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        usbReceiver = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            unregisterStorageVolumeCallbackApi30()
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun registerStorageVolumeCallbackApi30() {
        val sm = appContext.getSystemService(Context.STORAGE_SERVICE) as? StorageManager ?: return
        val cb = object : StorageManager.StorageVolumeCallback() {
            override fun onStateChanged(volume: StorageVolume) {
                scheduleDelayedRefresh(includeFollowUps = false)
            }
        }
        try {
            sm.registerStorageVolumeCallback(callbackExecutor, cb)
            volumeCallback = cb
        } catch (_: Exception) {
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun unregisterStorageVolumeCallbackApi30() {
        val cb = volumeCallback as? StorageManager.StorageVolumeCallback ?: return
        val sm = appContext.getSystemService(Context.STORAGE_SERVICE) as? StorageManager ?: return
        try {
            sm.unregisterStorageVolumeCallback(cb)
        } catch (_: Exception) {
        } finally {
            volumeCallback = null
        }
    }

    private fun discoverVolumes(): List<StorageVolumeInfo> {
        val storageManager = appContext.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        val storageVolumes = storageManager?.storageVolumes.orEmpty()
        val hasUsbMassStorage = hasAttachedUsbMassStorage()

        val persistedUris = appContext.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && it.isWritePermission }
            .map { it.uri }

        val matchedUris = mutableSetOf<Uri>()
        val results = mutableListOf<StorageVolumeInfo>()

        val hasPrimaryPermission = hasPrimaryDirectPermission()
        val isAllFilesManager =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()

        // Pre-resolve app-specific dirs per volume for API 24-29 directRoot hints & capacity metrics
        val externalAppRoots = resolveVolumeRootsFromExternalAppDirs()

        storageVolumes.forEachIndexed { index, volume ->
            val uuid = volume.uuid
            val isPrimary = volume.isPrimary
            val mountState = volume.state
            val id = if (isPrimary) "primary" else (uuid ?: "vol_$index")
            val rawDescription = try {
                volume.getDescription(appContext)
            } catch (_: Exception) {
                null
            }
            val label = when {
                isPrimary -> "Internal Storage"
                !rawDescription.isNullOrBlank() -> rawDescription
                else -> "External Storage"
            }

            val directRoot = resolveDirectRoot(volume, isPrimary, uuid, externalAppRoots)
            val kind = classifyVolumeKind(isPrimary, label, directRoot, hasUsbMassStorage)

            // Match any persisted SAF tree root URI for this volume (prefer root grants)
            val safTreeUri = persistedUris.firstOrNull { uri ->
                val uriUuid = SafHelper.extractVolumeUuidFromTreeUri(uri)
                val isRoot = SafHelper.isTreeRootPath(uri)
                isRoot && when {
                    isPrimary && uriUuid.equals("primary", ignoreCase = true) -> true
                    !uuid.isNullOrBlank() && uriUuid.equals(uuid, ignoreCase = true) -> true
                    else -> false
                }
            }?.takeIf { SafHelper.isTreeAccessible(appContext, it) }
            if (safTreeUri != null) {
                matchedUris.add(safTreeUri)
            }

            val isMounted = mountState == Environment.MEDIA_MOUNTED
            val isReadOnlyMounted = mountState == Environment.MEDIA_MOUNTED_READ_ONLY

            val isDirectWritable = when {
                !isMounted -> false
                isPrimary -> hasPrimaryPermission && isDirectoryListableAndWritable(directRoot)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    isAllFilesManager && isDirectoryListableAndWritable(directRoot)
                }
                else -> false // Android 7-10 requires SAF for secondary SD/USB writes
            }

            val needsAppRestartForDirectAccess =
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    isAllFilesManager &&
                    isMounted &&
                    !isPrimary &&
                    !isDirectWritable

            val accessMode = when {
                !isMounted && !isReadOnlyMounted -> VolumeAccessMode.UNMOUNTED_OR_UNSUPPORTED
                isDirectWritable -> VolumeAccessMode.DIRECT_FILE
                safTreeUri != null -> VolumeAccessMode.SAF_TREE
                else -> VolumeAccessMode.NEEDS_PERMISSION
            }

            val (freeBytes, totalBytes) = computeCapacity(directRoot, safTreeUri)

            results.add(
                StorageVolumeInfo(
                    id = id,
                    uuid = uuid,
                    label = label,
                    kind = kind,
                    mountState = mountState,
                    isRemovable = volume.isRemovable,
                    isPrimary = isPrimary,
                    directRoot = directRoot,
                    isDirectWritable = isDirectWritable,
                    safTreeUri = safTreeUri,
                    accessMode = accessMode,
                    freeBytes = freeBytes,
                    totalBytes = totalBytes,
                    needsAppRestartForDirectAccess = needsAppRestartForDirectAccess,
                    storageVolume = volume
                )
            )
        }

        // Fallback if StorageManager returned nothing (rare OEM/test cases)
        if (results.none { it.isPrimary }) {
            val primaryRoot = Environment.getExternalStorageDirectory()
            val (freeBytes, totalBytes) = computeCapacity(primaryRoot, null)
            val writable = hasPrimaryPermission && isDirectoryListableAndWritable(primaryRoot)
            results.add(
                0,
                StorageVolumeInfo(
                    id = "primary",
                    uuid = null,
                    label = "Internal Storage",
                    kind = VolumeKind.PRIMARY,
                    mountState = Environment.getExternalStorageState(),
                    isRemovable = false,
                    isPrimary = true,
                    directRoot = primaryRoot,
                    isDirectWritable = writable,
                    safTreeUri = null,
                    accessMode = if (writable) VolumeAccessMode.DIRECT_FILE else VolumeAccessMode.NEEDS_PERMISSION,
                    freeBytes = freeBytes,
                    totalBytes = totalBytes
                )
            )
        }

        // Expose any extra persisted SAF trees (e.g., custom USB OTG document providers or subtrees)
        persistedUris.filter { it !in matchedUris }.forEach { uri ->
            val doc = try {
                DocumentFile.fromTreeUri(appContext, uri)
            } catch (_: Exception) {
                null
            }
            if (doc != null && doc.exists() && doc.canRead()) {
                val label = doc.name?.takeIf { it.isNotBlank() } ?: "Linked External Folder"
                val free = SafHelper.queryAvailableBytes(appContext, uri)
                val total = SafHelper.queryTotalBytes(appContext, uri)
                results.add(
                    StorageVolumeInfo(
                        id = "saf:$uri",
                        uuid = SafHelper.extractVolumeUuidFromTreeUri(uri),
                        label = label,
                        kind = if (hasUsbMassStorage) VolumeKind.USB_OTG else VolumeKind.OTHER,
                        mountState = Environment.MEDIA_MOUNTED,
                        isRemovable = true,
                        isPrimary = false,
                        directRoot = null,
                        isDirectWritable = false,
                        safTreeUri = uri,
                        accessMode = VolumeAccessMode.SAF_TREE,
                        freeBytes = free,
                        totalBytes = total
                    )
                )
            }
        }

        return results.sortedWith(compareByDescending<StorageVolumeInfo> { it.isPrimary }.thenBy { it.label.lowercase(Locale.getDefault()) })
    }

    private fun hasPrimaryDirectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun isDirectoryListableAndWritable(dir: File?): Boolean {
        if (dir == null) return false
        return try {
            dir.exists() && dir.isDirectory && dir.canRead() && dir.canWrite() && dir.listFiles() != null
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveVolumeRootsFromExternalAppDirs(): Map<String, File> {
        val map = mutableMapOf<String, File>()
        val marker = "${File.separator}Android${File.separator}data${File.separator}"
        try {
            appContext.getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
                val path = appDir.absolutePath
                val idx = path.indexOf(marker)
                if (idx > 0) {
                    val root = File(path.substring(0, idx))
                    map[root.name] = root
                }
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun resolveDirectRoot(
        volume: StorageVolume,
        isPrimary: Boolean,
        uuid: String?,
        externalAppRoots: Map<String, File>
    ): File? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            volume.directory?.let { return it }
        }
        if (isPrimary) {
            return Environment.getExternalStorageDirectory()
        }
        if (!uuid.isNullOrBlank()) {
            externalAppRoots[uuid]?.let { return it }
            val candidate = File("/storage/$uuid")
            if (candidate.exists()) return candidate
        }
        return null
    }

    private fun classifyVolumeKind(
        isPrimary: Boolean,
        label: String,
        directRoot: File?,
        hasUsbMassStorage: Boolean
    ): VolumeKind {
        if (isPrimary) return VolumeKind.PRIMARY
        val lowerLabel = label.lowercase(Locale.getDefault())
        val lowerPath = directRoot?.absolutePath?.lowercase(Locale.getDefault()).orEmpty()
        return when {
            lowerLabel.contains("usb") ||
                lowerLabel.contains("otg") ||
                lowerLabel.contains("flash") ||
                lowerLabel.contains("mass storage") ||
                lowerPath.startsWith("/mnt/media_rw") && !lowerLabel.contains("sd") -> VolumeKind.USB_OTG
            lowerLabel.contains("sd") || lowerLabel.contains("card") -> VolumeKind.SD_CARD
            hasUsbMassStorage -> VolumeKind.USB_OTG
            else -> VolumeKind.SD_CARD
        }
    }

    private fun hasAttachedUsbMassStorage(): Boolean {
        val usbManager = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
        return try {
            usbManager.deviceList.values.any { device ->
                if (device.deviceClass == UsbConstants.USB_CLASS_MASS_STORAGE) {
                    true
                } else {
                    (0 until device.interfaceCount).any { idx ->
                        device.getInterface(idx).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE
                    }
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun computeCapacity(directRoot: File?, safTreeUri: Uri?): Pair<Long?, Long?> {
        if (directRoot != null && directRoot.exists()) {
            try {
                val stat = StatFs(directRoot.absolutePath)
                return Pair(stat.availableBytes, stat.totalBytes)
            } catch (_: Exception) {
            }
        }
        if (safTreeUri != null) {
            val free = SafHelper.queryAvailableBytes(appContext, safTreeUri)
            val total = SafHelper.queryTotalBytes(appContext, safTreeUri)
            if (free != null || total != null) {
                return Pair(free, total)
            }
        }
        return Pair(null, null)
    }

    fun createVolumeAccessIntent(volume: StorageVolumeInfo?): Intent {
        val sv = volume?.storageVolume
        if (sv != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return sv.createOpenDocumentTreeIntent()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                @Suppress("DEPRECATION")
                val intent = sv.createAccessIntent(null)
                if (intent != null) return intent
            }
        }
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
        }
    }

    fun persistSafTreePermission(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            appContext.contentResolver.takePersistableUriPermission(treeUri, flags)
        } catch (_: SecurityException) {
            try {
                appContext.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
        } catch (_: Exception) {
        }
        refreshVolumes()
    }

    fun resolveDirectWipeDirectory(volume: StorageVolumeInfo): File? {
        if (volume.isPrimary) {
            return appContext.externalCacheDir
                ?: File(Environment.getExternalStorageDirectory(), "Android/data/${appContext.packageName}/cache")
        }
        val directRoot = volume.directRoot ?: return null
        val marker = directRoot.absolutePath
        val matchingCache = try {
            appContext.externalCacheDirs.filterNotNull().firstOrNull { cacheDir ->
                cacheDir.absolutePath.startsWith(marker)
            }
        } catch (_: Exception) {
            null
        }
        return matchingCache ?: File(directRoot, ".shredder_wipe_cache")
    }

    companion object {
        @Volatile
        private var INSTANCE: StorageVolumeMonitor? = null

        fun getInstance(context: Context): StorageVolumeMonitor {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: StorageVolumeMonitor(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
