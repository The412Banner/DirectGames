# Stores: how the parts fit together

Everything a store does is Rust, in `native/stores` (`libdgstores.so`, grown out of Bannerlator's engine). The app draws, keeps sign-ins encrypted, runs the download list and passes text along.

- `native/stores/src/shop/mod.rs`: the trait `Shop` every store implements, its data, `call` (text in, text out), `inside`/`find` for file names. `door.rs`: JNI, the only Android part. `http.rs`: small requests. `sync.rs`: saves between phone and cloud (a store only implements `Cloud`). One module per store: `steam`, `epic`, `gog`, `amazon`, `xbox` (a folder when it grows).
- `native/stores/src/` rest: Bannerlator's engine: Steam's connection, sign-in, library, depots (`cm_client`, `auth_session`, `depot_*`, `library_store`, ...), `store_dl/` the fast downloads for Epic, GOG and Amazon, `fetch_core` underneath. Its own old JNI files (`jni.rs`, `store_dl/*/jni.rs`, C exports for Wine bridges) are not used here; whoever no longer needs one removes it, because the library has to stay small.
- App side: `stores/Store.kt`, `Engine.kt`, `Vault.kt`.

## What the calls mean
- `install()` does three things with the same code: a new installation, going on after a stop, an update/repair. It reports bytes through `Task::at`, calls `Task::check()` often and may be stopped or killed at any moment without harm (the next call goes on). It checks for enough free space first. It deletes only files that an earlier file list of the same store named, never follows links and never removes a whole tree it does not own. What it has to remember lies in one small file in the game's folder: `.directgames.json`.
- `prepare()` runs right before the start. It writes only below the prefix it is given and, where the store demands it, in the game's folder (keeping the original beside it). The game's folder is reachable in Windows as `Z:` + its Linux path.
- `options` in `Start`/`Installed` are the user's choices as text ("on"/"off"/ids). Names used so far: Epic `eos` (on), `ovt` (off), `offline` (off); Steam `start` ("lite", "goldberg", "exe"), `goldberg` ("regular", "experimental", "coldclient"), `language`.

### Epic
`language` (one of the offer's ids) is a further option. `prepare()` leaves `note` in the options when the user should know something (a start without Epic, for example); it is absent otherwise. `Owned.data.needs` is "ubisoft" (wants Ubisoft Connect) or "ea" (cannot be installed from Epic). Extras are "tag:..." (parts of the game) and "dlc:...". `more("free", {country})` gives `[{title, text, cover, wide, url, until}]`, `until` as in "2026-12-30T16:00:00.000Z". Files grow as `<name>.dgnew`, early pieces wait in `.directgames.chunks`; both are gone when an installation is through. Installing the same version, language and extras once more checks every file.

## Rules
- As small and simple as possible. No new crates unless there is no other way; no copied bulk. Take Bannerlator's knowledge (addresses, formats, workarounds, order of steps), not its size. Read its code with `git -C /root/src/Bannerlator show origin/main:PATH` (never change that repository or its working tree).
- Credit in the file's head where a piece comes from another project (GPL-3.0 is fine here).
- Errors are `Wrong` with a short plain sentence for the user. Logs never hold tokens, codes, names, mail addresses or signed links.
- Style as in `shop/mod.rs`: compact, few comments, those say why.
- Test here: `cargo test --lib shop` in `native/stores` (native, seconds). Everything that can be tested without an account is tested: answers taken apart, plans, arguments, file names, a whole installation against a small local web server with made-up data. Android build: `CC_aarch64_linux_android=/root/scratch/dg/cc-asm.sh cargo build --release --target aarch64-linux-android`. Kotlin: `/root/tools/kt/ktc.sh <worktree> [test]`.
