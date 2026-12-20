# Shredder — Secure File Shredder & Free Space Wiper for Android

[![Version](https://img.shields.io/badge/Version-1.7.0-blue.svg)](https://github.com/viruchith/AndroidShredder/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%E2%80%9317%20(API%2024%E2%80%9337)-green.svg)](https://developer.android.com)
[![Kotlin & Jetpack Compose](https://img.shields.io/badge/Built%20with-Kotlin%20%26%20Jetpack%20Compose-blueviolet.svg)](https://developer.android.com/jetpack/compose)

**Shredder** is an open-source **Android secure file shredder, free space wiper, and emergency device wipe tool** built with Kotlin and Jetpack Compose. It permanently destroys sensitive file contents across **internal storage, external SD cards, and USB OTG drives** using industry-standard multi-pass overwrite algorithms (1-pass Random, 3-pass Standard, DoD 5220.22-M, Schneier, and Gutmann 35-pass), while protecting against unauthorized access with mandatory biometric/PIN gating and system-path safeguards.

---

## Key Features

- **Internal Storage, SD Card & USB OTG Support**: Automatically discovers mounted internal storage, external SD cards, and USB OTG drives with live hot-plug/unmount updates. Works via direct file I/O on Android 11+ (`MANAGE_EXTERNAL_STORAGE`) and Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) across **Android 7.0 through Android 17**.
- **In-Place Shredding by Default (Opt-In Deletion)**: Individual file and folder runs overwrite data in place across all passes and flush via `fsync` while keeping filenames, byte sizes, and directory structure intact. Enable **Delete files & folders after shredding** in Settings to rename, truncate to `0` bytes, and permanently unlink targets.
- **Free Space Wiper**: Fills unallocated storage on Internal Storage, SD cards, USB OTG drives, or SAF-linked folders with temporary wipe chunks until disk exhaustion (`ENOSPC`), featuring fast PRNG entropy (`Xorshift64*`), 64 MB hardware sync intervals, and thermal micro-yielding to prevent USB OTG pendrive overheating and reduce forensic recovery of deleted files.
- **GitHub Releases Auto-Update**: Built-in update engine checking `https://api.github.com/repos/viruchith/AndroidShredder/releases/latest` with persisted auto-check toggle, manual refresh button, SemVer comparison, and direct release browser navigation (omitting `REQUEST_INSTALL_PACKAGES` to maintain strict security posture and prevent Play Protect flags).
- **Anytime Browser Reload**: Refresh the active storage volume and directory tree from the Top App Bar at any time while preserving valid selections.
- **Hardened Security Posture**: Blocks app access entirely on devices without a configured screen lock, protects OS paths and attached volume roots via `DestructiveOrchestrator` (with optional override for primary top-level media folders), and isolates a dual-confirmed **Nuclear Option** (factory reset) inside Settings.
- **Reliable Background Execution**: Runs in an Android Foreground Service with `PARTIAL_WAKE_LOCK`, in-app `FLAG_KEEP_SCREEN_ON`, circular symlink/document-ID recursion guards, and a collapsible UI console that never leaks file paths to `logcat`.

---

## Supported Overwrite Algorithms

| Algorithm | Passes | Overwrite Sequence | Recommended Use |
| :--- | :---: | :--- | :--- |
| **Fast** | 1 | `Random` | SSDs, eMMC/UFS flash storage, quick erasure |
| **Standard** *(Default)* | 3 | `Random` → `0xAA`/`0x55` → `Random` | Balanced general-purpose sanitization |
| **DoD 5220.22-M** | 7 | `0x00` → `0xFF` → `Random` → `0x96` → `0x00` → `0xFF` → `Random` | US Department of Defense compliance |
| **Schneier** | 7 | `0x00` → `0xFF` → 5 × `Random` | High-security multi-pass randomization |
| **Gutmann** | 35 | 4 × `Random` → 27 pattern passes → 4 × `Random` | Legacy magnetic media *(slow on large files)* |

The active algorithm and deletion mode (`In-place` or `Delete`) persist via `SharedPreferences` (`ShredderPreferences`) and appear live in the Top App Bar subtitle alongside pass-by-pass progress (`Pass X of Y`).

---

## Security Architecture & Flash Storage Limits

### Threat Mitigations
- **Unauthorized Physical Access**: App launch requires biometric or device PIN/pattern/password authentication. Devices without a screen lock are blocked until lock-screen security is enabled.
- **Forensic File Recovery**: Multi-pass random and bit-pattern overwrites with explicit `fsync` flushing destroy original file contents before unlinking.
- **Metadata Leakage**: When deletion is enabled in Settings, files are renamed to random strings and truncated to `0` bytes prior to removal. System `logcat` never receives file paths.
- **Accidental Destruction**: `DestructiveOrchestrator` unconditionally blocks OS directories and storage volume roots (internal, SD card, USB OTG), and warns on primary top-level media folders and `/Android` subtrees with an optional per-dialog or Settings override (**Override high-risk path protection**). User folders on external SD cards and USB OTG drives (such as external `Download` folders) remain directly shreddable.
- **Coerced Compromise (Nuclear Option)**: Triggering a full factory reset (`DevicePolicyManager.wipeData(0)`) is isolated in **Settings → Danger Zone**, requires typing **`NUCLEAR WIPE`**, and requires fresh biometric/credential confirmation.

### Modern Flash Storage (eMMC / UFS / SSD) Considerations
Because flash controllers use **Flash Translation Layers (FTL)**, **wear leveling**, and **over-provisioning**, overwriting an individual file does not guarantee physical erasure of previously mapped NAND cells:
1. Run **Free Space Wipe** in Settings after shredding sensitive files to force FTL garbage collection across unallocated blocks.
2. On devices using File-Based Encryption (FBE), execute the **Nuclear Option (Factory Reset)** for instant cryptographic erasure of hardware encryption keys.

---

## Setup & Usage

1. **Secure Your Device**: Configure a PIN, pattern, password, or biometric lock in Android System Settings.
2. **Grant Permissions**: Allow **All Files Access** on Android 11+, or runtime storage permissions on Android 10 and below.
3. **Select Storage & Files**:
   - Switch between Internal Storage, mounted SD cards, and USB OTG drives in the **Volume Switcher Bar**, or tap **Add USB / Folder** to link an external directory via Android's document picker.
   - Check the files/folders to sanitize, tap the **Trash** icon, verify the mode (**Confirm In-Place Shredding** or **Confirm Shred & Delete**), and confirm.
4. **Customize Settings** *(Gear icon)*:
   - Choose an overwrite algorithm, toggle **Delete files & folders after shredding** (`Off` by default), and optionally enable **Override high-risk path protection** (`Off` by default).
   - Run **Free Space Wipe** against any selected direct volume or SAF-linked folder (writes only inside app-scoped `free_space_wipe/<sessionId>/` or `.shredder_wipe_<sessionId>`, supports mid-run cancellation, and never invokes factory reset).
   - Optionally activate Device Admin inside **Danger Zone** to enable the Nuclear Option.

---

## Android Permissions

| Permission | Applies To | Purpose |
| :--- | :--- | :--- |
| `MANAGE_EXTERNAL_STORAGE` | Android 11+ (API 30+) | Browse and shred files across shared internal and mounted external storage |
| `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` | Android 7.0–10 (API 24–29) | Legacy file browsing and overwriting on pre-scoped storage |
| `POST_NOTIFICATIONS` | Android 13+ (API 33+) | Display live foreground progress and cancellation notifications |
| `WAKE_LOCK` | All versions | Hold `PARTIAL_WAKE_LOCK` during long-running shred and wipe jobs |
| `DevicePolicyManager` (Device Admin) | Optional (Nuclear Option) | Execute `wipeData(0)` for emergency factory reset |

---

## Build & Documentation

- **Requirements**: Android Studio / Gradle `9.9.3`, AGP `9.5.3`, Kotlin `2.2.10`, `minSdk 24`, `targetSdk 36` (`compileSdk 36.1`), Jetpack Compose.
- **Build & Test**:
  ```bash
  ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  ```
- **Project Documentation**:
  - [CHANGELOG.md](CHANGELOG.md) — Full version history and release notes (`v1.0` – `v1.7.0`)
  - [CURRENT_STATE.md](CURRENT_STATE.md) — Architecture, module responsibilities, and security assumptions
  - [EMULATOR_TESTING.md](EMULATOR_TESTING.md) — AVD profiles, API 29/30/37 quirks, virtual SD card setup, and E2E test checklists
  - [LICENSE](LICENSE) — MIT License

> **Disclaimer:** File overwriting, deletion, and factory reset actions performed by Shredder are **irreversible**. Always verify selected targets before confirming.
