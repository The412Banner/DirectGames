# Stores: how the parts fit together

One interface, `com.directgames.stores.Store` (Store.kt). The user interface, the download manager, the library and the start of a game know only that. Every store is one class with small helpers beside it, in its own package `com.directgames.stores.<store>`.

- `Store.kt` interface and data, `Vault.kt` encrypted sign-ins (one per store; nothing secret anywhere else), `Web.kt` small requests, many downloads at once, safe file names (`Web.inside` for every name that comes from a store).
- `stores/engine/` the Kotlin side of the Rust engine `native/stores` (`libdgstores.so`, from Bannerlator): Steam's session and downloads, Epic/GOG/Amazon downloads. Loaded lazily, never in a unit test.
- `install()` does three things with the same code: a new installation, going on after a stop, an update/repair. It reports bytes through `Task.at`, calls `Task.check()` often, and may be stopped at any moment without harm. It deletes only files the store's own list named before, never follows links, never `deleteRecursively()` (use `core/Wipe.kt` if a whole folder of ours must go).
- `prepare()` runs right before the start, off the main thread. It writes only below the prefix it is given and, where the store demands it, in the game's folder (with a way back).

## Rules
- As small and simple as possible: no new Gradle libraries, no JavaSteam, no copied screens. Take Bannerlator's knowledge (addresses, formats, workarounds, order of steps), not its bulk. `git -C /root/src/Bannerlator show origin/main:PATH` reads its code; never change that repository or its working tree.
- Credit in the file's head where a piece comes from another project (GPL-3.0 is fine here).
- Errors are IOExceptions with a short plain sentence for the user. Logs (`android.util.Log`, tag DirectGames) never hold tokens, codes, names, mail addresses or signed links.
- Code style as in the rest: compact Kotlin, few comments that say why, no blocking on the main thread, minSdk 30, targetSdk 28.
- Check with `/root/tools/kt/ktc.sh <worktree>` (whole app, about 10 seconds; add `test` for the tests). JVM unit tests for everything that can be tested without the net (parsing, plans, arguments, file names) go to `app/src/test/java/com/directgames/<Store>Test.kt`; they run on the build server: `gh workflow run app.yml --ref <branch>`, then look at the run whose headSha is yours.
