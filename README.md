# ShadowCore

**Full-OS Android Virtualization Manager (Kotlin / Jetpack Compose / Material 3)**

ShadowCore is an Android manager application designed for **VirtualMaster / VMOS-style full-OS guest environments** (Android 9, 11, 13, and 15). It provides profile management, guest ROM import/download & verification, AVF config generation, snapshots, cloning, Shizuku activation, live boot/runtime console logging, and hardware readiness diagnostics.

> **Honest Status Notice:** ShadowCore's **Android manager app is functional and tested**, while **real full-OS guest execution** requires external heavy native artifacts (a guest runtime such as a userspace `init`/`Zygote`/`SurfaceFlinger`/virtual-Binder engine, `crosvm`/AVF with `MANAGE_VIRTUAL_MACHINE`, or `QEMU`) plus guest Android rootfs/disk images. Without those artifacts linked, ShadowCore runs transparently in **Preview / Sandbox Mode**. See [docs/FULL_OS_VM_ARCHITECTURE.md](docs/FULL_OS_VM_ARCHITECTURE.md) for details.

## What Works Today

- **VE Profile Management (Room + `MIGRATION_1_2`):** Create, edit, clone, delete, search, export/import JSON profiles (`ProfileSerializer`), cold-start reconciliation of orphaned running rows, and discrete RAM/storage presets with host hardware warnings.
- **Snapshots & Maintenance:** Create, restore, and delete local VE overlay snapshots (`filesDir/snapshots/`), real disk usage calculation, and cache/state repair (`repairContainer()`).
- **Guest OS Image Pipeline (`ImageManager` + `WorkManager`):**
  - Background HTTPS downloads via `ImageDownloadWorker` (with redirects, HTTP `Range` resume, cancellation, and strict SHA-256 verification).
  - Full POSIX `ustar` prefix & GNU `@LongLink` `tar.gz` extraction with executable permissions and path-traversal/symlink escape protection.
  - **Import Local ROM** flow for `.tar.gz`/`.tgz` rootfs archives and `.img`/`.qcow2` disk images, validated with `RootfsValidator` (`build.prop`, `init`, `app_process`, `system/framework`).
- **Full-OS Runtime Diagnostics & AVF Config Generation:**
  - `RuntimeCapabilityProbe` inspects device ABIs, `VirtualMachineManager`, `/apex/com.android.virt/bin/vm`, `MANAGE_VIRTUAL_MACHINE`, `/dev/kvm`, `/dev/gunyah`, `/dev/gzvm`, `/dev/binder`, bundled native runtimes, and installed guest ROMs.
  - `AvfVmConfigBuilder` emits real `vm_config.json` files honoring `allocatedRamMb`, `isNetworkIsolated`, and `hasRootAccess`, previewable from VE Details.
- **Shizuku Activation Wizard:** Uses the direct `rikka.shizuku.Shizuku` SDK (no reflection) with live binder/permission listeners, `ON_RESUME` auto-refresh, USB-ADB/root support, and direct intents to Developer Options and Shizuku.
- **Container Launcher & Runtime Console:** Theme-aware Material 3 launcher with live boot/runtime log console, APK picker (`OpenDocument`), APK validation & persistence with real extracted icons, search, long-press options, and foreground `VmService` (`ACTION_STOP_ALL`).
- **Zero ads, zero tracking.** Optional Play Billing supporter screen exists in Settings; no core feature is paywalled.

## What Still Requires External Native Builds / Images

- **Native Guest VM Runtime:** Building/bundling a userspace full-OS engine (e.g., `VineOS` [GPL-3.0], `twoyi` [MPL-2.0]), `QEMU` (`libqemu-system-aarch64.so`), or running AVF `crosvm` via granted `MANAGE_VIRTUAL_MACHINE` / Shizuku.
- **Guest Android OS Images (9/11/13/15):** Not yet published to GitHub Releases; supply your own rootfs/disk images via **Guest OS Images → Import Local ROM**.
- **On-device verification** of guest boot, graphics compositing (`SurfaceView`/`TextureView`), virtual Binder IPC, and guest-side root injection.

## Tech Stack

- Kotlin 2.2, Jetpack Compose + Material 3 (Dynamic Color + Light/Dark/Auto)
- Hilt DI, Room (`exportSchema = true`, `MIGRATION_1_2`), DataStore Preferences
- Coroutines + Flow, WorkManager, Shizuku API `13.1.5`
- JUnit 4 + `kotlinx-coroutines-test`

## Build & Test

```bash
# Requires JDK 17+ and Android SDK 35
./gradlew testDebugUnitTest assembleDebug
```

## License

Licensed under the [Apache License, Version 2.0](LICENSE).
