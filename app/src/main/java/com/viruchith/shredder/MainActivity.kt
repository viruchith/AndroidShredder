package com.viruchith.shredder

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import com.viruchith.shredder.storage.StorageTargetRepository
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.viruchith.shredder.browser.BrowserNode
import com.viruchith.shredder.browser.FileBrowserModel
import com.viruchith.shredder.browser.FileSelectionLogic
import com.viruchith.shredder.destructive.DestructiveOrchestrator
import com.viruchith.shredder.permissions.PermissionOrchestrator
import com.viruchith.shredder.security.SecurityGating
import com.viruchith.shredder.storage.SafHelper
import com.viruchith.shredder.storage.StorageTarget
import com.viruchith.shredder.storage.StorageVolumeInfo
import com.viruchith.shredder.storage.StorageVolumeMonitor
import com.viruchith.shredder.storage.VolumeAccessMode
import com.viruchith.shredder.storage.VolumeKind
import com.viruchith.shredder.ui.theme.ShredderTheme
import com.viruchith.shredder.updater.AppUpdateManager
import com.viruchith.shredder.updater.GitHubRelease
import com.viruchith.shredder.updater.UpdateCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

/**
 * MainActivity serves as the primary entry point and UI controller.
 * It uses Jetpack Compose for the UI and BiometricPrompt for security-critical actions,
 * and supports browsing/shredding across internal storage, SD cards, and USB OTG drives.
 */
@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : FragmentActivity() {

    enum class AppScreen { FILE_BROWSER, SETTINGS, ABOUT }

    enum class SortType { NAME, SIZE, DATE }
    enum class SortOrder { ASC, DESC }

    sealed class BrowserLocation {
        abstract val volumeId: String
        abstract val rootLabel: String

        data class DirectDir(
            override val volumeId: String,
            val dir: File,
            val rootDir: File,
            override val rootLabel: String
        ) : BrowserLocation()

        data class SafDir(
            override val volumeId: String,
            val treeUri: Uri,
            val currentUri: Uri,
            override val rootLabel: String,
            val trail: List<Pair<String, Uri>>
        ) : BrowserLocation()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShredderEngine.init(applicationContext)
        enableEdgeToEdge()
        setContent {
            ShredderTheme {
                MainScreen()
            }
        }
    }

    @Composable
    fun MainScreen() {
        val context = LocalContext.current
        val securityGating = remember { SecurityGating() }
        val orchestrator = remember { PermissionOrchestrator(context) }
        val volumeMonitor = remember(context) { StorageVolumeMonitor.getInstance(context) }

        var isDeviceSecure by remember { mutableStateOf(securityGating.isDeviceSecure(context)) }
        var permissionGranted by remember { mutableStateOf(orchestrator.hasAllPermissions()) }
        var manualReloadNonce by remember { mutableIntStateOf(0) }

        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner, volumeMonitor) {
            volumeMonitor.startListening()
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    isDeviceSecure = securityGating.isDeviceSecure(context)
                    permissionGranted = orchestrator.hasAllPermissions()
                    volumeMonitor.refreshVolumes()
                    manualReloadNonce++
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                volumeMonitor.stopListening()
            }
        }

        if (!isDeviceSecure) {
            UnsecuredDeviceScreen(onRetry = {
                isDeviceSecure = securityGating.isDeviceSecure(context)
            })
            return
        }

        var isAuthenticated by remember { mutableStateOf(false) }

        if (!isAuthenticated) {
            AuthenticationBarrier(context, securityGating) { isAuthenticated = true }
            return
        }

        var autoUpdateRelease by remember { mutableStateOf<GitHubRelease?>(null) }
        var showAutoUpdateBanner by remember { mutableStateOf(false) }

        LaunchedEffect(isAuthenticated) {
            if (isAuthenticated) {
                val prefs = ShredderPreferences.getInstance(context)
                if (prefs.isAutoUpdateCheckEnabled()) {
                    val lastCheck = prefs.getLastUpdateCheckTime()
                    val now = System.currentTimeMillis()
                    if (now - lastCheck >= 24 * 60 * 60 * 1000L) {
                        when (val result = AppUpdateManager.checkLatestRelease(context.applicationContext)) {
                            is UpdateCheckResult.UpdateAvailable -> {
                                autoUpdateRelease = result.release
                                showAutoUpdateBanner = true
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }

        val defaultRoot = remember { Environment.getExternalStorageDirectory() }
        var currentScreen by remember { mutableStateOf(AppScreen.FILE_BROWSER) }
        var activeVolumeId by remember { mutableStateOf("primary") }
        var currentLocation by remember {
            mutableStateOf<BrowserLocation>(
                BrowserLocation.DirectDir("primary", defaultRoot, defaultRoot, "Internal Storage")
            )
        }
        val selectedTargets = remember { mutableStateListOf<StorageTarget>() }
        var searchQuery by remember { mutableStateOf("") }
        var sortType by remember { mutableStateOf(SortType.NAME) }
        var sortOrder by remember { mutableStateOf(SortOrder.ASC) }

        val volumes by volumeMonitor.volumesFlow.collectAsState()
        val monitorReloadSignal by volumeMonitor.reloadSignalFlow.collectAsState()

        val progress by ShredderEngine.progressFlow.collectAsState()
        val freeSpaceWipeStatus by ShredderEngine.freeSpaceWipeStatusFlow.collectAsState()
        val consoleLogs by ShredderEngine.consoleLogFlow.collectAsState()
        val refreshTrigger by ShredderEngine.refreshTrigger.collectAsState()

        val isOperationActive = (progress > 0f && progress < 1.0f) ||
            freeSpaceWipeStatus.startsWith("Writing") ||
            freeSpaceWipeStatus.startsWith("Cleaning up")

        val activity = context as? Activity
        DisposableEffect(isOperationActive) {
            if (isOperationActive) {
                activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            onDispose {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        val activeVolume = remember(volumes, activeVolumeId) {
            volumes.firstOrNull { it.id == activeVolumeId }
        }

        val extraVolumeRoots = remember(volumes) {
            volumes.filter { !it.isPrimary }.mapNotNull { it.directRoot }
        }

        fun switchToVolume(volume: StorageVolumeInfo) {
            activeVolumeId = volume.id
            searchQuery = ""
            when (volume.accessMode) {
                VolumeAccessMode.DIRECT_FILE -> {
                    val root = volume.directRoot ?: defaultRoot
                    currentLocation = BrowserLocation.DirectDir(
                        volumeId = volume.id,
                        dir = root,
                        rootDir = root,
                        rootLabel = volume.label
                    )
                }
                VolumeAccessMode.SAF_TREE -> {
                    val treeUri = volume.safTreeUri
                    if (treeUri != null) {
                        currentLocation = BrowserLocation.SafDir(
                            volumeId = volume.id,
                            treeUri = treeUri,
                            currentUri = SafHelper.getRootDocumentUri(treeUri),
                            rootLabel = volume.label,
                            trail = emptyList()
                        )
                    }
                }
                VolumeAccessMode.NEEDS_PERMISSION,
                VolumeAccessMode.UNMOUNTED_OR_UNSUPPORTED -> {
                    currentLocation = BrowserLocation.DirectDir(
                        volumeId = volume.id,
                        dir = volume.directRoot ?: defaultRoot,
                        rootDir = volume.directRoot ?: defaultRoot,
                        rootLabel = volume.label
                    )
                }
            }
            manualReloadNonce++
        }

        // Handle hot-unplug / volume state transitions / deleted directories safely
        LaunchedEffect(volumes, monitorReloadSignal) {
            if (volumes.isEmpty()) return@LaunchedEffect

            val currentVol = volumes.firstOrNull { it.id == activeVolumeId }
                ?: if (activeVolumeId.startsWith("saf:")) {
                    val targetTree = activeVolumeId.removePrefix("saf:")
                    volumes.firstOrNull { it.safTreeUri?.toString() == targetTree }
                        ?.also { matched -> activeVolumeId = matched.id }
                } else {
                    null
                }
            if (currentVol == null) {
                val primaryVol = volumes.firstOrNull { it.isPrimary } ?: volumes.first()
                Toast.makeText(
                    context,
                    "External storage disconnected. Switched to ${primaryVol.label}.",
                    Toast.LENGTH_SHORT
                ).show()
                switchToVolume(primaryVol)
            } else {
                // Reconcile location if access mode changed (e.g., SAF granted or direct access regained)
                val loc = currentLocation
                if (currentVol.accessMode == VolumeAccessMode.DIRECT_FILE &&
                    loc is BrowserLocation.DirectDir
                ) {
                    if (!loc.dir.exists() || !loc.dir.isDirectory) {
                        val root = currentVol.directRoot ?: loc.rootDir
                        currentLocation = loc.copy(dir = root, rootDir = root)
                    }
                } else if (currentVol.accessMode == VolumeAccessMode.SAF_TREE &&
                    currentVol.safTreeUri != null &&
                    loc !is BrowserLocation.SafDir
                ) {
                    currentLocation = BrowserLocation.SafDir(
                        volumeId = currentVol.id,
                        treeUri = currentVol.safTreeUri,
                        currentUri = SafHelper.getRootDocumentUri(currentVol.safTreeUri),
                        rootLabel = currentVol.label,
                        trail = emptyList()
                    )
                }
            }

            // Prune selections pointing to unmounted/deleted items
            val validSelections = withContext(Dispatchers.IO) {
                selectedTargets.filter { target ->
                    when (target) {
                        is StorageTarget.FileTarget -> target.file.exists()
                        is StorageTarget.SafTarget -> SafHelper.exists(context, target.uri)
                    }
                }
            }
            if (validSelections.size != selectedTargets.size) {
                selectedTargets.clear()
                selectedTargets.addAll(validSelections)
            }
        }

        val isAtVolumeRoot = when (val loc = currentLocation) {
            is BrowserLocation.DirectDir -> loc.dir == loc.rootDir
            is BrowserLocation.SafDir -> loc.trail.isEmpty()
        }

        BackHandler(
            enabled = currentScreen != AppScreen.FILE_BROWSER ||
                !isAtVolumeRoot ||
                activeVolumeId != "primary"
        ) {
            when {
                currentScreen != AppScreen.FILE_BROWSER -> {
                    currentScreen = AppScreen.FILE_BROWSER
                }
                !isAtVolumeRoot -> {
                    when (val loc = currentLocation) {
                        is BrowserLocation.DirectDir -> {
                            currentLocation = loc.copy(dir = loc.dir.parentFile ?: loc.rootDir)
                        }
                        is BrowserLocation.SafDir -> {
                            val newTrail = loc.trail.dropLast(1)
                            val newCurrentUri = newTrail.lastOrNull()?.second
                                ?: SafHelper.getRootDocumentUri(loc.treeUri)
                            currentLocation = loc.copy(currentUri = newCurrentUri, trail = newTrail)
                        }
                    }
                }
                activeVolumeId != "primary" -> {
                    val primary = volumes.firstOrNull { it.isPrimary }
                    if (primary != null) {
                        switchToVolume(primary)
                    } else {
                        activeVolumeId = "primary"
                        currentLocation = BrowserLocation.DirectDir(
                            "primary",
                            defaultRoot,
                            defaultRoot,
                            "Internal Storage"
                        )
                    }
                }
            }
        }

        val storagePermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) {
            permissionGranted = orchestrator.hasAllPermissions()
            volumeMonitor.refreshVolumes()
            manualReloadNonce++
        }

        val notificationPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) {
            permissionGranted = orchestrator.hasAllPermissions()
            volumeMonitor.refreshVolumes()
        }

        val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { _ ->
            permissionGranted = orchestrator.hasAllPermissions()
            volumeMonitor.refreshVolumes()
            manualReloadNonce++
        }

        val deviceAdminLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { }

        var pendingSafVolumeId by remember { mutableStateOf<String?>(null) }
        val safTreeLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            val treeUri = result.data?.data
            if (result.resultCode == RESULT_OK && treeUri != null) {
                volumeMonitor.persistSafTreePermission(treeUri)
                val targetVolId = pendingSafVolumeId
                pendingSafVolumeId = null
                val pickedUuid = SafHelper.extractVolumeUuidFromTreeUri(treeUri)
                val matchedVol = volumes.firstOrNull { it.id == targetVolId }
                    ?: if (SafHelper.isTreeRootPath(treeUri) && pickedUuid != null) {
                        volumes.firstOrNull {
                            (it.isPrimary && pickedUuid.equals("primary", ignoreCase = true)) ||
                                (!it.isPrimary && it.uuid.equals(pickedUuid, ignoreCase = true))
                        }
                    } else {
                        null
                    }
                val rootDocUri = SafHelper.getRootDocumentUri(treeUri)
                if (matchedVol != null) {
                    activeVolumeId = matchedVol.id
                    currentLocation = BrowserLocation.SafDir(
                        volumeId = matchedVol.id,
                        treeUri = treeUri,
                        currentUri = rootDocUri,
                        rootLabel = matchedVol.label,
                        trail = emptyList()
                    )
                } else {
                    val label = DocumentFile.fromTreeUri(context, treeUri)?.name
                        ?.takeIf { it.isNotBlank() } ?: "Linked Folder"
                    val safId = "saf:$treeUri"
                    activeVolumeId = safId
                    currentLocation = BrowserLocation.SafDir(
                        volumeId = safId,
                        treeUri = treeUri,
                        currentUri = rootDocUri,
                        rootLabel = label,
                        trail = emptyList()
                    )
                }
                manualReloadNonce++
            } else {
                pendingSafVolumeId = null
            }
        }

        // Async directory loading (never blocks Main thread) + anytime reload triggers
        var rawNodes by remember { mutableStateOf<List<BrowserNode<StorageTarget>>>(emptyList()) }
        var isLoadingDir by remember { mutableStateOf(false) }

        LaunchedEffect(
            currentLocation,
            activeVolume?.accessMode,
            permissionGranted,
            manualReloadNonce,
            monitorReloadSignal,
            refreshTrigger
        ) {
            val vol = activeVolume
            if (activeVolumeId == "primary" && !permissionGranted) {
                rawNodes = emptyList()
                isLoadingDir = false
                return@LaunchedEffect
            }
            if (vol != null &&
                (vol.accessMode == VolumeAccessMode.NEEDS_PERMISSION ||
                    vol.accessMode == VolumeAccessMode.UNMOUNTED_OR_UNSUPPORTED)
            ) {
                rawNodes = emptyList()
                isLoadingDir = false
                return@LaunchedEffect
            }

            isLoadingDir = true
            val loaded = withContext(Dispatchers.IO) {
                when (val loc = currentLocation) {
                    is BrowserLocation.DirectDir -> {
                        FileBrowserModel.listDirContent(loc.dir).map { file ->
                            BrowserNode(
                                id = "file:${file.absolutePath}",
                                name = file.name,
                                isDirectory = file.isDirectory,
                                size = if (file.isDirectory) 0L else file.length(),
                                lastModified = file.lastModified(),
                                exists = file.exists(),
                                item = StorageTarget.FileTarget(file) as StorageTarget
                            )
                        }
                    }
                    is BrowserLocation.SafDir -> {
                        SafHelper.listChildren(context, loc.treeUri, loc.currentUri).map { saf ->
                            BrowserNode(
                                id = saf.id,
                                name = saf.name,
                                isDirectory = saf.isDirectory,
                                size = saf.size,
                                lastModified = saf.lastModified,
                                exists = true,
                                item = saf as StorageTarget
                            )
                        }
                    }
                }
            }
            rawNodes = loaded
            isLoadingDir = false
        }

        val displayedNodes = remember(rawNodes, searchQuery, sortType, sortOrder) {
            FileBrowserModel.processNodes(rawNodes, searchQuery, sortType, sortOrder)
        }
        val displayedTargets = remember(displayedNodes) {
            displayedNodes.map { it.item }
        }

        fun reloadAnytime() {
            volumeMonitor.refreshVolumes()
            manualReloadNonce++
        }

        when (currentScreen) {
            AppScreen.SETTINGS -> {
                SettingsScreen(
                    securityGating = securityGating,
                    deviceAdminLauncher = deviceAdminLauncher,
                    onBack = {
                        currentScreen = AppScreen.FILE_BROWSER
                        reloadAnytime()
                    }
                )
            }
            AppScreen.ABOUT -> {
                AboutScreen(onBack = { currentScreen = AppScreen.FILE_BROWSER })
            }
            AppScreen.FILE_BROWSER -> {
                Scaffold(
                    topBar = {
                        MainTopBar(
                            context = context,
                            volumes = volumes,
                            activeVolumeId = activeVolumeId,
                            currentLocation = currentLocation,
                            displayedTargets = displayedTargets,
                            selectedTargets = selectedTargets,
                            extraVolumeRoots = extraVolumeRoots,
                            searchQuery = searchQuery,
                            sortType = sortType,
                            sortOrder = sortOrder,
                            onSelectVolume = { switchToVolume(it) },
                            onLinkExternalFolder = {
                                pendingSafVolumeId = null
                                safTreeLauncher.launch(volumeMonitor.createVolumeAccessIntent(null))
                            },
                            onNavigate = { currentLocation = it },
                            onReload = { reloadAnytime() },
                            onSearchQueryChange = { searchQuery = it },
                            onSortTypeChange = { sortType = it },
                            onSortOrderChange = { sortOrder = it },
                            onAboutClick = { currentScreen = AppScreen.ABOUT },
                            onSettingsClick = { currentScreen = AppScreen.SETTINGS }
                        )
                    },
                    bottomBar = {
                        ConsoleView(consoleLogs, progress)
                    }
                ) { innerPadding ->
                    if (!permissionGranted && activeVolumeId == "primary") {
                        PermissionRequestScreen(innerPadding) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !orchestrator.hasNotificationPermission()
                            ) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                val intent =
                                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                                intent.data = "package:${context.packageName}".toUri()
                                storagePermissionLauncher.launch(intent)
                            } else {
                                legacyStoragePermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_EXTERNAL_STORAGE,
                                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                                    )
                                )
                            }
                        }
                    } else if (activeVolume != null &&
                        activeVolume.accessMode == VolumeAccessMode.NEEDS_PERMISSION
                    ) {
                        ExternalVolumeAccessScreen(
                            innerPadding = innerPadding,
                            volume = activeVolume,
                            onGrantSaf = {
                                pendingSafVolumeId = activeVolume.id
                                safTreeLauncher.launch(
                                    volumeMonitor.createVolumeAccessIntent(activeVolume)
                                )
                            },
                            onLinkCustomFolder = {
                                pendingSafVolumeId = activeVolume.id
                                safTreeLauncher.launch(volumeMonitor.createVolumeAccessIntent(null))
                            },
                            onReload = { reloadAnytime() }
                        )
                    } else if (activeVolume != null &&
                        activeVolume.accessMode == VolumeAccessMode.UNMOUNTED_OR_UNSUPPORTED
                    ) {
                        UnmountedVolumeScreen(
                            innerPadding = innerPadding,
                            volume = activeVolume,
                            onLinkFolder = {
                                pendingSafVolumeId = activeVolume.id
                                safTreeLauncher.launch(volumeMonitor.createVolumeAccessIntent(null))
                            },
                            onReload = { reloadAnytime() }
                        )
                    } else {
                        PullToRefreshBox(
                            isRefreshing = isLoadingDir,
                            onRefresh = { reloadAnytime() },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                if (showAutoUpdateBanner && autoUpdateRelease != null) {
                                    val release = autoUpdateRelease!!
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Update Available: ${release.tagName}",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                                Text(
                                                    text = "A new version of Shredder is ready.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            }
                                            Button(
                                                onClick = {
                                                    showAutoUpdateBanner = false
                                                    AppUpdateManager.openReleasePageInBrowser(context, release)
                                                }
                                            ) {
                                                Text("Update")
                                            }
                                            IconButton(onClick = { showAutoUpdateBanner = false }) {
                                                Icon(Icons.Default.Close, contentDescription = "Dismiss")
                                            }
                                        }
                                    }
                                }

                                FileList(
                                    targets = displayedTargets,
                                    selectedTargets = selectedTargets,
                                    isLoading = isLoadingDir,
                                    onDirClick = { target ->
                                        when (target) {
                                            is StorageTarget.FileTarget -> {
                                                val loc = currentLocation
                                                if (loc is BrowserLocation.DirectDir) {
                                                    currentLocation = loc.copy(dir = target.file)
                                                }
                                            }
                                            is StorageTarget.SafTarget -> {
                                                val loc = currentLocation
                                                if (loc is BrowserLocation.SafDir) {
                                                    currentLocation = loc.copy(
                                                        currentUri = target.uri,
                                                        trail = loc.trail + (target.name to target.uri)
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    onTargetToggle = { target ->
                                        val updated =
                                            FileSelectionLogic.toggleSelection(selectedTargets, target)
                                        selectedTargets.clear()
                                        selectedTargets.addAll(updated)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun AuthenticationBarrier(
        context: Context,
        securityGating: SecurityGating,
        onSucceeded: () -> Unit
    ) {
        LaunchedEffect(Unit) {
            securityGating.authenticate(
                activity = context as FragmentActivity,
                title = "Shredder Lock",
                subtitle = "Authenticate to access your secure files",
                onSuccess = onSucceeded,
                onError = { errorCode, errString ->
                    if (errorCode == androidx.biometric.BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == androidx.biometric.BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    ) {
                        finish()
                    } else {
                        Toast.makeText(
                            context,
                            "Authentication error: $errString",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        )
    }

    @Composable
    private fun UnsecuredDeviceScreen(onRetry: () -> Unit) {
        val context = LocalContext.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Dangerous,
                    contentDescription = "Unsecured Device",
                    tint = Color.Red,
                    modifier = Modifier.size(64.dp)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Security Lock Required",
                    fontSize = 22.sp,
                    color = Color.Red,
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "For your security, Secure Shredder requires a lock screen (PIN, Pattern, Password, or Biometrics) to safeguard your files. Please configure device lock security in your system settings.",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(24.dp))
                Button(onClick = {
                    val intent = Intent(Settings.ACTION_SECURITY_SETTINGS)
                    context.startActivity(intent)
                }) {
                    Text("Open Device Settings")
                }
                Spacer(modifier = Modifier.height(12.dp))
                TextButton(onClick = onRetry) {
                    Text("Retry Check")
                }
            }
        }
    }

    @Composable
    private fun MainTopBar(
        context: Context,
        volumes: List<StorageVolumeInfo>,
        activeVolumeId: String,
        currentLocation: BrowserLocation,
        displayedTargets: List<StorageTarget>,
        selectedTargets: MutableList<StorageTarget>,
        extraVolumeRoots: List<File>,
        searchQuery: String,
        sortType: SortType,
        sortOrder: SortOrder,
        onSelectVolume: (StorageVolumeInfo) -> Unit,
        onLinkExternalFolder: () -> Unit,
        onNavigate: (BrowserLocation) -> Unit,
        onReload: () -> Unit,
        onSearchQueryChange: (String) -> Unit,
        onSortTypeChange: (SortType) -> Unit,
        onSortOrderChange: (SortOrder) -> Unit,
        onAboutClick: () -> Unit,
        onSettingsClick: () -> Unit
    ) {
        val currentAlgorithm by ShredderEngine.currentAlgorithmFlow.collectAsState()
        val deleteAfterShred by ShredderEngine.deleteAfterShredFlow.collectAsState()
        Column {
            TopAppBar(
                title = {
                    Column {
                        Text("Secure Shredder")
                        val modeSuffix = if (deleteAfterShred) "Delete" else "In-place"
                        Text(
                            text = "${currentAlgorithm.name} • $modeSuffix",
                            fontSize = 12.sp,
                            color = Color(currentAlgorithm.colorHex)
                        )
                    }
                },
                actions = {
                    if (selectedTargets.isNotEmpty()) {
                        IconButton(onClick = { selectedTargets.clear() }) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Clear Selection",
                                tint = Color.Gray
                            )
                        }
                        ShredAction(context, selectedTargets, extraVolumeRoots)
                    }

                    IconButton(onClick = onReload) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reload")
                    }

                    IconButton(onClick = onAboutClick) {
                        Icon(Icons.Default.Info, contentDescription = "About")
                    }

                    IconButton(onClick = onSettingsClick) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )

            VolumeSwitcherBar(
                volumes = volumes,
                activeVolumeId = activeVolumeId,
                onSelectVolume = onSelectVolume,
                onLinkExternalFolder = onLinkExternalFolder
            )

            BreadcrumbUI(currentLocation, onNavigate)
            SearchBar(searchQuery, onSearchQueryChange)

            SelectionAndSortBar(
                currentTargets = displayedTargets,
                selectedTargets = selectedTargets,
                sortType = sortType,
                sortOrder = sortOrder,
                onSortTypeChange = onSortTypeChange,
                onSortOrderChange = onSortOrderChange
            )
        }
    }

    @Composable
    private fun VolumeSwitcherBar(
        volumes: List<StorageVolumeInfo>,
        activeVolumeId: String,
        onSelectVolume: (StorageVolumeInfo) -> Unit,
        onLinkExternalFolder: () -> Unit
    ) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(volumes, key = { it.id }) { volume ->
                val selected = volume.id == activeVolumeId
                val icon = when (volume.kind) {
                    VolumeKind.PRIMARY -> Icons.Default.Smartphone
                    VolumeKind.SD_CARD -> Icons.Default.SdStorage
                    VolumeKind.USB_OTG -> Icons.Default.Usb
                    VolumeKind.OTHER -> Icons.Default.FolderOpen
                }
                val suffix = when {
                    volume.accessMode == VolumeAccessMode.NEEDS_PERMISSION && !volume.isPrimary -> " (Tap to grant)"
                    volume.accessMode == VolumeAccessMode.UNMOUNTED_OR_UNSUPPORTED -> " (Unavailable)"
                    volume.freeBytes != null -> " • ${formatSize(volume.freeBytes)}"
                    else -> ""
                }
                FilterChip(
                    selected = selected,
                    onClick = { onSelectVolume(volume) },
                    label = { Text("${volume.label}$suffix", maxLines = 1, fontSize = 12.sp) },
                    leadingIcon = {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
            }
            item(key = "link_external") {
                AssistChip(
                    onClick = onLinkExternalFolder,
                    label = { Text("Add USB / Folder", fontSize = 12.sp) },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Add External Folder",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }
        }
    }

    @Composable
    private fun ShredAction(
        context: Context,
        selectedTargets: MutableList<StorageTarget>,
        extraVolumeRoots: List<File>
    ) {
        var showConfirmDialog by remember { mutableStateOf(false) }
        var showHighRiskWarningDialog by remember { mutableStateOf(false) }
        var overrideHighRiskInDialog by remember { mutableStateOf(false) }
        val deleteAfterShred by ShredderEngine.deleteAfterShredFlow.collectAsState()
        val allowHighRiskOverride by ShredderEngine.allowHighRiskOverrideFlow.collectAsState()

        IconButton(onClick = {
            if (DestructiveOrchestrator.hasHighRiskTargets(
                    selectedTargets,
                    extraVolumeRoots,
                    allowOverridable = allowHighRiskOverride
                )
            ) {
                overrideHighRiskInDialog = false
                showHighRiskWarningDialog = true
            } else {
                showConfirmDialog = true
            }
        }) {
            Icon(Icons.Default.DeleteForever, contentDescription = "Shred", tint = Color.Red)
        }

        if (showHighRiskWarningDialog) {
            val snapshot = remember(showHighRiskWarningDialog) { selectedTargets.toList() }
            val hasCriticalBlocked = remember(snapshot) {
                DestructiveOrchestrator.hasCriticalBlockedTargets(snapshot, extraVolumeRoots)
            }
            val flaggedNames = remember(snapshot) {
                snapshot.filter {
                    DestructiveOrchestrator.isHighRiskTarget(
                        it,
                        extraVolumeRoots,
                        allowOverridable = false
                    )
                }.map {
                    when (it) {
                        is StorageTarget.FileTarget -> it.file.name.ifBlank { it.file.absolutePath }
                        is StorageTarget.SafTarget -> it.name
                    }
                }
            }

            AlertDialog(
                onDismissRequest = {
                    showHighRiskWarningDialog = false
                    overrideHighRiskInDialog = false
                },
                title = { Text("High-Risk Paths Selected") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "The current selection includes system-critical directories, top-level primary media folders, or the root folder of a storage volume."
                        )
                        if (flaggedNames.isNotEmpty()) {
                            Text(
                                text = "Flagged: ${flaggedNames.joinToString(", ")}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (hasCriticalBlocked) {
                            Text(
                                text = "Selection includes OS-critical directories or a storage volume root, which cannot be overridden and will be filtered out.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { overrideHighRiskInDialog = !overrideHighRiskInDialog },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = overrideHighRiskInDialog,
                                    onCheckedChange = { overrideHighRiskInDialog = it }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Override protection and shred these high-risk paths anyway",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    if (!hasCriticalBlocked && overrideHighRiskInDialog) {
                        TextButton(onClick = {
                            showHighRiskWarningDialog = false
                            overrideHighRiskInDialog = false
                            showConfirmDialog = true
                        }) {
                            Text("OVERRIDE & PROCEED", color = Color.Red)
                        }
                    } else {
                        TextButton(onClick = {
                            showHighRiskWarningDialog = false
                            overrideHighRiskInDialog = false
                            val safeTargets = DestructiveOrchestrator.filterSafelyShreddableTargets(
                                context,
                                selectedTargets,
                                extraVolumeRoots,
                                allowOverridable = allowHighRiskOverride
                            )
                            selectedTargets.clear()
                            selectedTargets.addAll(safeTargets)
                            if (selectedTargets.isNotEmpty()) {
                                showConfirmDialog = true
                            } else {
                                Toast.makeText(
                                    context,
                                    "No safely shreddable files remaining.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }) {
                            Text("FILTER & PROCEED", color = Color.Red)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showHighRiskWarningDialog = false
                        overrideHighRiskInDialog = false
                    }) {
                        Text("CANCEL")
                    }
                }
            )
        }

        if (showConfirmDialog) {
            var summary by remember { mutableStateOf<Pair<Int, Long>?>(null) }
            val snapshot = remember(showConfirmDialog) { deduplicateTargets(selectedTargets) }

            LaunchedEffect(snapshot) {
                summary = withContext(Dispatchers.IO) {
                    val count = ShredderEngine.countFilesForTargets(context, snapshot)
                    val totalSize = ShredderEngine.calculateTotalSizeForTargets(context, snapshot)
                    Pair(count, totalSize)
                }
            }

            AlertDialog(
                onDismissRequest = { showConfirmDialog = false },
                title = {
                    Text(
                        if (deleteAfterShred) "Confirm Shred & Delete" else "Confirm In-Place Shredding"
                    )
                },
                text = {
                    val info = summary
                    if (info == null) {
                        Text("Calculating selected items and size...")
                    } else {
                        val confirmationText = buildAnnotatedString {
                            if (deleteAfterShred) {
                                append("Are you sure you want to securely shred and permanently DELETE ")
                            } else {
                                append("Are you sure you want to overwrite in place ")
                            }
                            withStyle(
                                style = SpanStyle(
                                    color = Color.Red,
                                    fontWeight = FontWeight.Bold
                                )
                            ) {
                                append("${info.first} items")
                            }
                            if (deleteAfterShred) {
                                append(" (${formatSize(info.second)})? This action is IRREVERSIBLE.")
                            } else {
                                append(" (${formatSize(info.second)})? File contents will be permanently destroyed while keeping file names and folders. This action is IRREVERSIBLE.")
                            }
                        }
                        Text(confirmationText)
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = summary != null,
                        onClick = {
                            showConfirmDialog = false
                            val sessionId = ShredderEngine.newSessionId()
                            StorageTargetRepository.putTargets(sessionId, snapshot)
                            val intent = Intent(context, ShredderService::class.java).apply {
                                putExtra(FreeSpaceWipeContract.EXTRA_SESSION_ID, sessionId)
                                putExtra(
                                    ShredderService.EXTRA_DELETE_AFTER_SHRED,
                                    deleteAfterShred
                                )
                            }
                            ContextCompat.startForegroundService(context, intent)
                            selectedTargets.clear()
                        }
                    ) {
                        Text("SHRED", color = Color.Red)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showConfirmDialog = false }) {
                        Text("CANCEL")
                    }
                }
            )
        }
    }

    private fun deduplicateTargets(targets: List<StorageTarget>): List<StorageTarget> {
        val fileTargets = targets.filterIsInstance<StorageTarget.FileTarget>()
        val safTargets = targets.filterIsInstance<StorageTarget.SafTarget>()

        val sortedFiles = fileTargets.sortedBy { it.file.canonicalPath.length }
        val deduplicatedFiles = mutableListOf<StorageTarget.FileTarget>()
        val fileDirs = mutableListOf<String>()

        sortedFiles.forEach { target ->
            val canon = try { target.file.canonicalPath } catch (_: Exception) { target.file.absolutePath }
            val isChild = fileDirs.any { dir -> canon == dir || canon.startsWith(dir + File.separator) }
            if (!isChild) {
                deduplicatedFiles.add(target)
                if (target.isDirectory) {
                    fileDirs.add(canon)
                }
            }
        }

        val sortedSaf = safTargets.sortedBy { it.uri.toString().length }
        val deduplicatedSaf = mutableListOf<StorageTarget.SafTarget>()
        val safDirUris = mutableListOf<String>()

        sortedSaf.forEach { target ->
            val uriStr = target.uri.toString()
            val isChild = safDirUris.any { dirUri -> uriStr == dirUri || uriStr.startsWith("$dirUri/") }
            if (!isChild) {
                deduplicatedSaf.add(target)
                if (target.isDirectory) {
                    safDirUris.add(uriStr)
                }
            }
        }

        return deduplicatedFiles + deduplicatedSaf
    }

    @Composable
    private fun SelectionAndSortBar(
        currentTargets: List<StorageTarget>,
        selectedTargets: MutableList<StorageTarget>,
        sortType: SortType,
        sortOrder: SortOrder,
        onSortTypeChange: (SortType) -> Unit,
        onSortOrderChange: (SortOrder) -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                SortBar(sortType, sortOrder, onSortTypeChange, onSortOrderChange)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                val allSelected = FileSelectionLogic.isAllSelected(selectedTargets, currentTargets)

                Text("All", fontSize = 12.sp)
                Checkbox(
                    checked = allSelected,
                    onCheckedChange = { checked ->
                        if (checked) {
                            val updated =
                                FileSelectionLogic.selectAll(selectedTargets, currentTargets)
                            selectedTargets.clear()
                            selectedTargets.addAll(updated)
                        } else {
                            val updated =
                                FileSelectionLogic.deselectAll(selectedTargets, currentTargets)
                            selectedTargets.clear()
                            selectedTargets.addAll(updated)
                        }
                    }
                )
            }
        }
    }

    /**
     * Renders a clickable volume-relative breadcrumb path allowing quick navigation up the tree.
     */
    @Composable
    fun BreadcrumbUI(location: BrowserLocation, onNavigate: (BrowserLocation) -> Unit) {
        val scrollState = rememberScrollState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .horizontalScroll(scrollState),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (location) {
                is BrowserLocation.DirectDir -> {
                    Text(
                        text = location.rootLabel,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable { onNavigate(location.copy(dir = location.rootDir)) }
                            .padding(4.dp)
                    )
                    val rootPath = location.rootDir.absolutePath.trimEnd('/')
                    val currentPath = location.dir.absolutePath.trimEnd('/')
                    val rel = if (currentPath.startsWith(rootPath)) {
                        currentPath.removePrefix(rootPath).trimStart('/')
                    } else {
                        currentPath.trimStart('/')
                    }
                    val parts = rel.split("/").filter { it.isNotEmpty() }
                    parts.forEachIndexed { index, part ->
                        Text(" > ", color = Color.Gray)
                        val targetPath =
                            rootPath + "/" + parts.take(index + 1).joinToString("/")
                        Text(
                            text = part,
                            modifier = Modifier
                                .clickable { onNavigate(location.copy(dir = File(targetPath))) }
                                .padding(4.dp)
                        )
                    }
                }
                is BrowserLocation.SafDir -> {
                    Text(
                        text = location.rootLabel,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable {
                                onNavigate(
                                    location.copy(
                                        currentUri = SafHelper.getRootDocumentUri(location.treeUri),
                                        trail = emptyList()
                                    )
                                )
                            }
                            .padding(4.dp)
                    )
                    location.trail.forEachIndexed { index, (name, uri) ->
                        Text(" > ", color = Color.Gray)
                        Text(
                            text = name,
                            modifier = Modifier
                                .clickable {
                                    onNavigate(
                                        location.copy(
                                            currentUri = uri,
                                            trail = location.trail.take(index + 1)
                                        )
                                    )
                                }
                                .padding(4.dp)
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun SearchBar(query: String, onQueryChange: (String) -> Unit) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            placeholder = { Text("Search files...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
        )
    }

    @Composable
    fun SortBar(
        type: SortType,
        order: SortOrder,
        onTypeChange: (SortType) -> Unit,
        onOrderChange: (SortOrder) -> Unit
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SortButton("Name", type == SortType.NAME) { onTypeChange(SortType.NAME) }
            SortButton("Size", type == SortType.SIZE) { onTypeChange(SortType.SIZE) }
            SortButton("Date", type == SortType.DATE) { onTypeChange(SortType.DATE) }
            IconButton(onClick = { onOrderChange(if (order == SortOrder.ASC) SortOrder.DESC else SortOrder.ASC) }) {
                Icon(
                    if (order == SortOrder.ASC) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                    contentDescription = "Order",
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }

    @Composable
    fun SortButton(label: String, selected: Boolean, onClick: () -> Unit) {
        TextButton(
            onClick = onClick,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
            modifier = Modifier.height(32.dp)
        ) {
            Text(
                label,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Gray,
                fontSize = 12.sp
            )
        }
    }

    @Composable
    fun ConsoleView(logs: List<String>, progress: Float) {
        var isExpanded by remember { mutableStateOf(false) }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black)
                .navigationBarsPadding()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isExpanded = !isExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp),
                        color = Color.Green,
                        trackColor = Color.DarkGray
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Progress: ${(progress * 100).toInt()}%",
                        color = Color.Green,
                        fontSize = 14.sp
                    )
                }
                Icon(
                    if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.padding(start = 16.dp)
                )
            }

            if (isExpanded) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(modifier = Modifier.height(240.dp)) {
                    LazyColumn(reverseLayout = true, modifier = Modifier.fillMaxSize()) {
                        items(logs.reversed()) { log ->
                            Text(
                                log,
                                color = Color.LightGray,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun FileList(
        targets: List<StorageTarget>,
        selectedTargets: List<StorageTarget>,
        isLoading: Boolean,
        onDirClick: (StorageTarget) -> Unit,
        onTargetToggle: (StorageTarget) -> Unit
    ) {
        if (targets.isEmpty() && !isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No files found or directory unreadable.\nPull down or tap Refresh to reload.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.Gray,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(targets, key = { it.id }) { target ->
                    FileItem(
                        target = target,
                        isSelected = selectedTargets.contains(target),
                        onDirClick = onDirClick,
                        onTargetToggle = onTargetToggle
                    )
                }
            }
        }
    }

    @Composable
    fun FileItem(
        target: StorageTarget,
        isSelected: Boolean,
        onDirClick: (StorageTarget) -> Unit,
        onTargetToggle: (StorageTarget) -> Unit
    ) {
        val context = LocalContext.current
        var recursiveInfo by remember(target.id) { mutableStateOf<Pair<Int, Long>?>(null) }

        LaunchedEffect(target.id) {
            if (target.isDirectory) {
                recursiveInfo = withContext(Dispatchers.IO) {
                    val count = ShredderEngine.countFilesForTargets(context, listOf(target))
                    val size = ShredderEngine.calculateTotalSizeForTargets(context, listOf(target))
                    Pair(count, size)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { if (target.isDirectory) onDirClick(target) else onTargetToggle(target) }
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (target.isDirectory) Icons.Default.Folder else Icons.Default.Description,
                contentDescription = null
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(target.name, maxLines = 1)
                val info = if (target.isDirectory) {
                    recursiveInfo?.let { "${it.first} files, ${formatSize(it.second)}" }
                        ?: "Calculating..."
                } else {
                    val dateStr = if (target.lastModified > 0L) {
                        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                            .format(Date(target.lastModified))
                    } else {
                        "Unknown date"
                    }
                    "${formatSize(target.size)} | $dateStr"
                }
                Text(info, fontSize = 12.sp, color = Color.Gray)
            }
            Checkbox(checked = isSelected, onCheckedChange = { onTargetToggle(target) })
        }
    }

    @Composable
    fun ExternalVolumeAccessScreen(
        innerPadding: PaddingValues,
        volume: StorageVolumeInfo,
        onGrantSaf: () -> Unit,
        onLinkCustomFolder: () -> Unit,
        onReload: () -> Unit
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (volume.kind == VolumeKind.USB_OTG) Icons.Default.Usb else Icons.Default.SdStorage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(56.dp)
                )
                Text(
                    text = "Access Required for ${volume.label}",
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center
                )
                val guidance = if (volume.needsAppRestartForDirectAccess) {
                    "Android requires either Folder Access (SAF) to browse and shred ${volume.label} immediately, or an app restart for All Files Access USB OTG permissions to take effect."
                } else {
                    "Grant Folder Access (Storage Access Framework) so Secure Shredder can browse, reload, and permanently shred files on ${volume.label}."
                }
                Text(
                    text = guidance,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Button(onClick = onGrantSaf) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Grant Folder Access")
                }
                OutlinedButton(onClick = onLinkCustomFolder) {
                    Text("Pick Custom Folder / Drive")
                }
                TextButton(onClick = onReload) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Reload Volumes")
                }
            }
        }
    }

    @Composable
    fun UnmountedVolumeScreen(
        innerPadding: PaddingValues,
        volume: StorageVolumeInfo,
        onLinkFolder: () -> Unit,
        onReload: () -> Unit
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (volume.kind == VolumeKind.USB_OTG) Icons.Default.Usb else Icons.Default.SdStorage,
                    contentDescription = null,
                    tint = Color.Gray,
                    modifier = Modifier.size(56.dp)
                )
                Text(
                    text = "${volume.label} Unavailable",
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "State: ${volume.mountState}. If your USB OTG drive uses an external document provider or was just inserted, tap Reload or link it manually.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Button(onClick = onReload) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Reload")
                }
                OutlinedButton(onClick = onLinkFolder) {
                    Text("Link via SAF Picker")
                }
            }
        }
    }

    @Composable
    fun PermissionRequestScreen(innerPadding: PaddingValues, onGrant: () -> Unit) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("App needs All Files Access to shred files.")
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = onGrant) { Text("Grant Permission") }
            }
        }
    }

    @Composable
    fun AboutScreen(onBack: () -> Unit) {
        val context = LocalContext.current
        val appVersion = remember(context) {
            try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.8.0"
            } catch (_: Exception) {
                "1.8.0"
            }
        }
        val scrollState = rememberScrollState()
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("About") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(20.dp)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header Card
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Shredder",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Secure File Shredder & Free Space Wiper for Android",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(vertical = 2.dp)
                        ) {
                            Text(
                                text = "Version $appVersion",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                // Overview Section
                Text(
                    text = "Description",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "Shredder is an open-source, high-security utility engineered to permanently sanitize files, directories, and partition free space across internal storage, external SD cards, and USB OTG drives. Combining multi-pass overwrite sequences with low-level file metadata obfuscation, Shredder prevents data recovery from modern forensic recovery software.",
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 20.sp
                )

                // Key Capabilities Section
                Text(
                    text = "Key Features & Capabilities",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary
                )
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "• In-Place Shredding by Default: Overwrites files in place across all passes without deleting unless 'Delete files & folders after shredding' is toggled on in Settings.",
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 18.sp
                        )
                        Text(
                            text = "• Multi-Volume & USB OTG Discovery: Supports direct POSIX files (MANAGE_EXTERNAL_STORAGE) and Storage Access Framework (SAF tree URIs) with live hot-plug monitoring across Android 7.0 through Android 17.",
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 18.sp
                        )
                        Text(
                            text = "• Optimized Free Space Wiper: Fills unallocated storage until disk exhaustion (ENOSPC) using fast Xorshift64* PRNG entropy, 64 MB hardware sync intervals, and 10 ms thermal micro-yielding to prevent USB OTG drive overheating.",
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 18.sp
                        )
                        Text(
                            text = "• System-Path Protection: DestructiveOrchestrator strictly blocks OS directories and volume roots, with optional overrides for primary top-level user media folders.",
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 18.sp
                        )
                        Text(
                            text = "• Mandatory Security Gating: Blocks app access on devices without a configured screen lock and gates sensitive actions with native BiometricPrompt challenges.",
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 18.sp
                        )
                        Text(
                            text = "• Emergency Nuclear Option: Isolated factory reset (DeviceAdmin wipeData) with double-confirmation and biometric verification.",
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 18.sp
                        )
                    }
                }

                // Supported Algorithms Section
                Text(
                    text = "Supported Overwrite Algorithms",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "• Fast (1-pass): Overwrites data with a single pass of pseudo-random entropy. Recommended for SSDs, eMMC, and UFS flash memory.\n" +
                        "• Standard (3-pass): Default scheme. Overwrites with random data, alternating bit-flipping patterns (0xAA, 0x55), and random data.\n" +
                        "• DoD 5220.22-M (7-pass): US Department of Defense compliant sequence (0x00 → 0xFF → Random → 0x96 → 0x00 → 0xFF → Random).\n" +
                        "• Bruce Schneier (7-pass): Bruce Schneier's block sequence (0x00 → 0xFF → 5 passes of random entropy).\n" +
                        "• Peter Gutmann (35-pass): Peter Gutmann's 35-pass sequence for legacy magnetic media.",
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 20.sp
                )

                // Author & Links Section
                Text(
                    text = "Author & Project Links",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.secondary
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Author: Viruchith Ganesan",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )

                    val websiteUri = "https://viruchith.com"
                    val repoUri = "https://github.com/viruchith/AndroidShredder"

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Website: ",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = websiteUri,
                            color = MaterialTheme.colorScheme.primary,
                            textDecoration = TextDecoration.Underline,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.clickable {
                                try {
                                    val intent = Intent(Intent.ACTION_VIEW, websiteUri.toUri())
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    Toast.makeText(context, "Could not open link", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "GitHub: ",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = repoUri,
                            color = MaterialTheme.colorScheme.primary,
                            textDecoration = TextDecoration.Underline,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.clickable {
                                try {
                                    val intent = Intent(Intent.ACTION_VIEW, repoUri.toUri())
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    Toast.makeText(context, "Could not open link", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                }

                val currentYear = java.util.Calendar.getInstance()[java.util.Calendar.YEAR]
                Text(
                    text = "© $currentYear Viruchith Ganesan. Released under the MIT License.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.Gray
                )

                Spacer(modifier = Modifier.height(4.dp))

                // Disclaimer Card
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Disclaimer & Legal Terms",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Shredder performs permanent, IRREVERSIBLE file overwriting and storage sanitization. By using this application, you agree that you are solely responsible for its utilization and any resulting data loss. The author and contributors provide this software 'as-is' without warranties of any kind and shall not be held liable for accidental file deletion or hardware issues.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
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
