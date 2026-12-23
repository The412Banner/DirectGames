# Progress log

## 2026-12-23 — Phase 0 started (main)
- Design approved by the owner at 12:37 PM EST. Plan: docs/superpowers/plans/2026-12-23-phase0-risk-checks.md
- **Task 1 PASS (Odin 3, plain process, ordinary user):** phone driver and Banners-Turnip AIO both open directly (driver module symbol HMI, no libadrenotools, no loader) and paint a display buffer. Phone driver has no VK_EXT_map_memory_placed and no external_memory_host (32-bit games will need help there); Turnip has map_memory_placed.
- **Task 2 PASS:** trimmed Wine 11.0-19.1 runs 64-bit and 32-bit programs with a 14 MB helper set: 484 fonts, SHA-256 correct, two at once OK, nothing left running. First start 1.0 s, next 0.2 s (64-bit) / 1.0 s (32-bit); the first numbers written here (1.5 / 0.24 s) were wrong, the phone's shell counts in 32 bits. A new Windows folder takes 6.2 s and 471 MB of copies.
- Owner at 12:39 PM EST: "build it until finished and hand me an APK to test" = no stop between phases; APK installs are still asked for.
- Earlier: task 1 (driver in a plain process), task 2 (Wine with the small helper set). Task 3 needs a test APK on the device: ask first.
