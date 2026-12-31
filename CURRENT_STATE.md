# Current State of Shredder

This document provides a technical overview of the current architecture, security guarantees, recent modifications, and follow-up development goals for the Secure Shredder application.

---

## 🏗 Architecture Overview

The app is built on a modern Android stack with a decoupled, state-driven Jetpack Compose UI. It separates business rules, permission orchestration, security posture gating, and filesystem operations into modular, easily testable classes.

```
                    ┌────────────────────────┐
                    │      MainActivity      │ (Compose UI & State Binding)
                    └───────────┬────────────┘
                                │
         ┌──────────────────────┼──────────────────────┬──────────────────────┐
         ▼                      ▼                      ▼                      ▼
┌─────────────────┐   ┌─────────────────┐    ┌─────────────────┐    ┌──────────────────┐
│ SecurityGating  │   │  Permission-    │    │ FileBrowserModel│    │  Destructive-    │
│  (Auth, Biometrics) │  Orchestrator   │    │ (Sort/Filter/List) │   │  Orchestrator    │
└─────────────────┘   └─────────────────┘    └─────────────────┘    └──────────────────┘
         │                      │                      │                      │
         ▼                      ▼                      ▼                      ▼
┌─────────────────┐   ┌─────────────────┐    ┌─────────────────────────────────────────┐
│ SettingsScreen  │   │StorageVolume-   │    │             ShredderEngine              │
│ (Algo & Target) │   │Monitor & SafHelp│───▶│ (Direct File & SAF Tree Disk I/O)       │
└─────────────────┘   └─────────────────┘    └─────────────────────────────────────────┘
         │                                                      ▲
         ▼                                                      │
┌──────────────────┐                                            │
│ShredderPreferences│ ──────────────────────────────────────────┘
└──────────────────┘
```

---

## 🗂 Major Components & Responsibilities

1.  **`MainActivity`**: Orchestrates UI rendering, binds lifecycle states, and forwards user actions. Calls `ShredderEngine.init(applicationContext)` in `onCreate()`, hosts `VolumeSwitcherBar`, `BrowserLocation` (`DirectDir` / `SafDir`), anytime reload (`reloadAnytime()`), reactive TopAppBar algorithm & mode indicator (`In-place` vs `Delete`), high-risk warning dialog with flagged target details & per-action `OVERRIDE & PROCEED` option, dynamic shred confirmation dialog, and volume state banners. Uses no inline business, sorting, or security logic.
2.  **`StorageVolumeMonitor`, `StorageVolumeInfo`, `StorageTarget`, `SafHelper` (`storage/` package)**:
    *   Discovers internal storage, SD cards, and USB OTG drives via `StorageManager`, external app dirs, and USB host status.
    *   Listens to live mount/unmount/USB events (`StorageVolumeCallback` on API 30+ and media/USB broadcasts on API 24–29) and emits `volumesFlow` + `reloadSignalFlow`.
    *   Abstracts targets as `Parcelable` `StorageTarget.FileTarget` (direct `File` I/O) and `StorageTarget.SafTarget` (`DocumentFile` / `ContentResolver` SAF I/O) with persistent URI permission management.
3.  **`SettingsScreen`**:
    *   Exposes a reactive RadioGroup-style selection panel bound to `ShredderEngine.currentAlgorithmFlow` for available shredding algorithms with pass counts and Gutmann warning banner.
    *   Includes a **Deletion Behavior** section with opt-in **Delete files & folders after shredding** and **Override high-risk path protection** `Switch` controls (both disabled during active file shredding).
    *   Includes a **Free Space Wipe** section with a **Target Storage Volume** selector (supporting direct-access and SAF-linked volumes), live status/progress, and a **Danger Zone** isolating Nuclear Option & Device Admin controls.
4.  **`ShredderPreferences`**:
    *   A persistent configuration helper built with standard Android private `SharedPreferences` and synchronous `prefs.edit(commit = true)` writes.
    *   Handles reading and writing selected algorithm keys, deletion behavior (`delete_after_shred`, default `false`), high-risk override (`allow_high_risk_override`, default `false`), and buffer settings across app lifecycle states.
5.  **`ShredAlgorithm` & `ShredPass`**:
    *   A type-safe `sealed class` mapping available shredding options (Fast 1-pass, Standard 3-pass, DoD 5220.22-M 7-pass, Bruce Schneier 7-pass, and Peter Gutmann 35-pass).
    *   Exposes individual passes and type-specific configurations (`RANDOM`, `ZEROS`, `ONES`, and repeating binary `PATTERN`s).
6.  **`ShredderEngine` (Core logic)**:
    *   Idempotent `init(context)` (guarded by `initLock`) hydrates algorithm, deletion mode, and high-risk override settings across both `MainActivity` and `ShredderService`.
    *   Executes standard multi-pass overwriting across both direct files and SAF document URIs (`secureShredTargets`, `secureShredSaf`).
    *   Supports in-place shredding by default (`deleteAfterShred = false`, overwriting bytes `0..length-1` and flushing without renaming, truncating, or deleting files/directories) and full rename + truncate + delete when `deleteAfterShred = true`.
    *   Exposes real-time progress (`progressFlow`), step-by-step pass descriptors (`currentPassFlow`), and reactive preference flows (`currentAlgorithmFlow`, `deleteAfterShredFlow`, `allowHighRiskOverrideFlow`).
    *   Includes circular symlink / document-ID recursion protection.
    *   Provides partitioned free-space filling until exhaustion (`wipeFreeSpaceSafely` and `wipeFreeSpaceSafelySaf`), including near-full buffer syncing and FUSE/VFAT `SyncFailedException` `ENOSPC` handling (`isOutOfSpaceFailure`).
7.  **`ShredderService`**:
    *   Runs as a Foreground Service to prevent OS termination during deep disk I/O and hydrates `ShredderEngine` preferences in `onCreate()`.
    *   Triggers standard target shredding (`StorageTarget` with `EXTRA_DELETE_AFTER_SHRED`), dedicated **Free Space Wipe Only** sessions (direct directory or SAF tree URI), or (separately) Nuclear Option reset flow.
    *   Free Space Wipe notifications include live progress and a direct Cancel action.
8.  **`SecurityGating`**:
    *   Decoupled, testable security utility that detects active lock-screen states across API 24–37 (`KeyguardManager.isDeviceSecure` on API <= 29, `BiometricManager` on API 30+).
    *   Orchestrates native BiometricPrompt challenges.
9.  **`PermissionOrchestrator`**:
    *   Centrally handles scoped storage checks (`MANAGE_EXTERNAL_STORAGE` on API 30+, legacy `READ/WRITE_EXTERNAL_STORAGE` on API <= 29) and `POST_NOTIFICATIONS` checks.
10. **`FileBrowserModel`**:
    *   Pure-Kotlin business rules for querying (`FileTarget` and `SafTarget`), case-insensitive searches, and multi-criteria sorting (Name, Size, Date).
    *   Ensures directories always appear first.
11. **`FileSelectionLogic`**:
    *   Pure-Kotlin operations for state lists (`StorageTarget` ID-based toggling, selecting all, deselecting all, and checking status).
12. **`DestructiveOrchestrator`**:
    *   Classifies paths and `StorageTarget`s into `RiskLevel` (`NONE`, `OVERRIDABLE_HIGH_RISK`, `CRITICAL_BLOCKED`).
    *   Unconditionally blocks OS-critical paths (`/`, `/system`, `/data`, etc.) and storage volume roots (internal, SD card, USB OTG), scopes `highRiskUserDirs` (`/Download`, `/DCIM`, etc.) to primary internal storage only so external drive folders are shreddable, and supports explicit overridability for primary top-level media folders and `/Android` subtrees.
13. **`Free Space Wipe` (Session Mode)**:
    *   Exposed from Settings as a standalone operation independent of Nuclear Option.
    *   Writes only to app-scoped temp artifacts under `.../Android/data/<package>/cache/free_space_wipe/<sessionId>/` (or `.shredder_wipe_<sessionId>` for SAF trees).
    *   Uses canonical-path / SAF tree validation before every cleanup delete to prevent out-of-scope file removal.

---

## 🔒 Security Decisions & Assumptions

*   **Forced Strong Security Posture**: Prior versions allowed users with zero screen-lock security to access the app and run destructive actions. This fallback has been **fully blocked**. The app now detects unsecured devices and displays a full-screen lock blocker directing them to system settings.
*   **No Path Leaks in Logcat**: Standard `logcat` is sanitized. Absolute file paths are never printed to system logs. Only local file names appear inside the collapsible, memory-limited UI console.
*   **Dual-Layered confirmation**: Before launching biometrics for the high-risk Factory Reset, the user must explicitly type **"NUCLEAR WIPE"** into a text field. This mitigates accidental trigger risk.
*   **Safe-Failover on Overwrites**: If a file block write fails (due to write permissions, locked blocks, or hardware failures), Shredder compensates the progress bar and reports a localized warning. When `deleteAfterShred` is enabled, it attempts file truncation and standard delete as a fallback; in default in-place mode, existing files and directories are preserved.
*   **Strict Mode Separation**: Free Space Wipe mode is guarded from factory reset paths by design; it does not call `DevicePolicyManager.wipeData()`.
*   **Cooperative Cancellation**: Free Space Wipe uses session-scoped cancel tokens and cleanup-on-cancel to avoid leaving partial wipe artifacts.

---

## ⚠️ Known Limitations & Risks

*   **Out-of-Place Writes on NAND Flash (eMMC/UFS)**: Overwriting single files cannot guarantee physical block erasure due to wear-leveling and FTL mapping (see README.md). The Free Space Wiper must be run alongside regular shreds to clean mapped block remnants.
*   **File-Based Encryption (FBE) Remnants**: Deleting data does not purge old keys from memory immediately unless the Nuclear Option (Factory Reset) is executed, which discards keys at the hardware level.

---

## 🛠 What Was Changed in This Task

1.  **Refactoring & Cleanup**:
    *   Removed the unused legacy, dead-code `/com/viruchith/shredder/Shredder.kt` file.
    *   Extracted dynamic algorithm configurations and preferences out of core disk I/O logic.
2.  **Configurable Overwriting**:
    *   Introduced `ShredAlgorithm` and `ShredPass` defining Fast (1-pass), Standard (3-pass), DoD 5220.22-M (7-pass), Schneier (7-pass), and Gutmann (35-pass) overwrite configurations.
    *   Configured `ShredderEngine.kt` to run dynamic, pass-specific overwriting loop sequences.
    *   Updated mathematical progress computations to use `totalBytes * currentAlgorithm.passes.size` for perfect visual reliability.
3.  **Preferences Storage**:
    *   Created `ShredderPreferences.kt` to load, check, and persist selected algorithm configurations across app lifecycles.
4.  **Jetpack Compose Settings**:
    *   Created `SettingsScreen.kt` featuring RadioGroup algorithm configurations and a performance warning chip.
    *   Added Settings navigation controls and active algorithm visual indicators below the main progress bar.
5.  **Test Coverage**:
    *   Appended 2 high-value, JVM-compatible algorithm testing methods to `ShredderUnitTest.kt`, validating that all algorithms configure the exact required pass lengths and types. All 12 unit tests pass beautifully.
6.  **Free Space Wipe Only (New)**:
    *   Added a Settings section with explicit warnings, acknowledgement checkbox, and Start/Cancel controls.
    *   Added `FREE_SPACE_WIPE_ONLY` service mode and `CANCEL_FREE_SPACE_WIPE` action using `sessionId` routing.
    *   Added typed free-space result/state model (`Completed`, `Cancelled`, `Failed`) with progress semantics based on initial free-space estimate.
    *   Added safety-bound cleanup that deletes only app-created wipe artifacts under the session directory.
7.  **Android 10 (API 29) Compatibility (Device Lock & File System)**:
    *   Updated `SecurityGating.isDeviceSecure()` to leverage `KeyguardManager.isDeviceSecure` on API 29 and below where `BiometricManager.canAuthenticate(BIOMETRIC_STRONG | DEVICE_CREDENTIAL)` is unsupported.
    *   Configured `android:requestLegacyExternalStorage="true"` in `AndroidManifest.xml` and updated runtime permission checks to require both `READ_EXTERNAL_STORAGE` and `WRITE_EXTERNAL_STORAGE`, enabling full directory listing on Android 10 without scoped storage blocking `File.listFiles()`.
    *   Handled Android 10 authentication through `BiometricPrompt` with `BIOMETRIC_WEAK | DEVICE_CREDENTIAL` and without unsupported `CryptoObject` bindings when strong biometrics are absent.
    *   Added lifecycle `ON_RESUME` re-checking in `MainActivity` to automatically clear the unsecured barrier and update permissions upon returning from System Settings.
8.  **Multi-Volume External SD Card & USB OTG Support (v1.6)**:
    *   Added `storage/` package (`StorageVolumeMonitor`, `StorageVolumeInfo`, `StorageTarget`, `SafHelper`) and `androidx.documentfile:documentfile:1.1.0` for unified direct `File` and SAF `DocumentFile` browsing, shredding, and Free Space Wipe.
    *   Added `VolumeSwitcherBar`, persistent `ACTION_OPEN_DOCUMENT_TREE` linking, anytime TopAppBar **Reload**, and live mount/unmount/hot-plug updates in `MainActivity`.
    *   Added multi-volume **Target Storage Volume** selection in `SettingsScreen` and multi-volume root protection in `DestructiveOrchestrator`.
    *   Hardened `ShredderEngine` against `SyncFailedException` / `EIO` during FUSE/VFAT SD card Free Space Wipe exhaustion (`isOutOfSpaceFailure` + near-full per-buffer `sync()`) and verified on Android 10, Android 11, and Android 17 emulators.
9.  **In-Place Shredding Default & Opt-In Deletion Toggle**:
    *   Added `KEY_DELETE_AFTER_SHRED` (`false` by default) in `ShredderPreferences` and reactive `deleteAfterShredFlow` / `setDeleteAfterShred()` in `ShredderEngine`.
    *   Updated `ShredderEngine` direct and SAF shredding paths (`recursiveShred`, `recursiveShredSaf`, `secureShred`, `secureShredSaf`) to perform in-place multi-pass overwrites while preserving filenames, sizes, and directories by default, and deleting only when `deleteAfterShred` is enabled (Nuclear Option and Free Space Wipe unaffected).
    *   Added the **Deletion Behavior** card (`Delete files & folders after shredding` switch) to `SettingsScreen`, `EXTRA_DELETE_AFTER_SHRED` + `init(applicationContext)` to `ShredderService`, and dynamic `In-place` / `Delete` TopAppBar & confirmation dialog copy to `MainActivity`.
    *   Added 4 new unit tests in `ShredderUnitTest` and verified end-to-end on Android 10 (API 29) and Android 17 (API 37) emulators.
10. **External Folder Filtering Fix, Settings Persistence Fix & High-Risk Path Override (v1.6.1, Issues #14 & #15)**:
    *   Scoped `DestructiveOrchestrator` top-level user media folder protection (`highRiskUserDirs`) to primary internal storage only (`isTopLevelUserDir` / `isPrimaryVolume`) so folders like `Download` on USB OTG drives and SD cards can be shredded cleanly (#14).
    *   Introduced `DestructiveOrchestrator.RiskLevel` (`NONE`, `OVERRIDABLE_HIGH_RISK`, `CRITICAL_BLOCKED`), `hasCriticalBlockedTargets()`, per-dialog flagged path listing + `OVERRIDE & PROCEED` checkbox in `MainActivity`, and a persistent **Override high-risk path protection** switch (`KEY_ALLOW_HIGH_RISK_OVERRIDE`) in `SettingsScreen`.
    *   Fixed Settings & Deletion Toggle persistence (#15) by initializing `ShredderEngine.init(applicationContext)` in `MainActivity.onCreate()`, synchronizing initialization with `initLock`, exposing reactive `currentAlgorithmFlow` and `allowHighRiskOverrideFlow`, and committing `ShredderPreferences` edits synchronously (`commit = true`).
    *   Bumped `versionCode` to `8` and `versionName` to `1.6.1`, expanded `ShredderUnitTest` (25 total passing unit tests), and verified end-to-end on Android 10 (`Medium_Phone_A10`).
11. **Free Space Wipe Thermal & Performance Optimization (v1.6.2)**:
    *   Replaced blocking `SecureRandom.nextBytes` per 1 MB block during free space wipes with non-blocking `Xorshift64*` PRNG (`fillRandomBuffer`), eliminating CPU bottlenecks and thermal buildup.
    *   Added **Thermal Micro-Yielding** (`WIPE_YIELD_INTERVAL_BYTES` = 32 MB, `WIPE_YIELD_SLEEP_MS` = 10 ms) to prevent USB OTG pendrive and micro-SD controller overheating.
    *   Increased hardware sync interval to 64 MB (`WIPE_SYNC_INTERVAL_BYTES`), reducing `fsync()` SCSI cache flush stalls by 75% on USB OTG buses.
    *   Throttled UI progress emissions (`WIPE_PROGRESS_UPDATE_INTERVAL_BYTES` = 8 MB) for smooth rendering without main-thread lock contention.
    *   Bumped `versionCode` to `9` and `versionName` to `1.6.2`.
12. **GitHub Releases Auto-Update Engine (v1.7.0)**:
    *   Added `updater/` package (`AppUpdateManager`, `GitHubReleaseModel`, `UpdateCheckResult`) checking `https://api.github.com/repos/viruchith/AndroidShredder/releases/latest` with `ShredderPreferences.isAutoUpdateCheckEnabled()`, manual refresh button in `SettingsScreen`, SemVer parser, and direct web browser release navigation.
    *   Omitted `REQUEST_INSTALL_PACKAGES` permission and `FileProvider` to maintain strict security posture and prevent Play Protect false positives.
    *   Expanded `ShredderUnitTest` to 28 passing unit tests (adding SemVer comparison tests).
    *   Bumped `versionCode` to `10` and `versionName` to `1.7.0`.
13. **Static Analysis Audit & Comprehensive Reliability Hardening (v1.8.0)**:
    *   Fixed 16 correctness, reliability, safety, and performance findings across the engine, service, SAF helper, volume monitor, settings, updater, and UI.
    *   Over-write failure deletion protection: files are never deleted on failed overwrite passes or sync errors.
    *   SAF directory safety: directory deletion is suppressed if cursor queries fail, load, or if remaining entries exist.
    *   Unknown size & stream handling: unknown SAF sizes (`-1L`) or non-seekable streams return *Unsupported by provider*.
    *   Main-thread offloading & IPC safety: target checking and background work moved to `Dispatchers.IO`; in-memory `StorageTargetRepository` prevents `TransactionTooLargeException`.
    *   ThreadLocal buffer pooling (1MB), multi-pass PRNG pass indexing for distinct entropy per pass, and dedicated random entropy pass for free-space wipes.
    *   Bound volume consent in Settings with automatic reset on volume changes/disconnection.
    *   Adaptive completion Toast and notification feedback for full success, partial failures, and complete failures.
    *   Bumped `versionCode` to `11` and `versionName` to `1.8.0`.

---

## 🔮 Future Work & TODOs

*   **[ ] Custom Overwrite Passes**: Allow advanced users to select custom overwrite schemes (e.g. DoD 5220.22-M 3-pass or custom pattern entries) via the Settings panel.
*   **[x] SD Card & USB OTG Partition Support**: Multi-volume discovery, SAF linking, direct/SAF shredding, Free Space Wipe, anytime reload, and hot-plug handling verified on Android 10, 11, and 17.
*   **[ ] Auto-Wipe Panic Trigger**: Add a configurable panic trigger (e.g., after X failed biometric attempts, trigger the Nuclear Option automatically).
