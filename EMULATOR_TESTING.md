# Emulator Testing Profiles & Verification Guide

This document records the Android Virtual Device (AVD) profiles, host/SDK prerequisites, OS-specific quirks, test procedures, and cleanup steps used to verify **Shredder** across **Android 10 (API 29)**, **Android 11 (API 30)**, and **Android 17 (API 37)**.

---

## 1. Host & Build Requirements

| Component | Requirement / Version Used |
| :--- | :--- |
| **Build System** | Gradle `9.9.3`, Android Gradle Plugin `9.5.3` |
| **Language / Toolchain** | Kotlin `2.2.10`, Java `11` source/target compatibility |
| **Android SDK Targets** | `compileSdk = 36.1`, `targetSdk = 36`, `minSdk = 24` |
| **Host Architecture** | macOS Apple Silicon (`arm64-v8a` emulator images) |
| **Emulator Engine** | Android Emulator `36.6.11.0+` (`~/Library/Android/sdk/emulator/emulator`) |
| **Debug APK Path** | `app/build/outputs/apk/debug/app-debug.apk` (built via `./gradlew :app:assembleDebug`) |

---

## 2. AVD Profiles Matrix

All three test profiles share a consistent Medium Phone hardware baseline (`1080×2400`, `420 dpi`, `arm64-v8a`, `2048 MB` RAM, `228 MB` VM heap, `10 GB` `/data` partition, `2 GB` AVD `sdcard` config, Google Play Store enabled) with a configured device lock PIN (`1234`).

| AVD Name | AVD Directory | Target / API Level | System Image | Page Size / Notes |
| :--- | :--- | :--- | :--- | :--- |
| `Medium_Phone_A10` | `~/.android/avd/Medium_Phone_A10.avd` | `android-29` (**Android 10**, API 29) | `system-images/android-29/google_apis_playstore/arm64-v8a/` | Legacy external storage opt-in (`requestLegacyExternalStorage="true"`); external folders tested via SAF |
| `Medium_Phone_A11` | `~/.android/avd/Medium_Phone.avd` | `android-30` (**Android 11**, API 30) | `system-images/android-30/google_apis_playstore/arm64-v8a/` | Introduces `MANAGE_EXTERNAL_STORAGE` & `StorageVolumeCallback`; supports `sm set-virtual-disk` |
| `Medium_Phone_A17` | `~/.android/avd/Medium_Phone_A17.avd` | `android-37.2` (**Android 17**, API 37) | `system-images/android-37.2/google_apis_playstore_ps16k/arm64-v8a/` | 16 KB memory page-size image (`page_size_16kb`); requires `POST_NOTIFICATIONS` + `MANAGE_EXTERNAL_STORAGE`; supports `sm set-virtual-disk` |

---

## 3. Per-API OS Requirements & Observed Quirks

### Android 10 (API 29 — `Medium_Phone_A10`)
- **Device Lock & Auth**:
  - Uses `KeyguardManager.isDeviceSecure` for lock detection (`BiometricManager.canAuthenticate(BIOMETRIC_STRONG | DEVICE_CREDENTIAL)` is unsupported on API 29).
  - Prompts via `ConfirmLockPassword` (`BIOMETRIC_WEAK | DEVICE_CREDENTIAL`, without `CryptoObject`).
  - **Keyguard Timing Quirk**: Launching `MainActivity` while the lockscreen keyguard is still `showing=true` causes `E/BiometricPromptCompat: Unable to start authentication. Called after onSaveInstanceState()`. Always wake & unlock the emulator keyguard *before* starting `MainActivity` (or `am force-stop` and relaunch after unlocking).
- **Storage Permissions**:
  - `MANAGE_EXTERNAL_STORAGE` does not exist; grant both `READ_EXTERNAL_STORAGE` and `WRITE_EXTERNAL_STORAGE`:
    ```bash
    adb shell pm grant com.viruchith.shredder android.permission.READ_EXTERNAL_STORAGE
    adb shell pm grant com.viruchith.shredder android.permission.WRITE_EXTERNAL_STORAGE
    ```
  - Relies on `android:requestLegacyExternalStorage="true"` in `AndroidManifest.xml` for direct `File.listFiles()` on primary storage.
- **External SD Card / USB Simulation**:
  - On API 29 QEMU, `sm set-virtual-disk` and `-sdcard` virtual disks fail to mount in `vold` (`Invalid argument` on `public:7,1`).
  - Test external storage flows via **Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`)** using the **Add USB / Folder** button (e.g., linking `/sdcard/Download/SafTestFolder`).

### Android 11 (API 30 — `Medium_Phone_A11`)
- **Device Lock & Auth**:
  - Uses `BiometricManager` + `BiometricPrompt` with PIN `1234`.
- **Storage Permissions**:
  - Grant All Files Access (`MANAGE_EXTERNAL_STORAGE`) via `appops` (or via the in-app System Settings prompt):
    ```bash
    adb shell appops set com.viruchith.shredder MANAGE_EXTERNAL_STORAGE allow
    ```
- **Virtual SD Card & Hot-Plug**:
  - Supports `sm set-virtual-disk true` and `sm partition <disk> public`, producing a ~`510.3 MB` VFAT `Virtual SD card` mounted under `/storage/<UUID>` (e.g., `/storage/32EC-10F9`).
  - Supports live `sm unmount <volumeId>` / `sm mount <volumeId>` to test `StorageVolumeCallback` hot-plug and unmount UI recovery banners.
- **FUSE/VFAT Free Space Wipe Behavior**:
  - Verified full partition Free Space Wipe (`wipeFreeSpaceSafely`) to `100%` (`Status: Completed`). Because VFAT/FUSE can buffer dirty writes past physical disk capacity and throw `SyncFailedException` / `EIO` during `fd.sync()`, `ShredderEngine` flushes per 1 MB buffer near exhaustion and treats near-full sync failures as clean `ENOSPC` completion.

### Android 17 (API 37 — `Medium_Phone_A17`)
- **Device Lock & Auth**:
  - Triggers `Window{... u0 BiometricPrompt}` when launching `MainActivity` after device unlock.
  - Note: `adb emu finger touch 1` does not dismiss `BiometricPrompt` unless a fingerprint is enrolled; enter the device PIN (`1234`) + `KEYCODE_ENTER` (`66`).
- **Storage & Notification Permissions**:
  - Grant both `MANAGE_EXTERNAL_STORAGE` and `POST_NOTIFICATIONS` (required for foreground service progress notifications on Android 13+):
    ```bash
    adb shell appops set com.viruchith.shredder MANAGE_EXTERNAL_STORAGE allow
    adb shell pm grant com.viruchith.shredder android.permission.POST_NOTIFICATIONS
    ```
- **Post-Boot Storage Readiness Quirk**:
  - Immediately after `sys.boot_completed=1`, `/sdcard/Download` can briefly return `No such file or directory` while FUSE media storage finishes initializing. Wait 1–2 seconds (or verify `ls /sdcard/`) before seeding test directories.
- **16 KB Page Size & Virtual SD Card**:
  - Uses `google_apis_playstore_ps16k` image; validates compatibility with 16 KB memory page-size environments.
  - Supports `sm set-virtual-disk true` and `sm partition <disk> public` (e.g., `/storage/83CB-110B`).

---

## 4. Standard Emulator Setup & Launch Commands

### 4.1 Boot Headless & Wait for Readiness
```bash
# Replace <AVD_NAME> with Medium_Phone_A10, Medium_Phone_A11, or Medium_Phone_A17
~/Library/Android/sdk/emulator/emulator -avd <AVD_NAME> -no-window -no-audio -no-boot-anim &

adb wait-for-device
for i in $(seq 1 90); do
  if [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; then
    echo "Booted API $(adb shell getprop ro.build.version.sdk | tr -d '\r')"
    break
  fi
  sleep 2
done
```
*(Add `-no-snapshot-load` when a clean cold boot is needed.)*

### 4.2 Wake, Unlock Keyguard, Install & Launch
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Wake and unlock device lockscreen (PIN: 1234)
adb shell input keyevent 224
sleep 0.5
adb shell input swipe 540 1800 540 500 300
sleep 1
adb shell input text 1234
adb shell input keyevent 66
sleep 1

# Launch Shredder
adb shell am start -n com.viruchith.shredder/.MainActivity
```

### 4.3 Handle In-App Credential Prompt (`FLAG_SECURE` Safe)
**Guardrail**: Never capture screenshots or UI XML (`uiautomator` / `ui_state`) while `ConfirmLockPassword` or `BiometricPrompt` is focused (`FLAG_SECURE` blocks or fails inspection). Check the focused window first:
```bash
adb shell "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'"
```
If `ConfirmLockPassword` (API 29) or `BiometricPrompt` (API 30/37) is focused, submit the PIN:
```bash
adb shell input text 1234
adb shell input keyevent 66
```

---

## 5. Virtual SD Card Setup (API 30 & API 37)

```bash
# 1. Create and partition a ~510 MB public virtual SD card
adb shell sm set-virtual-disk true
sleep 2
DISK_ID=$(adb shell sm list-disks | tr -d '\r' | head -n 1)
adb shell sm partition "$DISK_ID" public
sleep 3

# 2. Verify mounted volume ID and UUID path
adb shell sm list-volumes all
adb shell ls -la /storage
```

### Hot-Unplug / Remount Verification (API 30+)
```bash
# Unmount while Shredder is open -> UI displays "<Volume> Unavailable" (State: unmounted)
adb shell sm unmount <VOLUME_ID>   # e.g. public:7,225
sleep 2

# Remount -> StorageVolumeCallback triggers live reload in Shredder
adb shell sm mount <VOLUME_ID>
sleep 3
```

---

## 6. Verified End-to-End Test Matrix

| Test Flow | Android 10 (`A10`) | Android 11 (`A11`) | Android 17 (`A17`) | Expected Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **Security Gate & PIN Unlock** | `ConfirmLockPassword` (`1234`) | `BiometricPrompt` (`1234`) | `BiometricPrompt` (`1234`) | App unlocks and retains `MainActivity` focus |
| **Primary Storage Browse & Anytime Reload** | `DIRECT_FILE` (`/sdcard/...`) | `DIRECT_FILE` (`/sdcard/...`) | `DIRECT_FILE` (`/sdcard/...`) | Newly pushed files via `adb` appear immediately after tapping **Reload** |
| **External Volume / SAF Linking** | `SAF_TREE` via **Add USB / Folder** (`SafTestFolder`) | Auto-detected `Virtual SD card` (`DIRECT_FILE`) | Auto-detected `Virtual SD card` (`DIRECT_FILE`) | Volume chip appears in `VolumeSwitcherBar` with live free capacity |
| **In-Place Shredding (Default)** | Verified on `/sdcard/Download/inplace_dir` (22 B) | Covered by unit tests + direct engine | Verified on `/sdcard/Download/inplace_a17` (19 B) | TopAppBar shows `• In-place`; dialog `Confirm In-Place Shredding`; `Progress: 100%`; file name, byte length, and folder preserved with overwritten random bytes (`od -tx1`) |
| **Opt-In Shred & Delete (Settings Toggle)** | Verified (`inplace_dir` deleted) | Verified on `Virtual SD card` (`secret.bin`, 64 KB) | Verified on `Virtual SD card` (`secret_a17.bin`, 64 KB) | Toggling **Delete files & folders after shredding** ON updates TopAppBar to `• Delete`, dialog to `Confirm Shred & Delete`, and removes files/folders from disk |
| **Free Space Wipe Only** | Verified SAF wipe (`wipeFreeSpaceSafelySaf`, cancel at 37%, clean `.shredder_wipe_*` removal) | Verified full `Virtual SD card` wipe (`510.3 MB` -> `Status: Completed` at `100%`) | Verified via shared `DIRECT_FILE` engine | Progress reaches `100%` (or cancels cleanly) with zero leftover temporary wipe chunks |
| **Hot-Unplug / Remount Recovery** | N/A (SAF folder unlink/re-grant) | Verified (`sm unmount` -> `sm mount`) | Supported via `StorageVolumeCallback` | Unmount shows unavailable banner with **Reload** + **Link via SAF Picker**; remount auto-reloads |

---

## 7. Post-Test Cleanup Checklist

Always leave devices and host environment clean after a test run:

1. **Remove seeded test files** on primary storage and virtual SD cards:
   ```bash
   adb shell "rm -rf /sdcard/Download/inplace_dir /sdcard/Download/inplace_a17 /sdcard/Download/SafTestFolder"
   ```
2. **Reset app preferences** (if deletion toggle was turned ON during testing):
   - Toggle **Delete files & folders after shredding** back OFF in Settings, or clear app data (`adb shell pm clear com.viruchith.shredder`).
3. **Teardown virtual SD card** (API 30 / 37):
   ```bash
   adb shell "sm unmount <VOLUME_ID> 2>/dev/null || true; sm set-virtual-disk false"
   ```
4. **Shut down running emulators** and verify none remain attached:
   ```bash
   adb emu kill || true
   adb devices
   ```
