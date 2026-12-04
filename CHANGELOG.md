# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added
- **In-Place Shredding by Default & Opt-In Deletion Toggle**:
  - Added `KEY_DELETE_AFTER_SHRED` (default `false`) in `ShredderPreferences` and `deleteAfterShredFlow` / `setDeleteAfterShred()` in `ShredderEngine`, hydrated in both `MainActivity` and `ShredderService.onCreate()`.
  - Added a **Deletion Behavior** card (`Delete files & folders after shredding` Material 3 `Switch`) in `SettingsScreen`, disabled while a `FILE_SHRED` operation is active and showing dynamic Off/On explanatory copy.
  - Updated `MainActivity` Top App Bar subtitle to show the active mode (`Standard (3-pass) • In-place` vs `• Delete`) and updated the shred confirmation dialog dynamically (`Confirm In-Place Shredding` vs `Confirm Shred & Delete`), forwarding `EXTRA_DELETE_AFTER_SHRED` to `ShredderService`.
  - Added 4 JVM unit tests in `ShredderUnitTest` covering default preference state, in-place shredding preservation of files/directories, opt-in deletion, and non-deletion on read-only errors (22 total passing unit tests).

### Changed
- **Individual Shred Runs Preserve Files & Directories by Default**: Updated `ShredderEngine` (`recursiveShred`, `recursiveShredSaf`, `secureShred`, `secureShredSaf`) so individual `FileTarget` and `SafTarget` runs overwrite bytes `0..length-1` across all passes and flush (`sync()` / `force(true)`) without renaming, truncating to `0`, deleting files/directories, or deleting on error fallback unless `deleteAfterShred` is enabled. Full Disk / Nuclear Wipe and Free Space Wipe temporary chunk cleanup remain unaffected.

## [1.6] - 2026-12-04

### Added
- **External SD Card & USB OTG Discovery**: Added `StorageVolumeMonitor`, `StorageVolumeInfo`, `StorageTarget` (`FileTarget` and `SafTarget`), and `SafHelper` (backed by `androidx.documentfile:documentfile:1.1.0`) to detect and manage internal storage, external SD cards, and USB OTG drives across Android 7.0 through Android 17.
- **Volume Switcher & Anytime Reload**: Added `VolumeSwitcherBar` in `MainActivity` with volume free-space badges, persistent `ACTION_OPEN_DOCUMENT_TREE` external folder/drive linking, live hot-plug/unmount/remount monitoring (`StorageVolumeCallback` on API 30+ and media/USB broadcasts on API 24–29), and an anytime **Reload** button in the Top App Bar.
- **SAF & Multi-Volume Shredding / Free Space Wipe**: Extended `ShredderEngine` and `ShredderService` to securely shred SAF document trees (`secureShredSaf`) and run Free Space Wipe on both direct volumes (`wipeFreeSpaceSafely`) and SAF trees (`wipeFreeSpaceSafelySaf`), selectable via **Target Storage Volume** in `SettingsScreen`.
- **Multi-Volume Path Protection**: Updated `DestructiveOrchestrator` to validate and block destructive operations targeting any mounted external volume root or protected system/media subdirectory.
- **Unit Test Coverage**: Expanded `ShredderUnitTest` with tests for multi-volume `StorageTarget`, `FileBrowserModel`, `FileSelectionLogic`, `DestructiveOrchestrator`, and `ShredderEngine.isOutOfSpaceFailure`.

### Changed
- Upgraded Android Gradle Plugin to `9.5.3` and Gradle wrapper to `9.9.3`.
- Updated `AboutScreen` description to cover internal storage, external SD cards, and USB OTG drives.

### Fixed
- **SD Card Free Space Wipe `SyncFailedException`**: Fixed an issue where Free Space Wipe on FUSE/VFAT external SD cards failed at 99% with `SyncFailedException: sync failed` (`EIO`) upon dirty-page writeback exhaustion. Added per-buffer syncing near disk capacity, treated near-full sync errors as clean `ENOSPC` completion in `ShredderEngine.isOutOfSpaceFailure`, and guarded `secureDeleteTempFile` against `IOException` during truncate/sync cleanup.

## [1.5] - 2026-11-07

### Fixed
- **Android 10 (API 29) Device Lock Detection**: Resolved an issue where Android 10 devices and emulators continued prompting to set up a screen lock even after setting a PIN, pattern, or password. Switched to `KeyguardManager.isDeviceSecure` for credential detection on API 29 and below, where `BiometricManager.canAuthenticate(BIOMETRIC_STRONG | DEVICE_CREDENTIAL)` is unsupported and returns `BIOMETRIC_ERROR_UNSUPPORTED`.
- **Android 10 Biometric & PIN Authentication**: Fixed `BiometricPrompt` authentication on Android 10 and devices without biometric hardware by avoiding unsupported `CryptoObject` bindings with device credentials (supported only on API 30+) and using supported authenticator configurations (`BIOMETRIC_WEAK | DEVICE_CREDENTIAL`).
- **Android 10 (API 29) File System & Directory Access**: Fixed an issue where the file explorer displayed no directories or files on Android 10 even after granting storage permissions. Added `android:requestLegacyExternalStorage="true"` to `<application>` in `AndroidManifest.xml` to opt out of scoped storage isolation on Android 10 (where `MANAGE_EXTERNAL_STORAGE` is not available). Updated runtime permission requests and verification to ensure both `READ_EXTERNAL_STORAGE` and `WRITE_EXTERNAL_STORAGE` are requested and granted.
- **Automatic Security & Permission Re-check**: Added an `ON_RESUME` lifecycle observer in `MainActivity` to automatically re-evaluate screen lock status and storage permissions when returning from System Settings, removing the need to restart the app or manually tap "Retry Check".

## [1.4] - 2026-07-05

### Added
- GitHub Actions CI pipeline for automated lint, build validation, unit tests, and signed release builds.
- Thread-safe algorithm snapshots captured at session start.
- Bounded thread pool with capacity-limited `ArrayBlockingQueue` and `CallerRunsPolicy` to prevent OOM errors during bulk shredding.
- Expanded path protection in `DestructiveOrchestrator` for `/system`, `/vendor`, `/data`, `/proc`, `/dev`, `/sys`, and top-level media folders.
- O(1) file selection performance using `HashSet`-backed containment checks.
- Explicit `PendingIntent` targets with `FLAG_IMMUTABLE` across all foreground service notifications.

### Fixed
- Critical integer overflow in pattern-based overwrite passes for files larger than 2 GB.
- Progress calculation overflow using `Double` arithmetic on large datasets.
- Stale file reference validation in service-layer deserialization.

## [1.3] - 2026-07-05

### Added
- Free Space Wipe standalone session mode with cancellation and progress reporting.
- Configurable overwrite algorithms: Fast (1-pass), Standard (3-pass), DoD 5220.22-M (7-pass), Bruce Schneier (7-pass), and Peter Gutmann (35-pass).
- Dedicated Settings screen with algorithm selection and safety warnings.
- State-preserving navigation with `AppScreen` enum.
- Operational keep-awake with `FLAG_KEEP_SCREEN_ON` and foreground service `PARTIAL_WAKE_LOCK`.
- Contextual back-button interception.

## [1.2] - 2026-07-04

### Added
- App lock security gating with device lock and biometric authentication barriers.

## [1.1] - 2026-07-04

### Added
- Adaptive launcher icons, settings management, and UI polish.

## [1.0] - 2026-07-04

### Added
- Initial release of Shredder featuring secure file deletion, recursive directory shredding, real-time log console, and Nuclear Option device wipe.
