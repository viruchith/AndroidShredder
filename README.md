# Shredder - Secure File Deletion & Device Wiper for Android

[![Version](https://img.shields.io/badge/Version-1.6-blue.svg)](https://github.com/viruchith/shredder/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android-green.svg)](https://developer.android.com)
[![Min SDK](https://img.shields.io/badge/Min%20SDK-24%20(Android%207.0)-blue.svg)](https://developer.android.com/studio/releases/platforms)
[![Target SDK](https://img.shields.io/badge/Target%20SDK-36-blue.svg)](https://developer.android.com/studio/releases/platforms)
[![Language](https://img.shields.io/badge/Language-Kotlin-blueviolet.svg)](https://kotlinlang.org)
[![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-orange.svg)](https://developer.android.com/jetpack/compose)

Shredder is a high-security Android application designed to safely delete files, folders, and wipe unused space. It provides a highly defensive security posture by gating access behind device locks and biometric credentials, shielding critical system files from accidental shredding, and offering a dual-layered "Nuclear Option" (Full Factory Reset).

---

## 🎯 Threat Model

Shredder is engineered to mitigate specific security threats while operating under the sandboxed constraints of the Android platform:

*   **Threat 1: Device Loss / Physical Theft**
    *   *Mitigation*: Shredder gates access app-wide. If an attacker gains physical possession of an unlocked phone, they cannot open Shredder to inspect sensitive hidden files or run destructive actions without a secondary biometric/PIN challenge.
*   **Threat 2: Post-Deletion Forensic Recovery**
    *   *Mitigation*: Shredder overwrites target blocks in place with pseudo-random and structured bit-patterns (and optionally unlinks them when deletion is enabled). This prevents undelete tools and forensic software from recovering original file content.
*   **Threat 3: Metadata / Identity Leakage**
    *   *Mitigation*: When **Delete files & folders after shredding** is enabled in Settings, files are renamed to random string identifiers and truncated to `0` bytes prior to deletion, erasing trace elements of original filenames and lengths. By default, Shredder performs strict in-place content overwriting while preserving filenames and folder structure.
*   **Threat 4: Coerced Device Wipe (Emergency)**
    *   *Mitigation*: The "Nuclear Option" is available to immediately initiate a cryptographic wipe and factory reset if the device's physical security is compromised.

---

## ⚠️ Limitations of Modern Storage (eMMC / UFS / SSD)

Unlike old magnetic platters where bits were directly overwritten on physical tracks, modern smartphones use **Flash-based Solid-State Storage (eMMC/UFS)** which operates under fundamentally different mechanics:

1.  **Flash Translation Layer (FTL)**: Modern storage chips utilize an FTL to map logical blocks to physical NAND flash cells. When a file is overwritten, the storage controller writes the new data to a *different* physical block (out-of-place writes) and marks the old block as "dirty" to be garbage-collected later.
2.  **Wear Leveling**: To prolong storage life, the controller distributes write operations evenly across cells. An in-place overwrite is not physically guaranteed.
3.  **Over-Provisioning**: Storage chips maintain hidden sectors for bad block replacement. Sensitive data might reside in these hidden sectors, unreachable by standard file-system APIs.

### How Shredder Mitigates This
*   **Free Space Wiper**: Because individual file overwriting can leave orphaned "dirty" blocks in free space, Shredder provides a **Free Space Wiper**. This creates a continuous stream of temporary wipe chunks and fills the storage partition to its limits (triggering `ENOSPC`). The chunk content follows the selected algorithm's first pass profile (commonly random entropy). This pushes the FTL to garbage-collect and rewrite unallocated blocks, reducing residual recovery surface.
*   **Hardware Encryption**: Modern Android devices use File-Based Encryption (FBE). For absolute secure deletion of the entire chip, the **Nuclear Option (Factory Reset)** discards the device's master encryption keys, rendering all physical flash sectors permanently unreadable instant-by-instant.

---

## 🔒 Hardened Security Gateways

1.  **Strict Security Posture Enforcement**
    *   If no lock screen credentials (PIN, Pattern, Password, or Biometrics) are configured, Shredder **blocks application access**. Instead of bypassing or warning via a toast, the app displays a full-screen block and guides the user to System Settings to secure their device first.
2.  **Accidental Destruction Safeguards**
    *   The standard file shredder incorporates path analysis via `DestructiveOrchestrator` to automatically block the shredding of critical system folders (like `/`, `/storage/emulated/0`, `/sdcard`, `/Android/data`, and `/Android/obb`).
3.  **Dual-Layered Nuclear Option**
    *   To prevent accidental triggers, clicking the Nuclear Option does *not* immediately launch authentication. Instead, it prompts a high-visibility warning dialog requiring the user to explicitly type the phrase **"NUCLEAR WIPE"** in a text field. Once typed, the user must then pass a biometric/device credential authentication check before the reset service starts.

---

## 🚀 Key Features

*   **External SD Card & USB OTG Support**: Automatically detects internal storage, external SD cards, and USB OTG mass-storage drives with live hot-plug/unmount/remount updates. Supports direct file access on Android 11+ (with `MANAGE_EXTERNAL_STORAGE`) and Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) folder/drive linking across Android 7.0 through Android 17.
*   **In-Place Shredding by Default (Opt-In Deletion)**: For individual file and folder runs, Shredder overwrites file contents in place across all configured passes without renaming, truncating, or deleting files and directories. Users can opt in to full rename + truncate + delete behavior via **Settings -> Deletion Behavior** (Full Disk / Nuclear Wipe and Free Space Wipe temp-chunk cleanup are unaffected).
*   **Anytime File Browser Reload**: Refresh the active storage volume and directory listing at any time via the Top App Bar **Reload** action, automatically clearing stale state and preserving valid selections.
*   **Configurable Multi-Pass Shredding**: Implements multiple secure, industry-standard overwrite algorithms with explicit manual `fsync` flushing across both direct files and SAF document URIs.
*   **Recursion Guards**: The counting and shredding engines track canonical paths / document IDs to prevent infinite loops from circular symlinks.
*   **Real-time Log Console**: Fully collapsible and memory-sanitized console in the UI. Absolute file paths are never printed to system `logcat` to avoid metadata leakage.
*   **Foreground Service Execution**: Runs shredding operations in a Foreground Service to prevent the OS from killing the process during intensive disk operations.
*   **Free Space Wipe Only (Settings)**: Dedicated operation supporting both direct volumes (Internal Storage / SD card / USB OTG) and SAF-linked external trees, with live progress, cancel support, and cleanup guarantees.
*   **Keep-Awake Reliability**: While destructive operations run, the app keeps the screen awake in-app and holds a service-level partial WakeLock to reduce pause/throttle risk when the device idles.

---

## 🎛 Supported Shredding Algorithms

Users can customize the secure overwrite sequence to balance performance and security needs:

1.  **Fast (1-pass)**
    *   *Sequence*: 1 × Cryptographically strong Random entropy.
    *   *Best use*: Recommended for Solid-State Drives (SSDs) and modern flash storage where block-level wear-leveling makes multi-pass schemes less useful.
2.  **Standard (3-pass)** *(Default)*
    *   *Sequence*: Random -> Alternating Bit Patterns (`0xAA`/`0x55`) -> Random.
    *   *Best use*: Excellent, general-purpose multi-pass balance.
3.  **DoD 5220.22-M (7-pass)**
    *   *Sequence*: Zeros (`0x00`) -> Ones (`0xFF`) -> Random -> Pattern `0x96` -> Zeros (`0x00`) -> Ones (`0xFF`) -> Random.
    *   *Best use*: Fully compliant with the United States Department of Defense specifications for secure overwrite media sanitization.
4.  **Schneier (7-pass)**
    *   *Sequence*: Zeros (`0x00`) -> Ones (`0xFF`) -> 5 × Random passes.
    *   *Best use*: Bruce Schneier's highly acclaimed algorithm combining block boundary limits with high-entropy cryptographic randomization.
5.  **Gutmann (35-pass)**
    *   *Sequence*: 4 × Random -> 27 structured alternating pattern passes targeting raw magnetic sector encoding -> 4 × Random.
    *   *Best use*: Legacy sanitization standard originally formulated for magnetic disk media. *Warning: Extremely slow on large files due to extensive I/O passes.*

---

## ⚙️ Settings & Customization

A dedicated **Settings Screen** is accessible from the top toolbar's gear button, allowing users to:
*   **Select active algorithms**: Instantly switch between Fast, Standard, DoD, Schneier, and Gutmann algorithms.
*   **Configure Deletion Behavior**: Toggle **Delete files & folders after shredding** (Off by default for in-place overwriting; On for rename -> truncate -> delete).
*   **Gutmann Warning**: A prominent warning banner is displayed next to the Gutmann option to alert users of the performance penalty (⚠️ *Extremely slow — 35 passes*).
*   **Preferences Persistency**: Selected algorithms and deletion behavior are persisted across application restarts using the device's standard private `SharedPreferences` via the `ShredderPreferences` helper.
*   **Dynamic Progress Feedback**: The progress label dynamically transitions from percentage to real-time `Pass X of Y (Pass Label)` info tracking based on the selected algorithm's length, while the Top App Bar subtitle indicates the active algorithm and mode (`In-place` or `Delete`).

---

## 🛡 Permission Details

*   **`MANAGE_EXTERNAL_STORAGE` (All Files Access)**: Required on Android 11+ to browse and securely shred user-selected files on shared storage.
*   **`WRITE_EXTERNAL_STORAGE`**: Legacy permission required on Android 10 and lower.
*   **`POST_NOTIFICATIONS`**: Required on Android 13+ to display the ongoing shredding progress notification.
*   **`WAKE_LOCK`**: Required so the foreground service can hold a `PARTIAL_WAKE_LOCK` during long-running shredding and wipe operations.
*   **Device Administrator (`DevicePolicyManager`)**: Required to obtain privileges for the `wipeData(0)` API to execute the Nuclear Option.

---

## 🛠 Setup & Usage Instructions

### 1. Enable Device Lock
Ensure your phone has a secure PIN, pattern, password, or biometrics configured.

### 2. Grant Storage Permissions
On start, the app will request the necessary storage permissions.
*   *Android 11+*: Grant the "All Files Access" setting when prompted.
*   *Android 10-*: Accept the standard runtime permission.

### 3. Customize Shredding Algorithm
1.  Tap the **Settings (Gear)** icon in the top toolbar.
2.  Review and select your preferred secure erasure algorithm.

### 4. (Optional) Enable Nuclear Option (Factory Reset)
1.  Tap the **Device Admin (Shield)** icon in the top toolbar.
2.  Follow the system prompt to activate Secure Shredder as a **Device Administrator**.

### 5. Shredding Files (Internal, SD Card & USB OTG)
1.  Use the **Volume Switcher Bar** below the toolbar to switch between Internal Storage, detected SD cards / USB OTG drives, or tap **Add External Folder** (`+`) to link a drive/folder via Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`).
2.  Navigate the directory tree using the built-in file explorer, and tap **Reload** in the toolbar anytime to refresh external or internal changes.
3.  Select files and folders using the checkboxes.
4.  Tap the **Trash Icon** to review total size/count and active mode (`Confirm In-Place Shredding` by default, or `Confirm Shred & Delete` if deletion is enabled in **Settings -> Deletion Behavior**), then confirm to shred.

### 6. Free Space Wipe Only
1.  Open **Settings**.
2.  In **Free Space Wipe**, select the **Target Storage Volume** (Internal Storage, mounted SD card / USB OTG drive, or linked SAF volume), review warnings, and tap **Start Free Space Wipe**.
3.  Confirm acknowledgement in the dialog and start the session.
4.  Track progress in-app and in notification; use **Cancel Wipe** (or notification cancel action) to stop safely.

Safety guarantees for this mode:
*   Direct-mode wipe artifacts are created only under the selected volume's app external cache wipe directory (for example `Android/data/<package>/cache/free_space_wipe/<sessionId>/`) or inside a dedicated `.shredder_wipe_<sessionId>` directory for SAF trees.
*   Cleanup never enumerates or deletes outside this wipe directory (canonical path / tree-guarded).
*   Temporary wipe files are securely cleaned (rename -> truncate to `0` -> `fd.sync()` -> delete).
*   This mode is independent from Nuclear Option and never calls `DevicePolicyManager.wipeData()`.

---

## 🏗 Build Requirements

*   **Android SDK**: targetSdk 36, minSdk 24
*   **Language**: Kotlin 2.2.10
*   **UI Framework**: Jetpack Compose
*   **Build System**: Gradle 9.9.3 / AGP 9.5.3 (Kotlin DSL `.kts`)

---

## 🆕 What's New (v1.6)

*   **External SD Card & USB OTG Support**: Added `StorageVolumeMonitor`, `StorageVolumeInfo`, `StorageTarget` (`FileTarget` & `SafTarget`), and `SafHelper` to discover, browse, shred, and wipe free space across internal storage, external SD cards, and USB OTG drives on Android 7.0 through Android 17.
*   **Multi-Volume Browser & Anytime Reload**: Added `VolumeSwitcherBar` with live capacity badges, persistent `ACTION_OPEN_DOCUMENT_TREE` folder/drive linking for Android 10 & below or restricted drives, live mount/unmount/hot-plug updates, and an anytime **Reload** action in the top toolbar.
*   **Multi-Volume Free Space Wipe**: Updated **Settings -> Free Space Wipe** with a **Target Storage Volume** selector supporting both direct-access volumes and SAF-linked document trees.
*   **FUSE/VFAT Free Space Wipe Reliability Fix**: Fixed `SyncFailedException` / `EIO` errors at 99% during full SD card Free Space Wipe by flushing per 1 MB buffer near disk exhaustion, handling near-full sync errors as clean `ENOSPC` completion, and hardening temp-file deletion cleanup.
*   **Multi-Volume Root Protection**: Extended `DestructiveOrchestrator` to block bulk shredding of any attached volume's root or protected system/media folders across all drives.

---

## 🆕 What's New (v1.5)

*   **Android 10 (API 29) Device Lock Compatibility**: Resolved an issue where Android 10 devices and emulators continued prompting to set up a screen lock even after setting a PIN, pattern, or password. Used `KeyguardManager.isDeviceSecure` for reliable credential detection on API 29 and below, where `BiometricManager.canAuthenticate(BIOMETRIC_STRONG | DEVICE_CREDENTIAL)` is unsupported.
*   **Android 10 (API 29) File System & Directory Access**: Resolved an issue where the file explorer displayed no directories on Android 10 after granting storage permissions. Configured `android:requestLegacyExternalStorage="true"` in the application manifest to opt out of isolated scoped storage on API 29, and ensured both `READ_EXTERNAL_STORAGE` and `WRITE_EXTERNAL_STORAGE` are requested and verified.
*   **API 29 Biometric & Credential Authentication Fix**: Configured `BiometricPrompt` on Android 10 to use supported authenticator parameters without unsupported `CryptoObject` bindings with device credentials, eliminating `IllegalArgumentException` and keystore initialization failures on devices without enrolled biometrics.
*   **Automatic Screen Lock & Permission Re-check on Resume**: Integrated a lifecycle observer (`ON_RESUME`) in `MainActivity` to automatically re-evaluate device security and storage permissions when returning from System Settings, removing the need to restart the app or manually tap "Retry Check".

---

## 🆕 What's New (v1.4)

*   **Critical Integer Overflow Fix**: Pattern-based overwrite passes now correctly handle files larger than 2 GB, ensuring full shred integrity on large files.
*   **Thread-Safe Algorithm Snapshots**: The selected shredding algorithm is now captured at session start, preventing race conditions if settings are changed mid-operation.
*   **Bounded Thread Pool**: Replaced the unbounded work queue with a capacity-limited queue (`ArrayBlockingQueue`) and `CallerRunsPolicy` to prevent out-of-memory crashes when shredding thousands of files.
*   **Progress Overflow Prevention**: Progress calculations use `Double` arithmetic to prevent `Long` overflow on very large file sets with many passes.
*   **Expanded Path Protection**: `DestructiveOrchestrator` now guards additional system directories (`/system`, `/vendor`, `/data`, `/proc`, `/dev`, `/sys`) and top-level user media folders (DCIM, Download, Pictures, Documents, Music, Movies).
*   **O(1) File Selection Performance**: Selection logic uses `HashSet`-backed containment checks, eliminating quadratic performance on large file lists.
*   **Explicit PendingIntents (Security)**: All foreground service notifications now use explicit `PendingIntent` targets with `FLAG_IMMUTABLE`, resolving CodeQL SAST findings.
*   **GitHub Actions CI Pipeline**: Added automated code quality (Lint), build validation, unit testing, and CodeQL SAST analysis on every push and pull request.
*   **File Path Validation**: Service-layer file deserialization now validates that paths still exist before shredding, preventing stale-reference errors.
*   **Named Constants**: Extracted magic numbers (`SHRED_BUFFER_BYTES`, `MAX_CONSOLE_LOG_ENTRIES`, `MAX_SHRED_QUEUE_SIZE`) for improved readability and maintainability.

---

## 🆕 What's New (v1.3)

*   **Operational Keep-Awake Hardening**: Added in-app `FLAG_KEEP_SCREEN_ON` during active destructive operations and a service-level `PARTIAL_WAKE_LOCK` lifecycle for long-running tasks.
*   **Secure Temp Wipe Cleanup**: Free-space wipe and legacy free-space teardown now securely clean temporary wipe artifacts using metadata-minimizing deletion flow.
*   **Improved Free Space Wipe Telemetry**: Added dedicated free-space status/progress messaging for writing, cleanup, completion, cancellation, and failure states.
*   **Configurable Overwrite Algorithms**: Choose from Fast (1-pass), Standard (3-pass), DoD 5220.22-M (7-pass), Bruce Schneier (7-pass), and Peter Gutmann (35-pass) algorithms.
*   **Hardened Danger Zone in Settings**: Removed the highly destructive "Nuclear Option" and "Device Admin" buttons from the main screen's top app bar to prevent accidental triggers. They are now cleanly isolated within a dedicated, red-bordered "Danger Zone" card at the bottom of the Settings screen.
*   **State-Preserving Navigation**: Replaced inline screen-switching logic with a unified, type-safe `AppScreen` enum-driven state. This guarantees that your current directory level, file selections, and search/sort queries survive transitions to the Settings or About screens and back.
*   **Fully Clickable About Screen Links**: Wrapped both the labels (e.g. "Website:") and URLs in unified clickable rows with underlined styling and primary color highlights, increasing click target accessibility.
*   **Contextual Back-Button Interception**: Registered a standard Compose `BackHandler` that contextually intercepts the system back button—navigating up parent directories in the file browser or returning to the browser from secondary screens—without abruptly exiting the app unless you are at the storage root.
*   **Dead Code Cleanup**: Eliminated unused legacy `Shredder.kt` file for better project maintainability.

*Disclaimer: Data deleted with Shredder is IRREVERSIBLE. Use with caution.*
