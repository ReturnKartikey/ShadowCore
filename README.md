# ShadowCore

**Full-OS Android Virtualization Manager (Kotlin / Jetpack Compose / Material 3)**

ShadowCore is an Android manager application designed for **VirtualMaster / VMOS-style full-OS guest environments** (Android 9, 11, 13, and 15). It provides profile management, guest ROM import/download & verification, a typed Shizuku → AVF runner (`AvfVmEngine`), live interactive VM console, pre-flight readiness checks, snapshots, cloning, and hardware diagnostics.

> **Honest Status Notice:** ShadowCore's **Android manager app and Shizuku → AVF runner are built, linted, and tested**, while **real full-OS Android guest execution** still requires either hardware verification on an AVF-capable device with `MANAGE_VIRTUAL_MACHINE` + a guest disk image, or bundling an external native runtime (`VineOS` [GPL-3.0], `twoyi` [MPL-2.0], `QEMU`). Without a real backend active, ShadowCore runs transparently in **Preview / Sandbox Mode**. See [docs/FULL_OS_VM_ARCHITECTURE.md](docs/FULL_OS_VM_ARCHITECTURE.md) for details.

## What Works Today

- **Typed Shizuku → AVF Runner (`AvfVmEngine` + AIDL `UserService`):**
  - Binds `AvfShellUserService` via Shizuku 13.1.5 `bindUserService` (strict `ProcessBuilder` argument arrays, no shell string concatenation, path/package validation).
  - Probes `/apex/com.android.virt/bin/vm`, `kvm`/`gunyah`/`gzvm`, `SELinux`, `vm list`, and `vm capability` live from Settings (**Probe AVF** & **Grant VM Perm**).
  - Streams live `[vm:out]` / `[vm:err]` output into the **Runtime Console**, supports **interactive stdin commands**, tracks active VM IDs, and provides a **Stop All** recovery action.
  - `AdaptiveContainerEngine` switches dynamically at runtime (`BlackBox` → `AVF+Shizuku` → `Stub`) and routes `stop()`/`sendConsoleInput()` to the engine owning each container.
- **AVF Pre-flight Checklist (`AvfPreflightChecker`):** Live pass/warn/fail card on VE Details checking AVF binary, Shizuku/`MANAGE_VIRTUAL_MACHINE` permission, disk image format (flags Android sparse images), `vm_config.json`, host RAM headroom, and free storage.
- **VE Profile Management (Room + `MIGRATION_1_2`):** Create, edit, clone, delete, search, export/import JSON profiles (`ProfileSerializer`), cold-start reconciliation of orphaned running rows, and discrete RAM/storage presets with host hardware warnings.
- **Snapshots & Maintenance:** Create, restore, and delete local VE overlay snapshots (`filesDir/snapshots/`), real disk usage calculation, and cache/state repair (`repairContainer()`).
- **Guest OS Image Pipeline (`ImageManager` + `WorkManager`):**
  - Background HTTPS downloads via `ImageDownloadWorker` (with redirects, HTTP `Range` resume, cancellation, and strict SHA-256 verification).
  - Full POSIX `ustar` prefix & GNU `@LongLink` `tar.gz` extraction with executable permissions and path-traversal/symlink escape protection.
  - **Magic-Byte Format Detection (`DiskImageFormatDetector`):** Detects `ext4` (`0xEF53`), `qcow2` (`QFI\xfb`), Android sparse (`0xED26FF3A`), and `gzip` (`0x1F8B`) from binary headers.
  - **Import Local ROM** supporting `.tar.gz`/`.tgz`, `.img.gz`/`.qcow2.gz`, and `.img`/`.qcow2` with optional SHA-256 verification and `RootfsValidator` inspection.
- **Container Launcher & Runtime Console:** Theme-aware Material 3 launcher with live boot/runtime console + stdin bar, APK picker (`OpenDocument`), APK validation & persistence with real extracted icons, search, long-press options, and foreground `VmService` (`ACTION_STOP_ALL`).
- **Zero ads, zero tracking.** Optional Play Billing supporter screen exists in Settings; no core feature is paywalled.

## What Still Requires Hardware Testing / External Artifacts

- **On-device AVF verification** on Nothing Phone 3 (API 36) with Shizuku active to check OEM hypervisor policy for custom unprotected VMs and test a tiny guest disk image.
- **Full Android 9/11/13/15 guest runtimes & ROM images:** Not bundled in git due to build cost, size, and licensing (see [docs/FULL_OS_VM_ARCHITECTURE.md](docs/FULL_OS_VM_ARCHITECTURE.md)).

## Tech Stack

- Kotlin 2.2, Jetpack Compose + Material 3 (Dynamic Color + Light/Dark/Auto)
- Hilt DI, Room (`exportSchema = true`, `MIGRATION_1_2`), DataStore Preferences
- Coroutines + Flow, WorkManager, Shizuku API `13.1.5` + AIDL `UserService`
- JUnit 4, `org.json`, `kotlinx-coroutines-test`, Android Lint (CI)

## Build, Lint & Test

```bash
# Requires JDK 17+ and Android SDK 35
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Current status: **30/30 unit tests passing** across 12 suites, **`lintDebug` 0 errors**, **`assembleDebug` clean (0 Kotlin warnings)**.

## License

Licensed under the [Apache License, Version 2.0](LICENSE).
