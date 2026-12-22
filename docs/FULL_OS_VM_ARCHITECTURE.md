# ShadowCore Full-OS Virtualization Architecture

ShadowCore targets **VirtualMaster / VMOS-style full-OS Android virtualization** — booting separate Android guest environments (9, 11, 13, 15) from guest rootfs/system images alongside a clean, honest manager app.

## Current Reality vs. External Artifacts Needed

Everything in the **Android manager app** (Room profiles + migrations, WorkManager ROM download/import, POSIX/GNU `tar.gz` extraction, `build.prop` / rootfs validator, AVF `vm_config.json` generator, snapshots, clone/export/import, boot console, Shizuku integration, theme system, and unit tests) lives directly in this repo.

To actually **execute a full guest Android OS** (9 / 11 / 13 / 15) at runtime, two heavy external artifacts are required (not bundled in git because of size, RAM/CPU build cost, and licensing):

1. **Guest Runtime Binary** (choose one backend):
   - **Option A — Userspace Full-Stack Container (`init` + `Zygote` + `SurfaceFlinger` + virtual Binder):**
     - Reference projects: `Hexadecinull/VineOS` (**GPL-3.0**) or `twoyi/twoyi` (**MPL-2.0**).
     - Note license obligation before copying/linking GPL-3.0 code into ShadowCore (Apache 2.0).
     - Requires NDK + CMake cross-compilation for `arm64-v8a` (plus optional QEMU user-mode `libqemu_arm.so` for 32-bit guest apps).
   - **Option B — Hardware VM via AVF (`crosvm` / `/apex/com.android.virt/bin/vm`):**
     - Works on AVF-capable ARM64 devices (Android 14–16), such as Nothing Phone 3 (API 36).
     - Requires `android.permission.MANAGE_VIRTUAL_MACHINE` (granted via `adb shell pm grant com.shadowcore.app.debug android.permission.MANAGE_VIRTUAL_MACHINE` for dev/testing, or invoked via Shizuku/root).
     - Note: Some OEM hypervisors restrict non-protected custom VMs.
   - **Option C — Full Emulation (`QEMU`):**
     - Cross-compile `qemu-system-aarch64` or integrate `Vectras-VM`-style `arm64-v8a` binaries (slow without KVM/hypervisor).

2. **Guest Android OS Images (`filesDir/images/<version>/`):**
   - **Container Rootfs format:** extracted `tar.gz` containing `init`, `system/build.prop`, `system/bin/app_process*`, `system/framework/`, `vendor/` (optional).
   - **AVF / QEMU Disk Image format:** `system.img`, `rootfs.img`, or `rootfs.qcow2` (plus optional `kernel` / `initrd`).
   - Can be imported directly in the app via **System Images → Import Local ROM**.

## Machine Requirements for Heavy Native/ROM Builds

Do **not** start full native/ROM builds unless the host has:
- **RAM:** 16+ GB free (32 GB+ recommended for AOSP/LineageOS ROM extraction/builds)
- **Disk:** 60–250 GB free (Android ROM builds exceed 200 GB)
- **Linux / WSL2** for rootfs loop-mounting (`mount`, `mksquashfs`, `e2fsprogs`, `simg2img`)
