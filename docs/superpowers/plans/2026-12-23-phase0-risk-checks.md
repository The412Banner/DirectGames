# Phase 0: Risk Checks Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Prove or disprove the three things the whole design rests on, with small programs, before building the real parts.

**Architecture:** A Rust workspace (`native/`) with one crate per part. `dgprobe` loads a graphics driver in a plain process. A trimmed Wine runs with only the helper set. `dgpush` (plain process) sends hardware buffers over `dglink` to a tiny test app that shows them on an Android display layer.

**Tech Stack:** Rust 1.99 (aarch64-linux-android), ash, NDK r29, Kotlin for the test app, GitHub Actions for the APK.

**Spec:** docs/superpowers/specs/2026-12-23-directgames-design.md

## Global Constraints

- New code only; nothing copied from Bannerlator. DisplayX: ideas only.
- Package `com.directgames`, minSdk 30, targetSdk 28 behaviour for running programs, arm64 only, public Android test key.
- No X11, no Wayland, no PRoot, no Khronos loader.
- A buffer is never reused while it is still shown.
- APKs are staged in Download and installed only after the owner says yes. Memory is saved before every launch.
- Commits as The412Banner, no AI trailer.

## Review Focus

1. Driver file missing or for another chip: a clear message and exit code 2, no crash.
2. The other side of the link closes mid-frame: both sides end cleanly, no hang.
3. A message that is short, too long or of an unknown kind: rejected, connection closed.
4. The app loses its surface (screen off, app switched) while buffers arrive: buffers are given back, nothing blocks.
5. Wine started twice at once in the same Windows folder: the second joins the first, no damage.

---

### Task 1: Driver in a plain process

**Files:** Create `native/Cargo.toml`, `native/dgdriver/src/lib.rs`, `native/dgprobe/src/main.rs`

**Interfaces — produces:**
- `dgdriver::open(source: &Source) -> Result<Driver, OpenError>`; `enum Source { Phone, File(PathBuf) }`
- `Driver { gipa: vk::PFN_vkGetInstanceProcAddr, how: String }`

- [ ] Test `missing_file_is_an_error`: `open(&Source::File("/nope.so".into()))` returns `Err(OpenError::NotFound(_))`.
- [ ] Implement `open`. `Phone` = `/system/lib64/libvulkan.so`. `File` = load the driver file itself and take its entry point from the Android driver module symbol `HMI`, without libadrenotools.
- [ ] `dgprobe [--driver FILE]` prints driver name, API version and yes/no for: `VK_ANDROID_external_memory_android_hardware_buffer`, `VK_KHR_external_semaphore_fd`, `VK_KHR_external_fence_fd`, `VK_EXT_map_memory_placed`, `VK_EXT_external_memory_host`, `VK_EXT_queue_family_foreign`; then clears a 1280x720 hardware buffer to a colour and reads it back. Exit 0 only if the colour is right.
- [ ] Run on the Odin as an ordinary user: phone driver and Banners-Turnip AIO. Expected: both exit 0. If the file way fails, repeat with libadrenotools and record it.
- [ ] Commit.

### Task 2: Wine with only the small helper set

**Files:** Create `wine/trim.sh`, `wine/helpers.txt`, `tools/wine-check.sh`

**Interfaces — produces:** `wine/trim.sh <full wine dir> <out dir>`; `tools/wine-check.sh <dir>` exits 0 when every check passes.

- [ ] Checks in `wine-check.sh`, graphics driver set to `null`: create a new Windows folder; `cmd /c ver` prints a Windows version; a 64-bit and a 32-bit test program each exit with code 42; a program that lists fonts finds more than 0; a program that makes a SHA-256 with bcrypt gives the known value for `abc`; two starts at once both succeed; no process is left at the end.
- [ ] Run with the helpers missing. Expected: FAIL.
- [ ] Write `helpers.txt` and `trim.sh`; run again. Expected: PASS. Add a helper only when a check proves it is needed.
- [ ] Record packed and installed size, and the time to create the Windows folder.
- [ ] Commit.

### Task 3: Buffer from a plain process to the display

**Files:** Create `native/dglink/src/lib.rs`, `native/dgscreen/src/{lib,layer}.rs`, `native/dgpush/src/main.rs`, `app/` (one activity), `.github/workflows/app.yml`

**Interfaces — produces:**
- `dglink`: fixed 32-byte little-endian messages `Hello{version}`, `AddBuffer{id,width,height,format}` (followed by the buffer handle), `Show{id,serial}` + fence, `Released{id,serial}` + fence, `Shown{serial,time_ns}`, `Bye`. `fn encode(&Msg) -> [u8; 32]`, `fn decode(&[u8]) -> Result<Msg, BadMessage>`.
- `dgscreen`: `start(window: ANativeWindow, socket_name: &str)`, `stop()`.

- [ ] Tests in `dglink`: every message survives encode/decode; 31 and 33 bytes, unknown kind and wrong version are `Err`.
- [ ] Test with a socket pair: peer closes after `Show` -> receiver returns `Closed` within 100 ms.
- [ ] Implement `dglink`, then `dgpush --frames N --size WxH [--driver FILE]`: three buffers, moving bar, waits for `Released` before reusing a buffer.
- [ ] Implement `dgscreen`: `ASurfaceControl` child layer of the window, `setBuffer` with the acquire fence, release fence from the *next* completed transaction, real display time from the present fence.
- [ ] CI builds the APK; stage it; ask before installing.
- [ ] Device check, 3000 frames at 1280x720 with both drivers: all shown, no buffer reused early, moving bar correct in a screenshot, `dumpsys SurfaceFlinger` shows the layer composed by the display hardware (`DEVICE`), logcat without FATAL.
- [ ] Switch away and back during a run, and kill `dgpush` mid-run: app stays alive, next run works.
- [ ] Commit.

### Task 4: Write down the result

- [ ] `docs/phase0-results.md`: each check, result, numbers, what changes in the design. Update the spec where a fact turned out different.
- [ ] Tell the owner: go or stop for phase 1. Then write the phase 1 plan from these results.
