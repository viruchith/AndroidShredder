package com.viruchith.shredder

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.viruchith.shredder.permissions.PermissionOrchestrator
import com.viruchith.shredder.security.SecurityGating
import com.viruchith.shredder.storage.StorageVolumeInfo
import com.viruchith.shredder.storage.StorageVolumeMonitor
import com.viruchith.shredder.storage.VolumeAccessMode
import com.viruchith.shredder.storage.VolumeKind
import com.viruchith.shredder.updater.AppUpdateManager
import com.viruchith.shredder.updater.GitHubRelease
import com.viruchith.shredder.updater.UpdateCheckResult
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * SettingsScreen presents configuration choices for the application, such as
 * choosing the active secure erasure algorithm, selecting storage volumes for Free Space Wipe,
 * and isolating highly destructive features like Device Admin and Nuclear Wipe into a Danger Zone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    securityGating: SecurityGating,
    deviceAdminLauncher: ActivityResultLauncher<Intent>,
    onBack: () -> Unit
) {
    val selectedAlgo by ShredderEngine.currentAlgorithmFlow.collectAsState()
    var showFreeSpaceConfirmDialog by remember { mutableStateOf(false) }
    var freeSpaceAckChecked by remember { mutableStateOf(false) }
    var ackVolumeId by remember { mutableStateOf<String?>(null) }
    val scrollState = rememberScrollState()
    val context = LocalContext.current
    val volumeMonitor = remember(context) { StorageVolumeMonitor.getInstance(context) }
    val volumes by volumeMonitor.volumesFlow.collectAsState()
    var selectedVolumeId by remember { mutableStateOf("primary") }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, volumeMonitor) {
        volumeMonitor.startListening()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                volumeMonitor.refreshVolumes()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            volumeMonitor.stopListening()
        }
    }

    val safAccessLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val treeUri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && treeUri != null) {
            volumeMonitor.persistSafTreePermission(treeUri)
        }
    }

    val selectedVolume: StorageVolumeInfo? =
        volumes.firstOrNull { it.id == selectedVolumeId }
            ?: volumes.firstOrNull { it.isPrimary }
            ?: volumes.firstOrNull()

    val freeSpaceWipeState by ShredderEngine.freeSpaceWipeStateFlow.collectAsState()
    val isFreeSpaceWipeRunning = freeSpaceWipeState.status == FreeSpaceWipeStatus.WRITING ||
        freeSpaceWipeState.status == FreeSpaceWipeStatus.CLEANING_UP
    val deleteAfterShred by ShredderEngine.deleteAfterShredFlow.collectAsState()
    val allowHighRiskOverride by ShredderEngine.allowHighRiskOverrideFlow.collectAsState()
    val activeDestructiveOp by ShredderEngine.destructiveOperationFlow.collectAsState()
    val isFileShredRunning = activeDestructiveOp == "FILE_SHRED"

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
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
                .padding(16.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Shredding Algorithm",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )

            ShredAlgorithm.values().forEach { algo ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            ShredderEngine.setAlgorithm(algo, context)
                        },
                    colors = CardDefaults.cardColors(
                        containerColor = if (selectedAlgo == algo) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = (selectedAlgo == algo),
                            onClick = {
                                ShredderEngine.setAlgorithm(algo, context)
                            }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${algo.name} (${algo.passes.size} ${if (algo.passes.size == 1) "pass" else "passes"})",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color(algo.colorHex)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = algo.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "• ${algo.meaning}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(algo.colorHex),
                                fontWeight = FontWeight.Bold
                            )

                            if (algo == ShredAlgorithm.Gutmann) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier
                                        .background(Color(0xFFFFEBEE), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = "Warning",
                                        tint = Color.Red,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Extremely slow — 35 passes",
                                        color = Color.Red,
                                        fontSize = 12.sp,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Deletion Behavior",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isFileShredRunning) {
                        ShredderEngine.setDeleteAfterShred(!deleteAfterShred, context)
                    },
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Delete files & folders after shredding",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (deleteAfterShred) {
                                "Enabled: Individual shred runs overwrite file data, rename, truncate, and permanently delete selected files and folders."
                            } else {
                                "Disabled (Default): Individual shred runs overwrite file contents in place while keeping original file names, sizes, and folders intact. Full disk / Nuclear wipe still deletes everything."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = deleteAfterShred,
                        enabled = !isFileShredRunning,
                        onCheckedChange = { ShredderEngine.setDeleteAfterShred(it, context) }
                    )
                }
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isFileShredRunning) {
                        ShredderEngine.setAllowHighRiskOverride(!allowHighRiskOverride, context)
                    },
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Override high-risk path protection",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (allowHighRiskOverride) {
                                "Enabled: Primary top-level media folders (Download, DCIM, Pictures, etc.) and Android subtrees bypass the high-risk filter and go straight to shred confirmation. OS and volume roots remain protected."
                            } else {
                                "Disabled (Default): Primary top-level media folders and Android subtrees trigger a warning dialog where you can either filter them out or manually override protection. OS and volume roots remain always protected."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = allowHighRiskOverride,
                        enabled = !isFileShredRunning,
                        onCheckedChange = { ShredderEngine.setAllowHighRiskOverride(it, context) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "App Updates",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )

            var autoUpdateCheck by remember {
                mutableStateOf(ShredderPreferences.getInstance(context).isAutoUpdateCheckEnabled())
            }
            var updateStatusText by remember { mutableStateOf<String?>(null) }
            var isCheckingUpdate by remember { mutableStateOf(false) }
            var availableRelease by remember { mutableStateOf<GitHubRelease?>(null) }
            var showReleaseDialog by remember { mutableStateOf(false) }
            val coroutineScope = rememberCoroutineScope()

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-check for updates",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Periodically check GitHub Releases for new versions of Shredder.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = autoUpdateCheck,
                            onCheckedChange = { checked ->
                                autoUpdateCheck = checked
                                ShredderPreferences.getInstance(context).setAutoUpdateCheckEnabled(checked)
                            }
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            isCheckingUpdate = true
                            updateStatusText = "Checking GitHub Releases..."
                            availableRelease = null
                            coroutineScope.launch {
                                when (val result = AppUpdateManager.checkLatestRelease(context)) {
                                    is UpdateCheckResult.UpdateAvailable -> {
                                        isCheckingUpdate = false
                                        availableRelease = result.release
                                        updateStatusText = "Update available: ${result.release.tagName}"
                                    }
                                    is UpdateCheckResult.UpToDate -> {
                                        isCheckingUpdate = false
                                        updateStatusText = "App is up to date (v${result.currentVersion})"
                                    }
                                    is UpdateCheckResult.Error -> {
                                        isCheckingUpdate = false
                                        updateStatusText = "Check failed: ${result.message}"
                                    }
                                }
                            }
                        },
                        enabled = !isCheckingUpdate,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isCheckingUpdate) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text("Check for Updates")
                    }

                    updateStatusText?.let { status ->
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (availableRelease != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    availableRelease?.let { release ->
                        Button(
                            onClick = { showReleaseDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("View Release ${release.tagName} on GitHub")
                        }
                    }
                }
            }

            if (showReleaseDialog && availableRelease != null) {
                val release = availableRelease!!
                AlertDialog(
                    onDismissRequest = { showReleaseDialog = false },
                    title = { Text("Update Available: ${release.tagName}") },
                    text = {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = release.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            if (release.body.isNotBlank()) {
                                Text(
                                    text = release.body,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (release.apkSizeBytes > 0) {
                                Text(
                                    text = "File size: ${formatBytes(release.apkSizeBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showReleaseDialog = false
                                AppUpdateManager.openReleasePageInBrowser(context, release)
                            }
                        ) {
                            Text("Open Release Page")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showReleaseDialog = false }) {
                            Text("Later")
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Free Space Wipe",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                IconButton(onClick = { volumeMonitor.refreshVolumes() }) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh Storage Volumes"
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Overwrite currently free storage blocks to reduce recovery of previously deleted data.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Text(
                        text = "This operation may take a long time and can heavily use storage I/O.",
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "No existing files should be deleted by this feature.",
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (volumes.isNotEmpty()) {
                Text(
                    text = "Target Storage Volume",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                volumes.forEach { volume ->
                    val isSelected = selectedVolume?.id == volume.id
                    val icon = when (volume.kind) {
                        VolumeKind.PRIMARY -> Icons.Default.Smartphone
                        VolumeKind.SD_CARD -> Icons.Default.SdStorage
                        VolumeKind.USB_OTG -> Icons.Default.Usb
                        VolumeKind.OTHER -> Icons.Default.FolderOpen
                    }
                    val statusLabel = when (volume.accessMode) {
                        VolumeAccessMode.DIRECT_FILE -> "Direct Access"
                        VolumeAccessMode.SAF_TREE -> "SAF Access"
                        VolumeAccessMode.NEEDS_PERMISSION -> "Folder Access Required"
                        VolumeAccessMode.UNMOUNTED_OR_UNSUPPORTED -> "Unmounted / Unsupported"
                    }
                    val freeText = volume.freeBytes?.let { "${formatBytes(it)} free" } ?: statusLabel

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isFreeSpaceWipeRunning) {
                                selectedVolumeId = volume.id
                            },
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                enabled = !isFreeSpaceWipeRunning,
                                onClick = { selectedVolumeId = volume.id }
                            )
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = volume.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "$freeText • $statusLabel",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (selectedVolume != null &&
                !selectedVolume.isPrimary &&
                selectedVolume.accessMode == VolumeAccessMode.NEEDS_PERMISSION
            ) {
                OutlinedButton(
                    onClick = {
                        safAccessLauncher.launch(
                            volumeMonitor.createVolumeAccessIntent(selectedVolume)
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Grant Folder Access for ${selectedVolume.label}")
                }
            }

            if (freeSpaceWipeState.status != FreeSpaceWipeStatus.IDLE) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val percent = (freeSpaceWipeState.progress * 100).toInt().coerceIn(0, 100)
                        Text("Status: ${freeSpaceWipeState.message}")
                        Text("Progress: $percent%")
                        Text(
                            "Written ${formatBytes(freeSpaceWipeState.writtenBytes)} / ${
                                formatBytes(
                                    freeSpaceWipeState.estimatedFreeBytes
                                )
                            }"
                        )
                    }
                }
            }

            Button(
                onClick = {
                    val permissionOrchestrator = PermissionOrchestrator(context)
                    if (!permissionOrchestrator.hasNotificationPermission()) {
                        Toast.makeText(
                            context,
                            "Grant notification permission before starting Free Space Wipe.",
                            Toast.LENGTH_LONG
                        ).show()
                        return@Button
                    }

                    val targetVol = selectedVolume
                    if (targetVol == null || targetVol.isPrimary) {
                        if (!permissionOrchestrator.hasAllPermissions()) {
                            Toast.makeText(
                                context,
                                "Grant storage permission before starting Free Space Wipe.",
                                Toast.LENGTH_LONG
                            ).show()
                            return@Button
                        }
                    } else {
                        when (targetVol.accessMode) {
                            VolumeAccessMode.NEEDS_PERMISSION -> {
                                Toast.makeText(
                                    context,
                                    "Grant folder access for ${targetVol.label} first.",
                                    Toast.LENGTH_LONG
                                ).show()
                                return@Button
                            }
                            VolumeAccessMode.UNMOUNTED_OR_UNSUPPORTED -> {
                                Toast.makeText(
                                    context,
                                    "${targetVol.label} is unmounted or unsupported.",
                                    Toast.LENGTH_LONG
                                ).show()
                                return@Button
                            }
                            VolumeAccessMode.DIRECT_FILE, VolumeAccessMode.SAF_TREE -> Unit
                        }
                    }

                    if (ShredderEngine.isAnyDestructiveOperationRunning() && !isFreeSpaceWipeRunning) {
                        Toast.makeText(
                            context,
                            "Another destructive operation is currently active.",
                            Toast.LENGTH_LONG
                        ).show()
                        return@Button
                    }

                    freeSpaceAckChecked = false
                    ackVolumeId = selectedVolume?.id
                    showFreeSpaceConfirmDialog = true
                },
                enabled = !isFreeSpaceWipeRunning,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    selectedVolume?.let { "Start Free Space Wipe (${it.label})" }
                        ?: "Start Free Space Wipe"
                )
            }

            if (isFreeSpaceWipeRunning) {
                Button(
                    onClick = {
                        val activeSessionId = freeSpaceWipeState.sessionId
                        if (!activeSessionId.isNullOrBlank()) {
                            val cancelIntent = Intent(context, ShredderService::class.java).apply {
                                action = FreeSpaceWipeContract.ACTION_CANCEL_FREE_SPACE_WIPE
                                putExtra(FreeSpaceWipeContract.EXTRA_SESSION_ID, activeSessionId)
                            }
                            ContextCompat.startForegroundService(context, cancelIntent)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.Red,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Cancel Wipe")
                }
            }

            if (showFreeSpaceConfirmDialog) {
                val charging = isDeviceCharging(context)
                val targetVol = selectedVolume
                val isVolumeMatched = targetVol != null && targetVol.id == ackVolumeId
                AlertDialog(
                    onDismissRequest = { showFreeSpaceConfirmDialog = false },
                    title = { Text("Confirm Free Space Wipe") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "This action fills free storage on ${targetVol?.label ?: "Internal Storage"} with temporary random data and then removes only the app wipe artifacts."
                            )
                            if (!charging) {
                                Text(
                                    text = "Battery warning: connect charger before starting for long sessions.",
                                    color = Color(0xFFB00020),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = freeSpaceAckChecked && isVolumeMatched,
                                    onCheckedChange = { checked ->
                                        if (isVolumeMatched) {
                                            freeSpaceAckChecked = checked
                                        }
                                    }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("I understand this only targets free space and may take significant time.")
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = freeSpaceAckChecked && isVolumeMatched,
                            onClick = {
                                showFreeSpaceConfirmDialog = false
                                val currentVol = selectedVolume
                                if (currentVol == null || currentVol.id != ackVolumeId) {
                                    Toast.makeText(context, "Volume selection changed. Consent reset.", Toast.LENGTH_SHORT).show()
                                    return@TextButton
                                }
                                val sessionId = ShredderEngine.newSessionId()
                                val startIntent =
                                    Intent(context, ShredderService::class.java).apply {
                                        action = FreeSpaceWipeContract.ACTION_START_FREE_SPACE_WIPE
                                        putExtra(
                                            FreeSpaceWipeContract.EXTRA_MODE,
                                            FreeSpaceWipeContract.MODE_FREE_SPACE_WIPE_ONLY
                                        )
                                        putExtra(FreeSpaceWipeContract.EXTRA_SESSION_ID, sessionId)
                                        putExtra(
                                            FreeSpaceWipeContract.EXTRA_TARGET_VOLUME_LABEL,
                                            currentVol.label
                                        )
                                        if (currentVol.accessMode == VolumeAccessMode.SAF_TREE &&
                                            currentVol.safTreeUri != null
                                        ) {
                                            putExtra(
                                                FreeSpaceWipeContract.EXTRA_TARGET_TREE_URI,
                                                currentVol.safTreeUri.toString()
                                            )
                                        } else {
                                            val dir = volumeMonitor.resolveDirectWipeDirectory(
                                                currentVol
                                            )
                                            if (dir != null) {
                                                putExtra(
                                                    FreeSpaceWipeContract.EXTRA_TARGET_DIR_PATH,
                                                    dir.absolutePath
                                                )
                                            }
                                        }
                                    }
                                ContextCompat.startForegroundService(context, startIntent)
                            }
                        ) {
                            Text("Start")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showFreeSpaceConfirmDialog = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            Text(
                text = "Danger Zone",
                style = MaterialTheme.typography.titleMedium,
                color = Color.Red
            )

            OutlinedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.outlinedCardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ),
                border = BorderStroke(1.dp, Color.Red),
                shape = RoundedCornerShape(8.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Nuclear Option",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = "Permanently wipe all storage and factory reset the device. This is IRREVERSIBLE.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )

                    Button(
                        onClick = {
                            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                                putExtra(
                                    DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                                    ComponentName(context, ShredderDeviceAdminReceiver::class.java)
                                )
                                putExtra(
                                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                                    "Required for the Nuclear Option (Factory Reset)."
                                )
                            }
                            deviceAdminLauncher.launch(intent)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.AdminPanelSettings, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Enable Device Admin")
                    }

                    var showNuclearDialog by remember { mutableStateOf(false) }
                    var verificationText by remember { mutableStateOf("") }
                    val requiredVerification = "NUCLEAR WIPE"

                    Button(
                        onClick = { showNuclearDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.Red,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Wipe & Reset")
                    }

                    if (showNuclearDialog) {
                        AlertDialog(
                            onDismissRequest = {
                                showNuclearDialog = false
                                verificationText = ""
                            },
                            title = { Text("WARNING: NUCLEAR OPTION", color = Color.Red) },
                            text = {
                                Column {
                                    Text(
                                        "This action will perform a secure overwrite of all free space, wipe all user storage, and execute a full FACTORY RESET.\n\nAll photos, files, and accounts will be permanently destroyed. This is IRREVERSIBLE.\n\nTo proceed, please type \"$requiredVerification\" below:",
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(16.dp))
                                    TextField(
                                        value = verificationText,
                                        onValueChange = { verificationText = it },
                                        placeholder = { Text("Type phrase here") },
                                        singleLine = true,
                                        isError = verificationText.isNotEmpty() && verificationText != requiredVerification,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        showNuclearDialog = false
                                        verificationText = ""
                                        securityGating.authenticate(
                                            activity = context as FragmentActivity,
                                            title = "Nuclear Option Authorization",
                                            subtitle = "Authenticate to execute a total wipe and factory reset.",
                                            onSuccess = {
                                                val intent = Intent(
                                                    context,
                                                    ShredderService::class.java
                                                ).apply {
                                                    putExtra("fullWipe", true)
                                                }
                                                ContextCompat.startForegroundService(
                                                    context,
                                                    intent
                                                )
                                            },
                                            onError = { _, errString ->
                                                Toast.makeText(
                                                    context,
                                                    "Authentication failed: $errString",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        )
                                    },
                                    enabled = verificationText == requiredVerification
                                ) {
                                    Text("INITIATE WIPE", color = Color.Red)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = {
                                    showNuclearDialog = false
                                    verificationText = ""
                                }) {
                                    Text("CANCEL")
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun isDeviceCharging(context: Context): Boolean {
    val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    val batteryStatus = context.registerReceiver(null, filter)
    val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    return status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
}

private fun formatBytes(size: Long): String {
    if (size <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = size.toDouble()
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return String.format(Locale.getDefault(), "%.2f %s", value, units[unitIndex])
}
