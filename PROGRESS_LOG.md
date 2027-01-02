# Progress log

Versions: the owner started the count again on 2026-12-23, 9:09 PM EST. After 0.8.3 comes 0.0.1, then 0.0.2, 0.0.3 and so on, one step each time. Android's version code stays at 23 for all of them until a stable release (owner, 9:10 PM EST); it must never go below 23, or the phone refuses the update.


## 2027-01-02 5:30 AM EST — Nexus Mods for everybody without signing in (release/0.9.2; NOT to be released before Nexus Mods says yes)
- Owner, 5:16 and 5:19 AM: two versions: one now that needs no approval, and the full one inside the app; "build both, version 1 install it and prep for a release", "version 2, build and save to downloads folder".
- Version 1 (Nexus.full = false): the list, search, pictures and a mod's page for everybody (GraphQL, which Nexus Mods allows without registering when an app loads no files); a file opens the site's page in the phone's browser, NexusGet finds it among the downloads (new, and the mod's number in its name or the size of one of its files; or the very same one from before) and installs it. What is waited for is kept in nexus-wait.json, in case Android ends the app meanwhile.
- Version 2 (Nexus.full): as it was, inside the app; with NexusSign.client the sign-in is OAuth, without it the key of a tester.
- The author stands in the list, too (the site's terms ask for it).
- Their terms of May 12, 2026 want to be asked before their content is used beyond a link to the home page, so the owner's reply asks for version 1, too.

## 2027-01-02 5:12 AM EST — Nexus Mods: the sign-in for registered apps (feat/nexus-oauth, not on main)
- Why: Nexus Mods answered at 5:05 AM: confirm the API policy, choose a way, "have a build ready with the base framework of your chosen API method". Chosen: OAuth 2 with PKCE.
- Built: core/NexusSign.kt (begin, finish, renew, revoke; no secret), the site's page inside the app (the owner wants it in the UI), a browser way with ui/NexusBack.kt in reserve. Downloads send "Authorization: Bearer" once NexusSign.client is set; until then testers use their key as before.
- Open: the client ID from Nexus Mods, then one line in NexusSign.client; asked them whether the page inside the app is fine.

## 2027-01-02 — GTA V Enhanced: "Verifying game ownership failed" (fix/gta5-enhanced)
- Seen on the Red Magic 12 Pro, first start of Steam 3240220 with BattlEye (0.9.1): 60 pictures a second up to the legal text, signed in at Rockstar ("Sign in complete: online"), then "Activation error".
- Cause: Enhanced has the number of the older GTA V (11), but a platform of its own: title.rgl says rosPlatform "pcrosalt". Our pass for the game (GetTitleAccessToken2) was always asked for platform 8, "pcros". Rockstar's own socialclub.dll calls 22 "pcrosalt" and all others "pcros".
- Fix: the platform is read from title.rgl; rockstar.log names it ("gta5_gen9 is 11 on 22"). Proven in the game by the owner: main menu, then Story Mode with Steam and with "Rockstar only". App run 53258887806 all green.
- Its stop with ERR_GFX_STATE in the first mission was the driver (Banners-Turnip, a buffer used again lost its address; fixed there, proven: 22 minutes, 62,769 pictures, no chip error). The driver in 0.9.1 still has it.
- Open: GTA Online with Enhanced is not tried past the activation; the game hangs when it is quit from its own menu (the side menu closes it), most likely inside FEX.
- Nothing else is needed for the list at the start: BattlEye.split has 3240220, the program with BattlEye is found by its name (GTA5_Enhanced_BE.exe).

## 2027-01-01 8:44 PM EST — Nexus Mods stays visible on the owner's devices (feat/nexus-tester-mark)
- Why: the owner wants his own copy to always have it until Nexus Mods has answered; a separate app would lose it with the next update.
- Built: Nexus.look reads a file "nexus-test" in the app's own folder (only the app and root can write there); for everybody else nothing changes.
- Next: on main, so that later releases keep it on his devices (his word).

## 2027-01-01 8:30 PM EST — 0.9.1 with Nexus Mods hidden (owner: "release with Nexus hidden. everything else visible", files from there loaded by hand must work)
- Why: Nexus Mods allows a personal key only for tests; the app must be registered first. The mail for it is written.
- Built: Nexus.shown = false (no tab, no row under Stores, nothing asked); the code and a sign-in that is there stay. Mods.add asks the file itself what it is, so a missing or wrong ending does no harm; names such as "Fusion Fix-172-4-0-1-1767200000.zip" become "Fusion Fix 4.0.1" and can be picked without an ending, too.
- App run 53229722498 (c36f6d20) all green. On the Odin 3 Portal: no Nexus under Mods or Stores; a file named "DG Test Mod-123-1-2-1767200000", without an ending, was picked, put into scripts, listed as "DG Test Mod 1.2", and removed again with the folder as before.
- The owner sent the mail to Nexus Mods at 8:35 PM.
- Later: with the ID of Nexus Mods, OAuth + PKCE in place of the key, then Nexus.shown = true. Text and picture of that part: commit before this one.

## 2027-01-01 8:26 PM EST — Logs: nothing of Nexus Mods in them (release/0.9.1)
- Why: the user wants shared logs cleaned for Nexus Mods like for the stores, and like DroidDeck and Bannerlator.
- Built: the name and key of the Nexus account are known to the scrubber; everything behind the "?" of a link, cookies, Nexus keys and member pages go; from DroidDeck: values in quotes, network card addresses, serial numbers, account names. Older logs are cleaned again (RULES 3).
- Check: the new lines tried with Java here; 35,301 lines of real logs from the Odin contain nothing for the new rules, so they stay readable.
- Open: 0.9.1 is NOT released ("maybe wait on the release"). Then: green run of this branch, main, release.yml with that run.

## 2027-01-01 — Release 0.9.1 (owner, 8:20 PM EST: "just release 0.9.1", asked about Nexus Mods: "Release it with Nexus")
- Version code 51; release text with three new pictures (the owner's own recording and screenshots), README gone through.
- The owner knows that Nexus Mods wants apps for the public registered with them first; the mail goes out with the release.
## 2027-01-01 — Nexus Mods, MERGED (8:20 PM EST, the owner's word; not released)
- Owner, 6:07 and 6:09 PM: a tab under Mods for Nexus: sign in, find, load, use and remove mods; "build it on a new branch off main. put the login under stores". He has a free account.
- Our own client on Nexus Mods' public data (core/Nexus.kt), nothing of Vortex in it. Looking around needs no account; loading needs the user's key (Stores > Nexus Mods). Members who do not pay press the site's own button in a page of ours, which hands over an nxm link.
- The browser for it has a profile of its own, because the stores' sign-ins clear all cookies.
- Added mods can be switched off and on (their files move into .directgames-mods/N/files); .7z and .rar (native/stores/src/packs.rs; rar-reader, BSD-2-Clause); Mods.places finds the folder for many kinds of mods (Unreal paks, Skyrim's Data, BepInEx, programs in bin/x64). FOMOD installers are refused.
- PROVEN by the owner on the Odin, 7:17 PM, with a free account: Fusion Fix for Grand Theft Auto IV, 156 files into the right folder (the game starts through a small program above it: Mods.program), loaded by the game.
- It then stood still at the intro. Read from outside (registers FEX keeps, the 32-bit stack): the drawing thread was in a MessageBox of the mod, "Writing fx_2_0 sampler objects initializers is not implemented", from Wine's own d3dx9_43; the main thread waited for it, and nobody saw the message. With Microsoft's DirectX helpers the intro plays, 60 a second. The mod loads that file by name, so Mods.asks looks for such names in .asi files. Open: a message box of a full-screen game should be seen.
- The owner plays Grand Theft Auto IV with Fusion Fix, 8:10 to 8:17 PM: intro, driving, the mod's own settings in the menu, 74 to 155 pictures a second. App run 53226065160 (b2f342e7), all green. Main before: refs/backup/20270101/main-before-nexus.
- BEFORE A RELEASE: the app must be registered with Nexus Mods (support@nexusmods.com, with a test build); a personal key is only for testing.
## 2027-01-01 — Films of older games with WMA Pro sound start, MERGED (6:59 PM EST, the owner's word; not released)
- Why: Super Street Fighter IV - Arcade Edition (32-bit, DirectX 9) stayed black after its first screens: its opening film (dlc/04_ae2/movie/opening/opening.wmv, WMA Pro, 6 channels) never started.
- Cause: FFmpeg gives the first 25 pieces of that sound no time. Wine counts them as time 0, so all of them go before the first picture, and they need exactly the 50 buffers its reader has: the picture is never handed over. The newer route (media.c, #11) had this right, the one of older games (parser.c) not.
- Fix: sound without a time starts at the time of its first packet (wine/winegstreamer/parser.c). New packed parts: parts-e6c10f3b (media run 53217598864, parts run 53217818292, app run 53218957438 on 118d6b3f, all green).
- Proven on the Odin 3 Portal: a test program over all 7 films of the game with sound (before: 50 of 50 buffers used up; now 2), and the owner played it for 228 s. Main before: refs/backup/20270101/main-before-film-sound-time.

## 2027-01-01 — Mods in a game's options, and a search without a result says so, MERGED (6:53 PM EST, the owner's word; not released)
- Why: a user asked for switches like Bannerlator's "Prefer game-folder DLLs" (Need for Speed Carbon, dinput8.dll); so far mod loaders beside a game were used by themselves, and nothing showed it. And the owner took a forgotten search ("need for speed") for lost games.
- Options > Game > Mods: every mod library and .asi with a switch, one for all, "Add" for a .zip, .dll or .asi; what was added can be removed, and the files it replaced come back (core/Mods.kt, ui/ModPages.kt). Off = the file gets another name, so it holds for every Wine; also new: DirectX wrappers (d3d9, dxgi ...), .asi files, and the deeper folder of Unreal games.
- An interrupted adding or removing is taken back or can be done again: written down in .directgames-mods/N/mod.json before a file of the game is touched.
- "Nothing found for ..." with Show all games and Search all my stores. The log names the mods.
- On the Odin 3 Portal (8900f561, app run 53213417491, all green; joined with fix/drivers-without-files as test/next-51): a program of our own loads the mods that are on and Windows' own file for the one that is off; a .zip came in through Add. Main before: refs/backup/20270101/main-before-mods.
## 2027-01-01 — Drivers that give no files of their memory, MERGED (6:53 PM EST, the owner's word; not released)
- A Huawei SLG-W09 (Android 12, Maleoon 920A) with 0.9.0: every 32-bit program ended with "Unable to load get_memory_fd_khr". Our Vulkan part tries three ways to give a 32-bit game its memory; the first one needs VK_KHR_external_memory_fd, and was tried without asking whether the driver has it. It is left out there now, and the two ways through Android's buffers are tried. CONFIRMED by its owner (Huawei MatePad 11.5 S, 6:46 PM): games start and run well.
## 2027-01-01 — Release 0.9.0 (owner, 5:00 PM EST: "good, then release")
- Owner, 4:45 PM: "prep 0.9.0", "dont forget photos". Version code 50; release text with five pictures, README gone through (Xbox installs confirmed, F1 2020, WowBox64, pull requests' authors).
- New pictures: xbox-game.jpg (the owner's own), f1.jpg and wowbox64.jpg (Odin 3 Portal, hidden screen, 4878c174's app).
- F1 2020 with that app and nothing set by hand: 88 s, built-in driver 20270101-r3, opening film at 60 a second.
- Seen: Settings > Components names a driver that was chosen once and is no longer there (20261216-r2), while games rightly use the recommended one. Only the label.
- Owner, 4:53 PM, "1 yes, 2 yes": the pause between two looks at online/recommended.json is gone (each time the app comes to the front, also after a game), and that label is right now (Components.there).
- Owner, 4:56 PM: "like a downloading game, can you show a driver updated notification in the app for 7 seconds?": DriverPill, beside the download notice, on every page, 33 languages; only for a driver that was just fetched and that games use.
- App run 53205822171 (6669cf53), all green; that app on the Odin 3 Portal (sha 98c773c2): first start fine; with the built-in driver put aside it fetched it from the list by itself, the same file, and said so for 7.0 s.
## 2027-01-01 — Newest driver built in, new recommended drivers found sooner, MERGED (4:22 PM EST, the owner's word; not released)
- Owner: "can it be included in dg main? so it goes out on next release?" and "can it be faster?": yes to both.
- Built-in driver: Banners-Turnip AIO 20270101-r3 (parts-da1b810f). It fixes F1 2020, which stopped at its start on every Adreno; tried on the Odin with F1 2020 and DiRT Showdown.
- The app looks at online/recommended.json every ten minutes instead of once an hour (Recommended.kt, PAUSE).
- Checks: run 53200848033 (252bbc07), all green. Merged by fast-forward; backup main-before-driver-r3-in-app.
## 2027-01-01 — Xbox downloads and random crashes, MERGED (3:26 PM EST, the owner's word; not released)
fix/xbox-locks + fix/wine-certs, joined as test/next (0605589, app run 53188415259, all tests green), on the Odin 3 Portal. Main before: refs/backup/20270101/main-before-xbox-certs.
- **Xbox games could not be installed** ("This game is already being loaded", "Download stopped"): the Xbox part locks a game's folder with flock(), which Android's shared storage and the card answer with "Function not implemented". native/extra/flock.c, loaded into that part, makes the lock in its other form. Proven by the owner: A Game About Digging A Hole Together, 896 MB to the SD card, starts, signed in, ~60 fps.
- **Random crashes when a game first uses a secure connection**: Wine's crypt32 closed each of the phone's 145 certificate files twice, and so now and then a file another thread had just opened (proton-wine f423dfe; parts-d822c5d8). Shown with a program of our own that opens files in 8 threads meanwhile: before, 1 of 3 runs ended with "fdsan: attempted to close file descriptor 77 ... owned by FILE*" and another lost an event; now 5 of 5 runs without an error. The same message as in six Tomb Raider logs (Mali G57) and in Forza Horizon 4's (#47); not yet confirmed by those testers.
- With esync an object's fd is put in Wine's list while handles cannot be closed (proton-wine f3100df), found by reading.

## 2027-01-01 — The app says twice that it is a game (2:16 PM EST, the owner's word; not released)
`android:isGame` beside `appCategory="game"`, as in Bannerlator. Some phones keep their own gestures out of games only. A tester's OnePlus takes three fingers away from the on-screen keys (all held keys let go at once, most likely its three-finger screenshot) in the AnTuTu copy, not in Bannerlator. Not proven that this helps.

## 2027-01-01 — WowBox64 under its own name, MERGED (1:39 PM EST, the owner's word; not released)
The translator for 32-bit programs is called WowBox64 in the app (tab, part, page for adding); Box64 is only the one a Wine of PC programs runs in. parts-0aea8047: the same files as parts-c75190e6, one name changed. App run 53181097286 green; on the Odin 3 Portal the old folder goes and the new one is there 1 s after the update. Main before: refs/backup/20270101/main-before-wowbox64.
DiRT Showdown with WowBox64: found, nothing of ours. One protected library of the game jumps to a place WowBox64 has nothing for; FEX does it. Heaven, Left 4 Dead 2, GTA 4 and the AIO test run. Also seen: 0.4.4 calculated three old processor commands (daa, das, aas) wrong, 0.4.6 has them right.

## 2027-01-01 — Pull request #43 MERGED (1:20 PM EST, the owner's word; not released)
Main before: refs/backup/20270101/main-before-pr43.
BJDB331's "missing Windows components are found and kept by themselves", by hand onto 0.8.9's StartWatch. Two gaps of the second start closed: the first one's loading bar could take its loading screen away, and its vibration had no port to listen on. App run 53178444662, all tests green.
Seen on the Odin 3 Portal (hidden screen) with a program that shows 45 pictures and then falls over without .NET: before, it just closed; now the loading screen comes back, the second start runs, components.txt is written, the third start has .NET at once. Cancel in the first and in the second start ends it for good. A crash with nothing missing is not started again. Vibration only as far as the port (no controller used); no real game tried.

## 2027-01-01 — Pull requests #40 and #42 MERGED, #41 closed (12:49 PM EST, the owner's word; not released)
Main before: refs/backup/20270101/main-before-prs-40-42. Tested together as test/prs-40-42 (app run 53165269957, all tests green), installed on the Odin 3 Portal.
- **#40** (MGamer404): Microsoft's own xinput1_3.dll beside a game or in its bin folders is put aside as .own, so that the app's Direct controller is found. Seen here only to do no harm: Counter-Strike: Source, 35 min online with sticks and buttons, loads XInput1_4. That it helps Portal 2 is the author's finding.
- **#42** (BJDB331): start options of our fixes reach games that SteamLite starts; Slay the Spire 2 has .NET from the start. Not tried here with that game.
- **#41** closed: the Wine on main now finds missing files in 0.22 s by itself (3000 files), 0.54 s with #41's marks.
- **#43** waits for its author: conflict with StartWatch, and the second try after a picture has to be seen on a device.
- Counter-Strike: Source had no controller buttons bound in its config.cfg (sticks work without); the binds of its own 360controller.cfg in cfg/autoexec.cfg help. Idea: do that by itself for Source games.

## 2027-01-01 — Box64 for 32-bit programs: games with many threads stood still (MERGED 1:05 PM EST, the owner's word; not released)
- Joined with main as test/box64-main (app run 53176037245, all tests green), on the Odin 3 Portal: GTA 4 runs with it. Main before: refs/backup/20270101/main-before-box64-order.
- DiRT Showdown ends before its first picture with Box64: 6 of 6 starts with the old 0.4.4 as well (any order, two presets), so it is older than this. "Exception frame is not in stack limits" right after our 32-bit XINPUT1_3.dll is loaded. With FEX it runs. Being looked into.
- Seen on the Red Magic 12 Pro with the AIO test (32 bit, DX9, about 6400 pictures a second): with Box64 1 start in 8 stopped drawing, with 0.8.9 as with the new Wine. All threads asleep, each waiting for another; no crash.
- Cause: the order of memory. PC processors keep it, phones do not, and our usual preset (Extreme) has it off. Long runs, time until it stood still: Box64 0.4.4 with the usual preset 13 to 44 s; levels 1, 2 and 3, and other settings one by one: as well, 15 to 57 s; level 4: once, after 82 s. FEX as we set it: never in 150 s, with its order switched off after 25 s.
- Fix: Box64 0.4.6 and BOX64_DYNAREC_STRONGMEM=4 for 32-bit programs, unless a preset was picked by hand. 1085 s without a stop, about 2 % slower; in the built app, nothing set by hand: 2 x 75 s and 12 of 12 starts. 0.4.6 with the order off stops, too (63 s).
- Parts: parts-c75190e6 (from parts-69d48254, run 53171633068). App run 53171739299, green; DirectGames-box64-order-test.apk, sha 3b8edd0b.
- Open: the x86-64 Wine runs in Box64 with the same usual preset and was not looked at; what the strict order costs 64-bit games is not measured. With BOX64_DYNAREC_WAIT=0 (presets Stability and Denuvo) the same program did not come up within 25 s.

## 2027-01-01 — Wine update 1, whole shader lists, newest picture MERGED (11:19 AM EST, the owner's word; not released)
Merge dfa035f6 of test/wine-089-b (7121e89a, app run 53162217515, parts-69d48254), tree the same as the tested app. Main before: refs/backup/20270101/main-before-wine-update-1. Next version code 50.
- **On the Odin 3 Portal, by the owner:** CS:GO (32-bit, Steam, server page) 8 min at ~120 fps, Horizon Zero Dawn ~120, then 43-52 fps as with 0.8.3; both on this Wine (build b9336d90, the same but for the short sleeps). Rocket League (online match, anti-cheat on, 62 fps) and Halo Infinite (14 min, 31-35 fps at 1080p) run on the anti-cheat Wine, which is not changed. No crash, no lock-up of the graphics chip.
- **DX7 was 25 % slower** (8390 on 12-25, then 6279 and 6311): Wine's short sleep in yield loops, taken out again in proton-wine 7b3aae61; now 7968. The other tests are level with 12-25 on the Odin (one run each).
- Rocket League said once "Easy Anti-Cheat is not enabled" although its starter had reported success: another heavy program was running during that start; the next start was right. Cause not proven.
- Open: one 32-bit start with Box64 without a picture for 50 s on the Red Magic, seen with 0.8.9 as well; being counted.

## 2027-01-01 — Joined with 0.8.9 (test/wine-089, the first of the two builds)
Made on the Red Magic 12 Pro. fix/shader-lists, feat/newest-picture and feat/wine-update merged onto main 5a089c27 (0.8.9). App run 53151923057 (b9336d90), all green; DirectGames-wine-089-test-b9336d90.apk, sha f2a91f90, 113.80 MB (0.8.9: 113.94).
- **Parts**: parts-2583235d, made by parts.yml from 0.8.9's parts-021c8bea with the Wine 3ba7c0f1 (run 53150847222). pack/newwine.py calls starts.py, too: 42,233 starts in 545 files. wine/fixes.py on that Wine: HODLL, readback_hdc and the network card fixes apply, the others are in it already. None of its own build-time patches touches what winedirect.yml builds; the server's requests have the same numbers in both trees.
- Old and new in turn, installed freshly each time, clocks held, two rounds (the first comparison was no good: the phone itself moved by 10 % within an hour): Vulkan 5812/5877 -> 6138/5911, OpenGL 6796/6846 -> 7384/7344, DX12 6309/6140 -> 6743 (one run), DX11 5256/5246 -> 5726/5732, DX9 6609/6615 -> 7153/7162 a second, so +3 % to +9 %. These are programs far faster than the display: most of it should be pictures that are no longer handed to Android in vain; Horizon is the same (59-64). DX7 is the same here (1804 -> 1829), but 25 % slower on the Odin 3 Portal (8390 -> 6279): under suspicion is Wine's short sleep in yield loops, a build without it follows. 32-bit DX9 runs with FEX and with Box64, each with its own translator. 3000 missing files 2051 -> 222 ms on phone storage, 2000 in system32 661 -> 332 ms. Same computer number, name, disk, network card. Memory the same.
- **Guard of the shared files**: in the server, no complaint; a program that copies over, moves over, writes into and deletes them in syswow64 and system32 changes only its own Windows (12,508 files the same), DLLs it has loaded keep working, a second game still gets ours.
- **Shader list of a real 32-bit program** (Unigine Heaven 4.0, DX11): 0.8.9's recorder writes 15 joined pipelines, 4 of them impossible (two pixel or two vertex shaders), and its builder crashes on that list; now none of them, 290 of 290 built, and the old list does no harm.
- Update over 0.8.9 and back and again: 11,196 files of the games, settings and library unchanged. Slow start (server held for 30 s), crash report, .NET (Timespinner), Unity, a DS program, Servers and TV page without a connection: fine. No crash.
- Frame generation: 30 and 60 a second doubled evenly. With the graphics chip at its limit below 20 a second there are hardly any pictures in between, in 0.8.9 as well.
- Sound of a recording could not be shown on this phone in either version (recorded through the shell, Android 17); the sound driver's code is the same.
- Not tried, on the owner's word last: everything that signs in.

## 2026-12-31 — Wine update 1, shader lists, newest picture (test/wine-shaders-display, not on main, not released)
Made on the Red Magic 12 Pro. Three branches, joined for a test app: fix/shader-lists, feat/newest-picture, feat/wine-update. App run 53083620649 (d615aef2), all green; DirectGames-wine-update-test-d615aef2.apk, sha 1d9ea395, 113.55 MB (0.8.8: 113.68).
- **Wine** (feat/wine-update): proton-wine 3ba7c0f1 (staging/proton_11.19.1-DroidDeck/update-1, run 53075723372), base unchanged. What is in and where from: its PROGRESS_LOG. winelayer.yml keeps a build's layers as a draft (wine-layer-3ba7c0f1), winedirect.yml links against them, parts.yml takes them with its input `wine` (pack/newwine.py). Parts: parts-47447445. The part's name stays, so games, settings and caches stay; the app makes its pattern anew and links every game to it at its next start. The display part fits the package of v21 as well (two lines in wine.txt). The x86-64 Wine people download is still v21.
  - Old and new in turn, every clock held (processor, graphics, memory): Vulkan 5186/5186, OpenGL 6167/6168, DX12 5564/5563, DX11 4729/4668 (again 4707-4731), DX9 6003/5971 a second. Memory 15-30 MB less, start of a program 1.88 -> 1.48 s. 3000 questions for files that are not there 3693 -> 474 ms (phone storage), 969 -> 495 ms for 2000 in system32. Questions of a thread about itself 48,800 -> 1,293,400 a second.
  - Everything a game can tell a computer by is the same under both (test program: Windows' number, name, user, disk, processor, firmware, network card).
  - No gain seen: Horizon's menu at 60 fps takes 105 % of a core with both. Waiting loops that now sleep: this phone's kernel does that by itself.
- **Shader lists** (fix/shader-lists): Valve's Fossilize takes "this handle is used for something that is not recorded" for "this pipeline is used" and keeps the old name. DXVK drops and remakes shader parts all the time in 32-bit games, so all 50 links of DiRT Showdown's list name the wrong parts, 14 of them two pixel shaders and no vertex shader; building those crashes the driver. Fixed in the recorder with a test, and the builder leaves such links of existing lists out. DiRT's list: 19 of 19 parts, before 8. Horizon after a change of driver: 24,042 built in 11 s, none failed; its first minute then 37, 16, 9, 40, 56 fps, without preparing 39, 6, 6, 4, 4.
- **Newest picture** (feat/newest-picture, latch.rs): a game faster than the display sends its newest picture 2.5 ms before Android takes one, not the first one a whole refresh before. Finished picture -> taken by Android: 60 Hz 16.6 -> 3.5 ms, 120 Hz 8.3 -> 2.6, 185 Hz 5.4 -> 4.2; 90 fps on 60 Hz 22.0 -> 8.8 ms. Slower games, vsync and frame generation as before (60 -> 120: 1200 of 1200 pictures one refresh each). From a button to the eye was not measured. Off for comparing: `setprop debug.directgames.newest 0`.
- Update over 0.8.8: parts in 2 s, nothing of any game changed (checksums of 11,196 files), Horizon and a new Unity game run.
- Not tried yet, on the owner's word last: everything that signs in (Steam, Epic, GOG, EA, online, Easy Anti-Cheat), .NET, Mac and console games.
- HomeTest "starts without a sign-in at Ubisoft or EA" failed once more in run 53075362731 and passed the second time.

## 2027-01-01 — 0.8.9 (version code 49)
- Text: docs/releases/0.8.9.md; README and CREDITS brought up to date. Parts: parts-021c8bea.
- In it since 0.8.8: play on a television, servers that players run, Counter-Strike: Global Offensive, patience with slow phones.
- Owner, 8:34 AM EST: the TV page stays visible, the app DirectGames-TV is not released yet. The text says it is coming.
- In it, too: fix/shared-files (controllers lost in all games) and fix/box64-choice (proven on the REDMAGIC 12 Pro: wowbox64.dll is loaded again).
- On the Odin with this build (eefb951b, run 53147854525): DiRT Showdown and DiRT Rally 2.0 (added today), start and controller; the app unpacked its parts anew. Owner: "both launched fine", "release", 9:06 AM EST.
- Open: the sound on a television without a question is not tried in a game yet.

## 2027-01-01 — The guard of the shared files never worked; controllers lost in every game (fix/shared-files, in 0.8.9)
- Seen: DiRT Showdown on the owner's Odin: started, sound, no controller. The app handed the buttons over (controller.txt), the game's log had no line of our XInput: pads/*/xinput1_1 to 1_3.dll were Microsoft's. Date: the minute Microsoft's DirectX installer ran in Counter-Strike: Global Offensive (12:53 AM).
- Cause: native/extra/share.c is to keep such writes in the game's own folder. With it Wine's server ended at once ("failed to load l_intl.nls"): our realpath took /proc/self/exe for a link to a shared file and gave back a path in /proc, so it did not find its tables. Wine then started a server of its own, without the guard. The same server and guard are in 0.8.8 and before.
- Fix: names in /proc are left alone. The files for controllers are not replaced even in one game: what an installer writes goes beside them (".theirs"). The app says so in the log when the guarded server ends. Once after this update all parts that came with the app are unpacked anew (components/guarded), for phones where they were overwritten.
- Proven on the Odin in a copy of a game's Windows, with the app's own environment: copying over, moving over and deleting (cmd) changed a shared file with the old guard; with the new one none of 4174 shared files changed, and the game had its own copy. The installer itself stopped earlier there, as there was no display.


## 2027-01-01 — A game's sound goes to the TV without Android's question (merged at the owner's word, 8:26 AM EST; not tried in a game yet)
- Why: the owner: "can the share screen not have to pop up also?" Android hands out an app's sound only after a question at each start.
- native/extra/ears.c (libdgears.so) stands in front of AAudio's setDataCallback and copies what a game plays into a ring the app reads, while a television listens: LD_PRELOAD for Wine and for the Linux sound helper, the call table of the Mac engine, linked into the retro player, WebRTC's callback for Xbox streams (beam/Tap.kt). "On the TV" now silences the game, not the whole device.
- Android's question stays for "The same as this device" (the whole screen) and for the x86-64 Wine (Box64 finds Android's sound by itself).
- Proven only with test tones on the Odin 3 Portal: 16 bit, float, mono, six channels, 44.1 kHz, two at once; no gaps. Not in a game yet.
- Mistake: app.yml copies a list of libraries, and the new one was not in it (21105c6e); no game would have started. The build now stops when one is missing, and a game starts without it.

## 2027-01-01 — Patience with slow phones (fix/slow-start, merged at the owner's word, 8:05 AM EST; works for RiverNet)
- Why: RiverNet (Xiaomi 2410CRP4CG, Snapdragon 7+ Gen 3, 0.8.7), Rocket League from Steam: five starts ended after 8 to 11 s without a picture, and neither Steam nor the game had been started. The app's own timer did it: 8 s after the tap it counted 5 s without a game and ended everything, while the Wine for Linux (Easy Anti-Cheat, translated by FEX) was still coming up. A Galaxy S25 has Steam there after 3 to 4 s. Seen from his log and the code, not reproduced.
- Owner, 7:27 AM EST: be more patient with slower phones from now on.
- core/StartWatch.kt: nothing is missed before Windows is up (120 s at most); then the game gets twice as long as Windows took, at least 10 s; a game that was there and is gone ends after 5 s as before. A Wine that has ended is noticed at once, as before. The log says "start: looks .., Windows up at .., game seen ..".
- Also longer: the wait for the sound helper (2 -> 10 s) and for EA's stand-in (15 -> 45 s); both go on as soon as it is there.
- Tests: StartWatchTest, seen failing with the old rule (branch tmp/slow-start-red).
- RiverNet, 7:45 AM EST: it no longer gives up early. New there: Rocket League is then too heavy for the tablet (7.3 GB of memory), which froze; cause open, his log is asked for.

## 2027-01-01 — Counter-Strike: Global Offensive is not asked about buttons as keys (fix/ask-keys-csgo)
- Why: Steam's page says nothing about controllers, so new users were offered keyboard keys and would have missed the real controller support. User: "just fix it".
- A Steam game with its own cfg/controller_config/steam_input_manifest.vdf is not asked, unless Steam Input is off for it (core/PadAsk.kt, test).

## 2027-01-01 — Servers that players run (on main; list, Join and a match by the user on the Odin)
- Why: user: Counter-Strike: Global Offensive has no matchmaking any more and its own list stays empty; "yes build it please", then "a servers button to main library".
- Steam's own question: `GameServers.MasterServerQuery#1` (format read off steamclient64, build 11157027); guests are refused, the account's sign-in gets the list (native/stores steam/servers.rs). Asks for the game's own number and, for the separate CS:GO, also 730 with the installed version. Times, players and the names of players come from each server itself.
- Join: most games take `+connect`. CS:GO throws that away before its first picture ("Deferring connect command!") and its menu only hears the console's key: an own file csgo/cfg/directgames_join.cfg lies ready, and the app opens the console and types two letters until the game has noted it. Both files are removed after.
- Advertisers fill the list: "63 of 64" with 0 to 12 players named, one server 53 times behind stand-ins near the player. Hiding them (7a0c3732) and then counting only named players (89b82117) both took away the servers the user plays on: "stop filtering like you did". So the servers' own numbers count, nothing is hidden but passwords and impossible sizes; switches "Not full" and "Not empty", both off at first.
- History: servers joined from the list, the last one first (40 a game); they and the starred ones are there even when Steam's list does not have them. Smaller buttons at the top (user wishes).
- The star stands left of each server and can be reached with a controller (user wish).
- Builds: 92a5a658 (empty list: asked only for 730), b5fb53d8 (user: list works, in a match "from the server list, feels good"), 7a0c3732 (library button, filter), 89b82117 (named players only: wrong), 45bf53e3 (CI 53140198593 green, on the Odin; user: "good now merge to main", 7:53 AM EST).
- Not tried: the other games in the table (CS: Source, 1.6, Left 4 Dead 2 ...).
- Needs SteamLite v17 (live since today 7:15 AM EST).

## 2027-01-01 — Counter-Strike: Global Offensive: controller (fix/csgo, final build proven on the Odin)
- Why: buttons reached the game, sticks did not. Its last version reads the sticks only from Steam's controller service, with its own list of actions.
- Two causes. 1) SteamLite's agent never loaded a layout: the client wants a block of 28 bytes of options last and leaves without it (agent fix in Bannerlator fix/steamlite-directx 34f72318, to become SteamLite v17; older agents crash in this game). 2) The game's list names layouts for PlayStation, Steam Deck and Steam Controller only: the PlayStation one is now made into one for an Xbox 360 controller (steam_start.rs listed/as_xbox). No file of the game is changed.
- Proven: online on a VAC server, left stick walks, right stick looks, right trigger throws.
- Final build 08be4646 (app run 53100441490, sha 035fac37) with nothing by hand but the agent: online, team chosen with A, left stick, right stick, trigger, also with the game's own default settings; 100-150 fps.
- Known: `+connect` in the start options is ignored by this version (console: connect IP:PORT); the pointer is not drawn while the stick moves it in menus; pictures of controller buttons are missing in SteamLite's package (controller_base/images/api/light).
- SteamLite v17 is live. Open: Patapon 1+2 Replay may work with Steam Input now (NO_INPUT).

## 2027-01-01 - Counter-Strike: Global Offensive (Steam 4465480) plays online (branch fix/csgo, device-proven with swapped files)
- Its start program hooks three functions of Windows before it loads the game, and said "Kernel open file call failed". Two causes, both needed (each taken out again on the Odin): FEX keeps the page write-protected (wow64.dll now tells it, wine/fixes.py), and our 32-bit functions begin with other bytes than those of Windows (pack/starts.py).
- Touch: the shortest tap is held for 40 ms; the game did not see it.
- In the Steam helper (Bannerlator fix/steamlite-directx, SteamLite v17): the packed DirectX installer no longer stops with an error box; Steam Input's layout is loaded with all seven values (the seventh was whatever lay on the stack: Steam broke down, 6 of 6 starts).
- Proven by hand on the Odin: protected start, VAC community server, team, round, about 108 fps. Open: the game's own server browser stays empty.
## 2026-12-31 — Play on TV (MERGED to main 4093b0ad, not released)
- **Why:** the user wants games of the device on a television over Wi-Fi, with controllers on either side, a TV page and a tab in the game's menu, and to play along or watch from another device. The television runs the new app DirectGames-TV.
- **Built (315f44cd):** beam/ (Wire, Sender, Receiver = the same files as in DirectGames-TV; ToTv = search + the running game on a television; Ears = the app's own sound through Android's playback capture; Guest = this device joins), core/Tvs (known televisions and what is wanted of each), ui/TvPage (page, settings, players, tab), play/GuestActivity, Pads by players instead of places, SecondScreen takes a television over the network without asking.
- **CI:** run 53088793665, all five green. Test build DirectGames-tv-tab-315f44cd.apk.
- **Device test (Odin 3 Portal to an Android TV box):** DiRT Showdown at 720p for 336 s, 63 ms median from the picture made to the picture shown, 52 pictures a second, network 6 ms; the user: works, stuttered at times. After that: smoothing, an encoder that catches up by itself, players, mirror mode, live picture; of these only the live picture and watching were tried (work).
- **Open:** DiRT with the smoothing, its sound on the television, mirror mode and the menu from there, players in a game; the texts are translated since the merge (32 languages); release only after these and on the user's word.
- **Lessons:** UDP `connect` and `send` on the main thread end the app (NetworkOnMainThreadException at the first game start); asking a whole network at once needs a large send buffer, or the last addresses are never asked.

## 2026-12-31 — 0.8.8 (version code 48)
- App build 73f759bd, run 53063090757; parts-a479345c as in 0.8.7. Text: docs/releases/0.8.8.md; README brought up to date.
- In it since 0.8.7: recordings with sound, Patapon without Steam Input, Silksong saves of other stores and Import in one step, even frame generation in slow games, crash reports in Share log.
- Open: why Patapon's actions fail to bind with Steam Input; whether slow games on a full graphics chip (FYZ) gain from the new timing; Xav's own save.

## 2026-12-31 — Frame generation in very slow games (fix/slow-frame-generation, merged)
- Why: Final Fantasy VII Rebirth runs on FYZ's POCO (Adreno 725, 0.8.7) at ~9 fps; "LSFG or WFG doesn't work with the driver". It does: 177-186 pictures in between in ten seconds, 118-128 of them left out as late.
- Cause (ours, from Bannerlator): `TimelinePacer::schedule` lets the pictures of one game frame take no more than their number + 2.5 refreshes, 46 ms at x4 and 120 Hz. At 107 ms a frame they came 67, 25, 8 and 8 ms apart instead of 27 each, and squeezed together most were overdue before their turn.
- Now the room is at least the game's own interval. Simulated: 25, 25, 33, 25 ms. From about 17 fps on (x4; x2 above 20) nothing changes. Two tests, the first seen failing before.
- Measured on the Odin 3 Portal (hidden 60 Hz screen, AIO's cube held at 5 fps, LSFG x4; twice FYZ's refresh time, so the same shape as ~10 fps at 120 Hz; app run 53059287610, all green). How many refreshes 200 pictures stood: before 100 for 1, 50 for 3, 50 for 6 and more; now 200 for 3. Nothing was late there in either version: the graphics chip had time. On FYZ's phone it is full, and that part is not proven.
- Backup: refs/backup/20261231/main-before-slow-frame-generation. Not released. Bannerlator has the same rule, not changed there.
- His crashes before were not the driver either: the four failed starts had Box64EC on Extreme, the good one FEX.

## 2026-12-31 — Patapon 1+2 Replay without Steam Input (fix/patapon-steam-input, merged)
- `NO_INPUT` in steam_start.rs: with "Automatic" this game starts without Steam Input, as nepnep did by hand (then it runs). "On" still switches it on. Not off for all games: Left 4 Dead 2 has no controls without it, and Castle Crashers, which brings its own actions too, runs with it.
- Test extended (seen failing before the change). Not tried on a device: the owner does not have the game; nepnep has not tried this build yet.
- HomeTest "a game added by hand starts without a sign-in at Ubisoft or EA" failed now and then: its second round opened Options before the library was read again. It waits now.
- App run of the branch 53055892002, all green. Backup: refs/backup/20261231/main-before-patapon-steam-input. Not released.

## 2026-12-31 — Crash reports of the games in Share log (feat/crash-reports, merged)
- Why: Patapon 1+2 Replay (nepnep, motorola signature 27, Adreno 850, 0.8.7) ends after exactly 7 pictures at every start, with two driver families; nothing in the log says where. Another Unity game with DirectX 11 runs there, so it is this game.
- Tried what Unity really writes, with a program of our own that starts UnityPlayer.dll and reads address 0x10 after ten seconds: no error.log, only `AppData/Local/Temp/<maker>/<game>/Crashes/Crash_<time>/crash.dmp` and a copy of Player.log. "Temp" was left out by `GameLogs`.
- `CrashDump.kt` reads such a file (Unity, Unreal) and `game-crash.txt` tells the kind of crash, the part and place, what is on the stack, and the parts with their versions. The dump itself is not sent: it holds pieces of the game's memory.
- Tried on the Odin 3 Portal with the program that crashes (app run 53051026771, all green): "access violation, reading 0x10", "At: Visual Maimai.exe+0x148f", the place it was made to crash. Versions such as 10.0.0.17 were taken for addresses by the cleaning; they are written 10.0.0-17 now.
- Last app run of the branch 53051857886, all green (with the version numbers changed; that part was not tried on the device again). Backup: refs/backup/20261231/main-before-crash-reports. Not released.
- **Patapon: it runs with Steam Input off** (nepnep, 6:00 PM EST). `Controller.layout` switches Steam Input on by itself, as the game brings a list of actions; Steam's log then says "Failed to create digital binding" for every action, and the crash follows the controller's arrival. Why is open; games with their own list of actions were never tried here before (Left 4 Dead 2 is found by its engine).
- Next: a log with Steam Input on and this build; until then the game could be left without Steam Input by itself.

## 2026-12-31 — Screen recordings with the game's sound (feat/record-sound, merged)
- Why: the owner's recordings of games are silent. 15 of 20 since December 23 have a sound track of pure silence, on the Odin 3 Portal.
- Cause: Android 10 and newer lets a recorder take an app's sound only when the app allows it, and "no" is what counts for an app with target 28. `dumpsys media.audio_policy` says allowPlaybackCapture=false for com.directgames, true for Bannerlator, which has the line.
- `android:allowAudioPlaybackCapture="true"` in the manifest.
- Tried on the Odin 3 Portal with DiRT Showdown (app run 53048037299, all green): a recording started before the game and one started during play both have the game's sound, without a gap in play (-19 and -17 dB on average, -91 before). Android moves the sound off the fast path by itself. Not tried: the Red Magic, games with anti-cheat, Mac games, old consoles. Backup: refs/backup/20261231/main-before-record-sound. Not released.

## 2026-12-31 — Silksong saves of another store's version (fix/saves-other-store, tried, not merged)
- Why: Xav's save zip from BannerHub was imported, but the game did not load it. Hollow Knight: Silksong keeps its saves in a folder named after the account: the short number at Steam, "default" elsewhere (Team Cherry's help page). Which version he had is not known yet.
- `Saves.rooms`: when a backup of another app is taken in, such a folder gets the name of the one this copy of the game wrote into last; never started here: "default", or the same number for a Steam copy. Only for Silksong so far.
- Tried on the Odin 3 Portal with a made-up GameHub zip through the pages: its files lie in "default" after Restore. App run 53044423853, all green.
- After an import the page showed only a date and "Restore", which was easy to miss: Import now puts the saves into the game right away (owner's word), and the saves from before stay as a backup. While the game runs, both say "Close the game first".

## 2026-12-31 — 0.8.7 (version code 47)
- App build 8644288d, run 53042696993; parts-a479345c. Text: docs/releases/0.8.7.md; README brought up to date with one new picture (a PlayStation 2 game with its own buttons).
- In it since 0.8.6: flicker on the Adreno 740 with frame generation and effects, small games fill the display, steady touch buttons, old consoles' own buttons sideways, the game's own log for every game, what a crawling game on Mali waits for, driver 20261231-r4 built in.
- Open: Silksong's 1x1 window (Xav's next log), Super Meat Boy 3D's DirectX 12 level and Darksiders Genesis (Delta's logs), blinking parts in Resident Evil 3 and flicker in Skyrim with PanVK drivers (dx, Void; both try zenithblue 27.0.0 next).

## 2026-12-31 — Flicker on an Adreno 740, the game's own logs, a one-pixel window, new driver in the app (fix/flicker-and-logs)
- **Flicker with frame generation and effects** (Alejandro, POCO with a Snapdragon 8 Gen 2, own ROM, GTA V): newer phone drivers for the Adreno 740 lay out compressed pictures in another way than Turnip does by itself. The tester had set `FD_DEV_FEATURES` for the game, but the app's own process, which does upscaling, effects and frame generation, never got it. `core/PackedPictures.kt` finds out which way the phone has (rule from DroidDeck's TpUbwcHint) and tells both; what the user writes himself counts more and now reaches the app, too. Not tried on such a phone yet.
- **Share log** had the game's own log (Player.log and so on) only for games started through Steam: it looked for the player "steamuser", the others are "xuser". Now all are looked at.
- **Silksong black** (Xav, Pocket FIT, GOG): the game makes a window of 1x1 at every start. Unity keeps its last size in the registry; `Registry.dropTiny()` drops one below 64 before the start. That this is his cause is a guess, his next log will tell: a small Unity 6000.0.10 program told to be 1x1 still came up at full size.
- **Driver 20261231-r4** is the one in the app; 0.8.6 still brought 20261228-r2, so an update went back to it until the app was online.
- Tried on the Odin 3 Portal (app run 53034240660, all green): a Unity program's Player.log comes along, a saved 1x1 is dropped and told in the log, DiRT Showdown as before. Backup: refs/backup/20261231/main-before-flicker-and-logs. Not released.

## 2026-12-31 — Small games fill the display, steady touch buttons, the log says why a game crawls (fix/slow-and-small, merged)
- Why: Skyrim (32-bit, DirectX 9) on a Mali-G57 (Void, Infinix X6711): one picture a second in play, menus at 200; its 640x480 window stood in the corner of the display; touch buttons "flickered like crazy" with keyboard and mouse. Issue #29 has small games, too.
- **Small games** (`Desktop::lone`, `fit_part`): a game much smaller than the desktop that is alone on it fills the display after a second, title bar outside; back at once when another window opens. Not on the bare desktop. `seen()` hands Android only what lies on the display, as it moves layers that begin outside back into it.
- **Touch buttons** (`Steady`): what is plugged in counts for three seconds after it was last seen. A guess at the cause, not confirmed by the tester.
- **Slow report:** `native/dgvk/src/slow.rs` (DG_WATCH=1, set by itself where Turnip is not used) writes every ten seconds what the calls into the driver took while fewer than eight pictures a second come; `Runner.slow()` looks at the game's threads after eight seconds below 5 pictures, three times at most (slow.txt).
- **What it told:** in Skyrim "present" took ~900 ms each time, inside the phone's own Mali driver (r32p1). With FristOneRR's PanVK v4.0.1 (DXVK 2.4.1) and DG_WAIT=1 the same scene runs at ~27, for 7 minutes. Which of the two it takes is open.
- Tried on the Odin 3 Portal: an own 640x480 test game fills the display and its waits are told right; Knights of the Old Republic and DiRT Showdown as before. App run of the branch 53006477054 green. Backup: refs/backup/20261231/main-before-slow-and-small. Not released.
- **Next:** offer the PanVK driver by one tap when a game crawls in the phone's Mali driver.

## 2026-12-31 — Old consoles have their own buttons sideways, too (main, 12:31 PM EST)
- Wish of a Mali tester (Telegram): a PlayStation 2 should show a triangle, not Y. `Kit.across` (retro/Upright.kt) arranges the sets of upright mode where a whole controller has its buttons; PlayStation's signs are drawn (`Control.SIGNS`), Super Nintendo, N64, GameCube and Dreamcast have their colours, the others white letters (upright as well).
- None lies on another at any size; layouts of the user's own, real controllers and PC games are as before.
- Device-proven on the Odin: PS2 (pressed: Start, D-pad, cross), PSP, SNES, Game Boy, GBA, Mega Drive, N64, Dreamcast. App run 53002175818, all green. Main before: refs/backup/20261231/main-before-retro-buttons.
- Lesson: the first build passed every test and still showed the old buttons, because the screen set its layout at the start by itself (RetroScreen.onCreate).

## 2026-12-31 — 0.8.6 (version code 46)
- App build e96d3177, run 52995239385, all green; parts-d330d29c. Text: docs/releases/0.8.6.md; README brought up to date with three new pictures.
- Tried as a test version on the Odin 3 Portal: update over 0.8.5, library, the recommended driver 20261231-r4 fetched by itself, Knights of the Old Republic and DiRT Showdown to their menus.
- Known: the shader builder crashes at the end of its parts with drivers 20261230-r4 and 20261231-r4 (tu_CreateGraphicsPipelines, NULL + 0x158); the games run, a few shaders are built later.

## 2026-12-31 — The question about controllers can be switched off (main, 10:24 AM EST)
- Third answer "Don't ask for any game" (`Settings.askKeys`); the way back is Settings > Controls > "Ask when a game has no controller support".
- With a real keyboard connected the question does not come (`PadAsk.keyboard`). Not remembered, so it comes once that is unplugged.
- All three device-proven on the Odin (keyboard simulated). App run 52989084319, all green. Main before: refs/backup/20261231/main-before-pad-ask-off.

## 2026-12-31 — Final Fantasy VII Rebirth on an Adreno 7xx: mesh shaders (fix/ff7-adreno7xx, merged)
- Why: the game built its shaders, then stood still or closed (FYZ, POCO with an Adreno 725, 0.8.3); the log has "vkCreateGraphicsPipelines Exception 0xc0000005" with every translator. In DroidDeck it runs.
- Cause: the game makes mesh pipelines without asking. Our Android driver shows mesh shaders only on an Adreno 8xx; without them vkd3d-proton gives such a pipeline no layout (state.c), and the driver crashes on it. Reproduced on a Pocket FIT (Adreno 750) and an Odin 3 with a small test program.
- Built: Banners-Turnip A8xx 877f7d08 turns mesh shaders and wave32 on for an Adreno 7xx with TU_A7XX_DX12U=1 (AIO, from the release after v27.0.0-20261231-r3 on). The game's rule sets that (f384c2a3); older drivers do not know it and stay as they were.
- Test program on the Pocket FIT with the new driver: mesh shaders draw right with the switch, as before without it. The game itself NOT tried; the tester has Banners-AIO-FF7-test-6bec1088.zip.
- App run 52985244890 green. Backup: refs/backup/20261231/main-before-ff7-adreno7xx. Not released. **Next:** the tester's answer; online/recommended.json has to name a driver that has the switch (now 20261230-r4, without).
- 10:40 AM EST: Banners-Turnip v27.0.0-20261231-r4 knows the game by its name (ff7rebirth*.exe), so 0.8.5 needs no variable. It is the recommended driver now (online/recommended.json; the Linux one stays at 20261230-r4). Tried on the Odin 3, as the app fetches it: DiRT Showdown and Horizon Zero Dawn to their menus, Noita; no chip faults. Pocket FIT: mesh shaders only for that name or with the variable at 1. Way back: the old lines.
## 2026-12-31 — KOTOR's black world, controller layouts, "Switch to" (main, 10:05 AM EST)
- Knights of the Old Republic 1 + 2: with the game's own "Frame Buffer Effects" only menus and texts were seen. `core/OwnOptions.kt` sets `Frame Buffer=0` once; what the player changes later stays. KOTOR 1 device-proven on the Odin, KOTOR 2 not tried.
- `PadMap.made`: a layout "For this game" for both (walk, camera with the right mouse button, talks and menus). Proven with a simulated controller from the main menu to the first room.
- `PadAsk`: before a game without controller support starts, the buttons as keys are offered once. Only where the store's page is certain and tells about controllers (Steam, GOG). "Buttons as keys" stands at the top of Controls.
- Tasks: "Switch to" (#34), also for a covered or minimised window. Console windows have none (they belong to conhost).
- App run 52986501391, all green; parts-d330d29c. Main before: refs/backup/20261231/main-before-pad-layouts.
- Open: a click on a covered window does not raise it (Wine: a window that is its program's active one stays where it is; `pActivateWindow` is not used by our display part). KOTOR stays black after being minimised, its own weakness.

## 2026-12-31 — Hades and other games that try a graphics device no longer close on Mali (fix/mali-first-device, merged)
- Why: Hades closed after 6 s without a picture on a Mali-G57 (Void, Infinix X6711, 0.8.3). All logs end inside vkDestroyDevice, most with "FORTIFY: pthread_mutex_lock called on a destroyed mutex".
- Cause: the shaders that convert PC textures are built ahead on a thread of their own, with our pipeline cache. When a device went away the cache was destroyed first and the thread was waited for afterwards. A game that makes a device to try and drops it at once hits that every time. Only where textures are converted (Mali and the like).
- Built (bd87ff4e): the thread stops before the cache goes; the cache belongs to the newest device only, an older one that still lives neither uses nor destroys it; saving and destroying it shut each other out.
- Proven with a new test (a_device_can_go_at_once, DG_CHIP=1) on an Odin 3's own driver, conversion switched on: old code died with the tester's exact words 6 of 6 times, new code 0 of 6, 51 devices each. NOT tried on a Mali phone or with Hades itself; the tester's app is DirectGames-Ludashi-Hades-test-bd87ff4e.apk.
- App run 52982591778 green. Backup: refs/backup/20261231/main-before-mali-first-device. Not released. **Next:** the tester's answer.

## 2026-12-31 — Two testers' games: SDL 3 on Mali, Windows' usual fonts (feat/sdl-clip, feat/windows-fonts; merged)

- **Why:** Fields of Mistria ended without a picture on a Mali-G610 (BigBlackClark0318); Dead Frontier 2 answered every e-mail address with "must be between 3 and 255 characters long" (Odonic).
- **SDL 3 (bc6b1760, feat/sdl-clip):** SDL's graphics part turns down a driver without clip distances, newer ones also one that cannot write from the vertex stage. That Mali driver has neither. Programs that name themselves "SDLGPU" are now told both are there, and the driver is not asked for them (native/dgvk/src/sdl.rs).
  - Proven on the Red Magic with a driver made to look so (tmp/sdl-proof) and a small test program: without the fix SDL 3.2.0 and 3.4.22 find no device and the app says "The game ended before it showed a picture"; with it both show all 200 pictures. NOT tried on a Mali phone; a shader that really uses clip distances is not covered.
- **Fonts (92ae07eb, feat/windows-fonts, has the other fix too):** the game puts each letter into a hidden text field and measures it; without Arial all are nothing wide, and it shows the message about the length. Every game's Windows now has Arial, Times New Roman and Courier New: the Liberation fonts 2.1.5 under those names (pack/fonts.py), as in Proton. A font the game brought stays. The app grows by about 2.3 MB.
  - Proven on the Red Magic with Dead Frontier 2: the same typed text gave the old message in 0.8.5 and "The email you have entered is not valid" with the fonts, which is right for "abcdef". A real sign-in was not tried.
- **CI:** app 52971877132, 52975050936, joined with main 52979028371 green; the joined app tried again on the Red Magic (same right answer from Dead Frontier 2). Backup: refs/backup/20261231/main-before-windows-fonts. Not released. **Next:** both testers' answers.

## 2026-12-31 — KOTOR 1 and 2 have a picture; games that hide themselves are helped once (feat/old-directdraw, merged)
- Why: issue #13, KOTOR runs (120 to 600 pictures a second) and nothing is to be seen. The owner has KOTOR 1 on an Odin 3: the same, in Bannerlator too.
- Cause (WINEDEBUG=+win,+message): the films are shown with DirectDraw on a thread of their own and never reach the screen. The game's new main window takes the foreground while a film starts; the film player keeps "not active" and posts WM_ACTIVATEAPP(0) to the main window when it ends; the game calls ShowWindow(SW_MINIMIZE), and there is no taskbar to bring it back.
- cnc-ddraw as DirectDraw wrapper cures it (3 of 3), D7VK and dd7to9 do not. The first film (LucasArts, 8 s) then has sound but no picture, as the screen already has its size and the game does not set it: `fake_mode=640x480x16` for swkotor and swkotor2 in ddraw.ini.
- Built: DirectX.needed (both games get it by themselves, the user's own choice counts more), DirectX.told (the ini lines), a count of pictures of hidden windows in dgscreen. A 32-bit game that draws into a hidden window for 4 s before its first picture is started once more with cnc-ddraw, and keeps it (cache/ddraw.txt). Loading screen: no 0.8 s wait when the last start built fewer than 40 shaders, the full bar stands 0.1 s instead of 0.25.
- App run 52973150890 (a0a9ebad) all green. Odin 3 Portal: KOTOR without any setting shows all three films and the menu; a renamed copy the app does not know is started again by itself and gets to the menu; DiRT Showdown, Noita and AIO start as before. KOTOR 2 not tried (no copy); playing beyond the menu not tried.
- Backup: refs/backup/20261231/main-before-old-directdraw. Not released.

## 2026-12-31 — Pull requests #35, #36, #37 merged (all by poyrazmuhasebe)
- #35 Slay the Spire 2: .NET without its guard for new code, and Vulkan (issue #33). #36 tiles keep their column, late Retro sound is dropped at once (#22). #37 "Add to home screen" (#30); other apps may start a game of the library by its id, wanted for frontends (#25).
- Joined build 890988ad, app run 52962642395 green, same tree as main 47e5a880. Odin 3 Portal: recomps grid four rows down and three up in one column; PLAY with the app closed starts the game, with another one running that one comes back; Retro (Master System) with 2x and back: "0 times too much". Not tried: Android's own question where to put the icon.
- Issues #20, #24, #30, #33 closed. Open and looked at: #13 KOTOR 2, our screen part takes its window for hidden (runs at 122 a second, nothing shown); likely the same root as #34 (a minimized window never comes back).
- Backup: refs/backup/20261231/main-before-pr35-37. Not released.

## 2026-12-31 — Saves for Mac games can be imported (fix/mac-saves, merged)
- Why: K2BP could not import a Cyberpunk 2077 save (Mac version) exported from the standalone Machlator app. The import only knew Windows folders: a Mac's file held "no saves", a Windows save went where a Mac game never looks.
- Built: core/MacSaves.kt. A Mac's own folders; Machlator's export (home/... with manifest.json); saves of the Windows version by Steam's public cloud rules for Cyberpunk and Hades, for other games by the folders the game has already made. Never into another save's folder. "Export for Bannerlator" is not offered for Mac games. One new text in all languages.
- App run 52960173407 (0f9fc95c) all green. Odin 3 Portal, 45d6c7f5, DEFCON: a Mac's file and one with Windows folders both landed in the right place through the Saves page. Machlator's export: tests only. Cyberpunk itself not tried here; K2BP gets a test app.
- Also: the tester with Control (translator fix, below) confirmed at 6:55 AM that it works.
- Backup: refs/backup/20261231/main-before-mac-saves. Not released.

## 2026-12-31 — Translator: games no longer close while translated code is kept (feat/translator-fix, merged)
- Why: Control (Windows) closed in its display settings for a tester (OnePlus, Adreno 830, 0.8.5). wine.log: "unwind made no progress at pc 5ffbb971e8" = FEX 2612, DiskCache::Store, right after a memcpy.
- Cause: a piece of translated code is kept together with the PC code it was made from. FEX copied that from its first to its last byte, so also a page in between that the program had closed. Own test (a jump over such a page): crash with the same words with FEX 2612, none with FEX_DISKCACHE=0, none with the new one.
- Built: FEX 2612.1 with DroidDeck's changes (translator.yml, run 52655351883; the fix itself is 0039 by Dmage22 and 0047 by maxjivi05) instead of the PPA build of 2612. pack/parts.json, parts-20438246. No ARMv8.1 atomics in it, so older processors keep working.
- App run 52954908221 green (1cb37263). Odin 3 Portal: the update puts the new part in and takes the old one away; DiRT Showdown (32-bit), Ninja Gaiden and Mewgenics (64-bit) start and draw (Mewgenics shows black for its first ~50 s, with the old translator, too). Own speed test: every step as fast as before; the old one hung in its second round, the new one not (cause not looked into).
- Games translate their code once more after the update. Control itself was not tried here; the tester gets a test app.
- Backup: refs/backup/20261231/main-before-translator-fix. Not released.

## 2026-12-30 10:15 PM EST — Hidden folders when a game is added (pull request #32, main, NOT released)
- Issue #24: the file picker left out everything whose name starts with a dot. Written by the helper in Discord on the owner's word, tried and merged on his word (10:12 PM).
- The pickers of Add game (games folder, .exe, Mac folder and .dmg) list such names after the others; every other picker leaves them out as before. The search in a games folder still goes past hidden folders inside it, so trash and caches do not turn up as games.
- On a REDMAGIC 12 Pro: a hidden folder and a hidden .exe are listed, a game was added from inside and started, a hidden folder as the games folder finds its game, the cover picker does not show .trash-storage. App run 52890496104 green (with feat/mac-better, which is not on main).

## 2026-12-30 10:03 PM EST — 0.8.5 RELEASED (Latest)
- Owner, 10:00 PM: "let's release 0.8.5 and keep this on the side for now". Tag v0.8.5 -> 9235eea2, release run 52890774727, 7 files, plain one 111,663,835 bytes, sha256 122f4d817bdd45746952e4eab878c8e238b526764f42ade147e9b0f3e38d4fba, code = ab2f14dd (app run 52878906961). Backup main-before-0.8.5-release = b9ceaf96.
- On the Odin at 10:04 PM: installed over the test version, engine 250e0c3-2 fetched by itself, DEFCON at 120 fps.
- On the side: feat/mac-a830 (large draws stay whole on an Adreno 830 with our driver, not measured; also the wait in HomeTest that failed twice), feat/mac-better (REDMAGIC: Control's own picture size fitted to the chosen one, 18 to about 50 fps there).
- Finished branches deleted, kept under refs/backup/20261230/branches/.

## 2026-12-30 8:40 PM EST — Older Mac games that use OpenGL draw right (main, NOT released)
- DEFCON's "legacy" (1.64) covered a corner and had no menu: the engine had no glu* functions, and a call to a missing one does nothing. Owner, 8:27 PM: this first.
- mac/2-opengl-utility.patch: gluOrtho2D, gluPerspective, gluLookAt, gluPickMatrix, gluProject, gluUnProject, gluBuild2DMipmaps, gluErrorString, gluGetString. Not there: quadrics (gluSphere ...), NURBS, tessellation. Engine 250e0c3-2 is online with its source, -1 stays.
- ab2f14dd, engine run 52878908423, app run 52878906961 green (5 of 5). The matrices were checked by a small program; on the Odin "legacy" shows menu, globe and lists at 120 fps, the newest DEFCON (Metal) is as before. No Intel game with OpenGL tried.

## 2026-12-30 8:24 PM EST — Mac games: Machlator 0.6.72 and games for Intel Macs; Steam games in another release (main, NOT released)
- Owner, 6:50 PM: "I want it stable and Intel, and better if we can make it"; 8:00 PM: the details page is to name Windows and Mac; 8:04 PM: a choice of Steam's older releases, the newest by default; 8:14 PM: "all on main if good".
- Engine 250e0c3 (0.6.72, holds all of the stable 0.6.53) + mac/1-depth-clip.patch (Unity may set its depth clip mode; one warning instead of 120 a second), counted by OURS in mac.yml. Online: Nightlies directgames-parts, mac-engine-250e0c3-1.tar.zst with its source beside it; 3e2fbc7 stays for older versions of the app.
- Intel programs are translated by AArchX (libocerz.so, LGPL-2.1), which is only in the process of such a game. Steam, GOG and Epic offer "Mac (Intel)"; 32 bit is told as "This Mac version is too old". Measured with core/MacSpeed (app_process), translated against the phone's own code: Odin 3 77 %, Retroid Duo 73 %, REDMAGIC 12 Pro 71 %, Pocket FIT 62 %. Keeping x86's order of memory costs the large cores nothing and the small ones up to four times, so such games keep off cores under 70 % of the fastest one's speed. A choice "Speed" was written, gained nothing and went again. Kept translations did not shorten Blasphemous's start (17 s both times).
- A game that leaves by itself is no longer "crashed" (ApplicationExitInfo), running out of memory is told, out of sight a Mac game is silent and stands still, the arrow starts where the game has its pointer, direct touch waits 60 ms between pointer and click (only tested without a device).
- Steam's releases (branches without a password): "Release" in the install sheet and in the game's options, kept as the option "branch", updates stay on it, one that is gone is told and not swapped. Own start programs of a release (betakey, commas or spaces) and BetaKey for SteamLite. Before a change the saves are backed up by hand's rules, so that backup is never thinned out.
- 23c1a103, app run 52877124484 green (5 of 5), signed without the engine as users get it. On the Odin: the engine was fetched by itself; DEFCON from the newest release to "legacy" and back in seconds, with a backup of its saves first, and "Update" kept it on "legacy"; DiRT Showdown on Banners-Turnip AIO 20261230-r4. Backup main-before-mac-intel = 2ce949a0.
- Open: a list of games with a Mac version, passwords for closed tests, GOG's older versions.
- Odin 3: Blasphemous (Intel) title 120, menu 60; Hades (Intel) 120 in the House of Hades, GPU 26 %, CPU 22 %; DEFCON (ARM) 120. Leaving and coming back, quitting, Steam online. No fight, no GOG or Epic Mac game, no other phone yet.

## 2026-12-30 6:57 PM EST — The controller on the second screen can be changed (feat/second-pad-layout, main)
- Why: IIIap, 5:50 PM: "all seems good. if touch controls would be configurable, you can get a cookie"; before, about the stick: "i meant only stick". Owner, 6:42 PM: yes, for 0.8.5.
- A pencil on that page opens what the buttons over the game have as well: choose a layout, make an own one, edit, get, share, delete (LayoutLines, LayoutEditor). One for all games (Settings.padLayout). "One large stick" is ready to take, a new text in all languages.
- 0d6713b4, app run 52864356264 green, signed test app run 52864985399. On a Retroid Pocket Duo, with its own controller connected: the large stick reaches the game all the way to both sides and back; Y dragged, L3 deleted, the left stick at 250 %, all of it there after a new start. No crash.
- Not tried: old consoles, streams, a second screen held upright.

## 2026-12-30 6:07 PM EST — Recommended drivers without a new version of the app (main, version 0.8.5, NOT released)
- Owner, 5:35 PM: a recommended driver "that auto updates if we choose any time", as SteamLite does; 5:44 PM: the Linux driver of anti-cheat games alone, too; 6:05 PM: "merge to main".
- online/recommended.json on main is read when the app opens, at most hourly (core/Recommended.kt). `driver`: fetched at once, for who leaves the choice to us. `linuxDriver`: fetched right before a game with Easy Anti-Cheat (DG_DRIVER points to it). `linux`: the whole package, only when more changes. Only files from github.com/The412Banner, with size and sha256; `app` = lowest version code. Putting old lines back is the way back; a new version of the app begins with its own parts.
- Rule (owner, 5:47 PM): changed only by hand, after a test on a device, never by each release of the driver.
- 5c3ce0a7, run green (5 of 5). On the Odin at 6:05 PM the app fetched Banners-Turnip AIO 20261230-r4 by itself, the file is the one of the release. NOT tried yet: the Linux driver before Halo, a game on the new driver.
- Halo Infinite still freezes now and then. The first idea, interruptions by other apps, was wrong: with them really blocked (CP_SCOPE_CNTL; the kernel ignores the style 0.8.4 asked for) 7 of 7 map loads and one match of the owner's ran, and one match stopped after 30 s with "CP DDE BR opcode error", at a list of generated commands (Mesa MR 46204). Being looked into.
- Package 4 (linux-4.tar.zst) is online but not used: it differs from 3 only in the driver.

## 2026-12-30 5:30 PM EST — The second screen, after a tester's wishes (main since 6:12 PM, not released)
- Why: IIIap (Retroid Pocket Duo) tried 0.8.3's second screen; owner, 4:56 PM: make these, test, show pictures.
- Bug seen on 0.8.4 on a real Duo: in a button's sheet ‹ or ›, then ✕: the sheet is gone, its picture stays. Nothing in it was selected any more, so Android drew nothing anew. `Sheets` tells the view now.
- Own choice for each game (GameEntry.second, Retro: game or console), "As in the app" follows Settings > Games > Second screen. Pages at the top. Touchpad without the two mouse buttons, larger; its keyboard sign puts the keys away. play/Board.kt: 19 more languages, letters no American keyboard has go as text. The controller's page is there beside a real controller, too.
- 6841545b, app run 52850791248 green, signed test app run 52851461389. On the Duo: the bug's steps in four ways, "Привет Grüße" typed in Windows' Notepad, the touch stick all the way and back with its own controller connected, off in general and on for one game, the pointer. No crash.
- Not tried: Mac games, old consoles, a television, Arabic and the other languages in a game.

## 2026-12-30 3:38 PM EST — 0.8.4 RELEASED (Latest)
- Owner, 3:36 PM: "release". Tag v0.8.4 -> ac904a1f, release run 52835189302, 7 files, plain one 111,622,875 bytes, sha256 909c1a2efc7d25f33f8d688000f0a593489ca868572677d3ffdf97a03799ce1f, byte for byte the build tried on the Odin (42db303a, run 52833059113). Backup main-before-0.8.4 = 70e946ad.
- Finished branches deleted, kept as refs/backup/20261230/branches/ (feat/halo-diag and test/steam-browser too, which were never meant for main).
- Owed: the Red Magic (it had the build whose storage page closed the app), Halo Infinite on another phone, moving a game installed from a store and playing it after.

## 2026-12-30 3:26 PM EST — 0.8.4 being made (feat/first-start)
- Owner, 3:11 PM: "1 yes release. 2 yes 3 yes" (release, a note about the first start, clean-up).
- The note (1fe70f0c): `= long start` in fixes.txt, for Halo Infinite. On the loading screen and over the black picture until a key or finger after 15 s, at most 4 minutes; once for each driver (cache/begun.txt). In all 33 languages. Seen on the Odin.
- Owner, 3:20 PM: the storage page closes the app on the Red Magic. The same on the Odin at 3:23 PM: ClassCastException, Integer and Long in one sorting (`sizes[id] ?: 0` in a comparison is an Integer). It happened as soon as some games had a known size and one did not. Fixed with a test (42db303a); what cannot be counted no longer takes the page away either. The page had only been looked at once, when all sizes were known.
- 42db303a, run 52833059113 green (5 of 5), INSTALLED on the Odin. 3:33 PM: a game's options first, then Storage (the case that ended the app), every page behind it, sideways and upright from a fresh start: no crash.
- Owner, 3:28 PM: "don't release yet". Text, README and pictures are ready on this branch.

## 2026-12-30 1:45 PM EST — Halo Infinite (Steam) from the download to a match, and shaders that are kept (main)
- Owner, 2026-12-30 1:29 PM: "set it up so this stuff just automatically works for a user if they download and try to play Halo Infinite from Steam". It has Easy Anti-Cheat, needs an Xbox sign-in and DirectX 12 features few games use. What it took, all by itself now:
  - Wine: lists that several threads add to (concrt140.dll), "no saved sign-ins" as an empty list (advapi32.dll), fonts where Windows has them, the way to the internet when Android's list can be read but leaves it out (nsiproxy, both engines), mouse and keyboard on the right desktop.
  - Xbox sign-in: the game shows Microsoft's page in Steam's own browser (ISteamHTMLSurface). SteamLite with an agent that starts Valve's steamwebhelper is a package of its own (steamlite-browser.json in winlator-contents, file in Nightlies' directgames-parts); only games that ask for the browser take it, so the others and Bannerlator keep theirs. The browser, 145 MB, comes from Valve.
  - FEX: ordinary memory for that browser (half a minute per page before).
  - Online it opens more than 32,768 things to wait for: fsync where the phone allows it, else Wine's server.
  - A picture its window fits in (1600x900), unless a larger one is set.
  - Driver (Banners-Turnip, feat/halo-infinite): VK_EXT_device_generated_commands for its indirect jobs; the driver's small buffers are used again; compute lanes in rows on every A8xx (its reflections glowed); other apps interrupt it only between its submissions (the chip hung while a match loaded).
- Easy Anti-Cheat package 3 (linuxpack run 52814882911, 135,705,890 bytes, sha256 a4ab694f...) holds all of it; the four files the app carried beside package 2 are gone from the app. Who has package 2 fetches 3 before the next such game.
- Shaders (feat/shaders): written down while a game plays, kept in one store for each driver, and drivers that make the same shaders share them. (Corrected 3:20 PM: FEX 2612.1 with DroidDeck's changes has only its recipe here, translator.yml; the app still brings FEX 2612.)
- On the Odin 3 Portal, 1:13 to 1:25 PM: a whole Firefight match with three other players and most of a second one, 28 to 36 pictures a second at 1080p.
- Halo looks for the chip in its own list and says at the first start that it is not supported. It sees an AMD Radeon RX 580 now (`= card` in fixes.txt; a card picked by hand counts more). 2:10 PM: a fresh Halo goes to its title without a question; without the rule the box comes back.
- On main 2:42 PM (d8af7de1, before 197f5ee7), the driver on A8xx (b3e213b5, practice run 52821123334 on the newest Mesa, 17 of 17). Brawlhalla with the ordinary SteamLite still goes online. NOT released.
- Open: in one of three runs one floor texture had a single size level full of coloured noise (with the rule 1 of 2, without 0 of 1), cause unknown. The first start is black for 4 to 5 minutes while Halo builds its shaders.

## 2026-12-30 11:27 AM EST — Storage: what takes how much, fewer save backups, games to another storage, tidier menus (main)
- Why: the app had taken 9.9 GB on the Odin (measured 2026-12-29), 1.6 GB of it save backups that were mostly caches of two games. Plan and mock-ups of 2026-12-29 8:42 PM; owner, 2026-12-30 9:56 AM: build it.
- Save backups (bf2a5553): two automatic ones for each game instead of five, without what a few games fetch again by themselves, named by exact place. At the first start the old automatic ones are thinned and made smaller once, each read back before it takes the old one's place. Those made by hand and those of removed games stay.
- Settings > Device > Storage and the same for one game (acf106ab): what games, app and backups take; clear saved code and shaders, clear backups, uninstall.
- An installed game to another storage: copied under another name, compared (names, sizes, the program whole, other files at start, middle and end), then named by the library, and only then the old copy is deleted. An interrupted move is put right at the next start. Links are never followed.
- Settings and a game's options have five tabs each, seldom used lines are folded (62940bd1).
- 33b18a39, run 52782313376 green (5 of 5). NOT tried on a device yet: a real move to and from a card, a store game after a move, the thinning with real backups. Games added by hand show their size only.

## 2026-12-30 12:35 PM EST — Fixes by BannerBot (main)
- Why: the owner wants to tell BannerBot in Discord to write a fix and hand the person a test build, only on his own word. It pushes bot/..., bot-fix.yml opens a draft pull request and builds all seven apps, signed like a release.
- .github/bot-fix-check.sh (taken from main): only plain source under app/src and native; build files, scripts, workflows, keys and binaries stop the run. Signing is a job of its own, without any code of the branch.
- app.yml can be called by it, with another version code. Other builds are unchanged.

## 2026-12-30 8:36 AM EST — Old packed parts are deleted by themselves (main)
- Why: 16 drafts among the releases, seen when signed in (owner: "bloated"). The public count never had them: 4,326 downloads are the app alone.
- 13 "Packed parts" drafts deleted at the owner's word, 8:32 AM: five nobody used, eight that only 0.6 to 0.8.1 name. Those versions cannot be packed anew without making their parts again; their APKs stay. Left: parts-9856e758 (main), parts-98e6d93d (feat/steam-browser), wine-headers-da03271e (media.yml).
- pack/drafts.sh + drafts.yml, once a day: a parts draft goes when no branch and not the newest release names it in pack/PARTS and it is older than 7 days. Anything not understood: nothing is deleted. A branch left behind keeps its parts.
- Tried with made-up lists (6 cases) and on GitHub, list only: run 52760880860.

## 2026-12-29 7:43 PM EST — "Steam offline" in games with Easy Anti-Cheat: the cause (main)
- VRChat reaches Steam on Pro Rat's phone as well, so it is not the phone. The Wine for Easy Anti-Cheat says it itself (kernelbase/process.c, d234818b): the starter of Easy Anti-Cheat starts the game past Windows, "so env vars set on the PE side will be lost". Our Steam is a Windows program and sets SteamAppId there; Valve's on Linux sets it for all of Wine. Without it steam_api says "No appID found", the game shows "Steam offline", and Steam takes the starter off its list and never adds the game: his log exactly. VRChat brings its own number.
- EasyAntiCheat.steam(): SteamAppId, SteamGameId and SteamOverlayGameId for the whole of that Wine.
- 1b2056d1, run 52647195202 green. On the Odin with VRChat and the real Easy Anti-Cheat: the game's process had none of them before and has them now; it still connects to Steam. Pro Rat, 8:01 PM: "Now works", Dead by Daylight in its main menu under his name, and Steam's log has the game now. Owner, 8:04 PM: merge. Backup main-before-game-logs. Owed: a match; games of EA and Ubisoft with Easy Anti-Cheat may lose something at the same place (not looked at).
- "Share log" also names the files a game has written (game-files.txt) and the Steam parts it brings, and has Steam's logs of a start that Android ended.

## 2026-12-29 7:15 PM EST — A game's own logs in "Share log" (main)
- Why: Dead by Daylight on a Galaxy S25 (Pro Rat) says "Steam offline" although Steam stays signed in with 0.8.2. The game never asks Steam: steam-gameprocess.log names only its starter. A program of our own that asks what a game asks (signed in? tickets?) gets every answer in the Wine for Easy Anti-Cheat, and VRChat (Steam and Easy Anti-Cheat) connects on the Odin. So it is the game or the strict phone; its own log should tell, and the tester did not find it.
- core/GameLogs.kt: after a game, or when its logs are packed, the newest logs from the user's folders (Unreal, Unity, the start of Easy Anti-Cheat) and from mod loaders beside the game come along as game-*.log: at most 8, 3 MB each, plain text only, no links. Scrub takes out names, players' numbers, keys.
- The log and the options said "Box64" for games with Easy Anti-Cheat; it is FEX.
- a856686a, run 52642873730 green. Shown on the Odin with VRChat: both logs there, the user's name and number gone, "initialized Steam connection" readable.

## 2026-12-29 5:27 PM EST — 0.8.3 RELEASED (Latest)
- Tag v0.8.3 -> 3b69031a, release run 52627003813, 7 files, plain one 110,172,812 bytes, sha256 a62954301aa4bd0da350b32c383bda4d6fc86022f330c6f4680c8f0e2ac32d7f. Installed on the Odin, hash as on GitHub.
- Owner, 5:15 PM: "release 0.8.3". Version 43 = 16f40b7d, app run 52625451407 green (5 of 5). Backup main-before-0.8.3. Code besides the number is dcb00b62, the build tried on the Odin and the Red Magic.
- Text docs/releases/0.8.3.md, README, five new pictures (two-screens, play-pages, ds-two, steam-beside, upright), taken on hidden displays of the Odin.
- Not in the text, still owed: a real Thor, Duo, screen attachment and 4:3 handheld; friends and achievements with an account on the second screen; a phone turned by hand (Auto). A library on two screens was drawn and put aside (owner, 5:14 PM).

## 2026-12-29 5:00 PM EST — Playing from the other screen: big buttons, touchpad and keyboard, a controller (main)
- Owner's mock-ups 3 and 4 of 2:09 PM ("I want it all"). Three more pages there; `Beside.pages` says which a game has.
- Big buttons (play/Deck.kt, ui/DeckPages.kt), for PC and Mac games: up to 20, each with an action (keys, mouse, controller, several at once), an own label and one of the built-in pictures; the pencil changes, adds, moves and deletes them. Kept with the game (`deck`); the first nine are keys many games use. Held as long as the finger is on them.
- Touchpad and keyboard: letters, "123" for numbers, signs and arrows; Shift and Ctrl stay for one key; a key that is held goes on typing.
- Controller, only while none is connected: comes by itself when the game is on a television, where the buttons on the screen are no use. So a phone alone is enough to play there. All kinds of games.
- The controller for touch takes its measure from the width on nearly square screens now (`controls`), there the small buttons lay on the sticks.
- Shown on two hidden displays (Odin, Windows' Notepad): typed a line with a capital letter, Enter, a held key, moved the pointer, pressed big buttons.

## 2026-12-29 4:40 PM EST — Steam and GOG on the second screen (main)
- Why: owner, 4:13 PM, after mock-ups: "go ahead, steam and gog games". Friends, guides and achievements were only one tab of the menu there.
- A button of its own in the second screen's bar for games from Steam and GOG (`SecondPage.STORE`, ui/SteamPages.kt `StoreBeside`). At the top the guide read last ("Go on where you stopped"), below it friends (how many are online), achievements (how many are earned), guides. GOG: friends and achievements only.
- A guide remembers how far it was read, also after leaving the page and after a new start of the game (the newest 30, core/Settings.kt `guide`), and the size of its letters (A-, A+), in the menu without a second screen as well.
- 1f093a02 on top of feat/ds-two (74dccb6a), run 52615468750 green, three new tests (StoreBesideTest).
- Shown on two hidden displays of the Red Magic (1280x720 and 1240x1080) with the test program entered as a Steam game: list of guides, one guide read, letters bigger with the place kept, away to the numbers and back, the game started again: same guide, same place. Without an account friends and achievements say "Sign in to Steam again".
- Joint build with Nintendo DS caf1f6b0 (run 52618928653 green) installed on the Odin and the Red Magic. Owner, 4:49 PM: "merge". Backup main-before-steam-beside.
- Owed: friends and achievements with an account on a second screen, a GOG game there.

## 2026-12-29 4:20 PM EST — Nintendo DS on two displays, 4:3 and 16:9 in the menu (main)
- Owner, 3:58 PM: "merge and make ds"; 4:07 PM: an aspect ratio in the in-game menu, as in portrait.
- native/retro: a second window (`Retro.other`) and the order SPLIT: the engine goes on drawing both screens as one tall picture, and each window gets its half. Only the first window waits for its display. Upscaling and frame generation count for the upper screen.
- RetroScreen `share()`: while the other screen shows the page "DS" (the first one for this console, kept with it) the engine is told to put both screens one above the other without a gap, whatever the user has chosen for one display; that comes back afterwards. The lower screen takes the finger as the stylus. On a built-in second screen the lower one lies there; on an attachment or a television the upper one does; swapping turns that round and is remembered for the DS alone. melonDS DS and DeSmuME.
- Shown on two hidden displays (Odin, Mario Kart DS): race and map, a touch on the lower screen, numbers and back, swapped both ways, 59.8 FPS.
- Shape has 4:3 and 16:9 for PC and Mac games: the view takes that shape and the picture fills it, at once and in every game, a little stretched. Undistorted comes from Picture size, which is in the menu now, too, and counts from the next start.
- Owner on the Odin (212b8a23): DiRT upright in 4:3 "works fine" (4:34 PM), a DS game "works right" (4:35 PM). Merged then, backup main-before-ds-two.
- Owed: DeSmuME on two displays, a real Duo or Thor.

## 2026-12-29 3:50 PM EST — The second screen everywhere, PC games in portrait, 4:3 handhelds (main)
- Owner, 3:22 PM: old consoles, Mac games and streams on the second screen as well, and PC games in portrait.
- play/PlayScreen.kt: the base of all four screens with a running game (second screen, HUD, whose keys they are, the display's modes). ui: `Beside` is what the other screen asks of a game, `MenuFrame` the one frame of all menus. Old consoles: the first switch is the speed instead of the frame limit. On a television the buttons on the screen stay away, nobody can touch them there.
- PC games upright (Options > Picture > Orientation, Settings > Game orientation, or in the running game): the picture at the top, below it a whole controller (retro/Upright.kt, `pc`) or a touchpad with mouse buttons, six keys and the way to the phone's keyboard (play/Controls.kt, `keysUp`); a button there goes back to the controller. Own layout and HUD place upright are kept apart from the wide ones. Mock-ups: owner, 3:00 PM ("all 3").
- "Recommended" picture size: 1024x768 instead of 1280x720 upright and on displays about as high as wide (below 1.42:1): Retroid Pocket Classic 1240x1080, Anbernic RG 406V 960x720, RG 477V 1280x960, AYANEO Pocket Vert 1600x1440. Those have their buttons below the display and show pictures across; portrait is not for them.
- Shown on hidden displays (Odin: upright 720x1280, 4:3 960x720, Super Mario World on two; Red Magic: DEFCON for Mac on two): both kinds of buttons, the switch between them, the pointer, the menu below the picture, swapping, a screen taken away while the game is on it. All 60 FPS as before.
- Owed: a stream on two screens, a phone turned by hand (Auto), a real 4:3 handheld, the layout editor upright. Next: Nintendo DS on both screens.

## 2026-12-29 3:15 PM EST — A second screen: AYN Thor, Retroid Pocket Duo, the attachment for handhelds (main)
- Why: owner, 2:09 and 2:19 PM: six mock-ups ("I want it all but yes 1 and 2 for starters"), and it has to work with Retroid's screen attachment, too.
- play/SecondScreen.kt: a window on the other display that never takes the keys, so the controller stays with the game. Everything of the game's picture (`stage`: surface, buttons, HUD) goes over as a whole when the two are swapped, also while the game runs. ui/SecondPanel.kt: the numbers with four quick switches (a long touch opens the menu there), the menu, swap, and dark until touched. The controller's menu button opens the menu on that screen; keys are handed over.
- Which screen: one that is built in, or an external one while an external touch panel is connected (the attachment is that to Android). A television goes on mirroring unless Game > Second screen is "On". Swapped is remembered separately for a built-in and a plugged-in one. A screen that comes or goes in a running game is noticed; the game comes back to the first one.
- A sheet cannot have a window of its own on such a screen (Android refuses it); there it lies inside the panel (`Floor` in ui/Glass.kt).
- Shown on two hidden displays of the Red Magic with the test program: numbers, menu by touch and by keys, a sheet, swapping, taking the screen away and bringing it back. First pictures: the HUD hung over the edge of the smaller screen; fixed.
- Owner, 3:19 PM: "it all works" (227900d0, Odin on his TV; seen in his photos and video: DiRT Showdown, swapped, Rocket League played on the TV with the Odin's buttons, cable pulled, the game back on the Odin about a second later). Owner, 3:22 PM: merge. Backup main-before-second-screen.
- Owed: a Duo, a Thor, the attachment itself. Not yet there: Retro, Mac games and streams on two screens; own buttons, touchpad and keyboard, library, Nintendo DS on both screens (mock-ups 3 to 6).

## 2026-12-29 2:30 PM EST — Old consoles with the phone held upright (main)
- Why: asked for by iamTooShaar (Discord, 1:28 PM), who thinks of a GameSir Pocket Taco, a controller on the lower half of an upright phone. Owner: yes, 2:06 PM.
- Orientation (Auto, Landscape, Portrait; landscape as before without a choice) for a game or its console, in the menu (Picture) and in a console's settings. Upright the picture lies at the top under the camera, the buttons below it: only the console's own, under their names there (retro/Upright.kt; names from the engines' lists). Without buttons (a controller) nothing is kept free for them. An own layout, the buttons' and the HUD's place are kept apart from those for landscape. The menu lies at the bottom, the picture stays in view.
- The screen starts as the app is held ("behind") and turns from there; fixed to landscape in the manifest it stayed letterboxed on a display that cannot turn.
- Found on the way: with the buttons shown a finger on the picture went nowhere (`Touch` without a receiver), so the DS had no touch then, in landscape either. OnScreen.direct.
- Shown on the Odin, hidden display of 720x1560 (cb492120, run 52594899916 green): Super Mario World (Start works, menu), New Super Mario Bros. DS (a touch on "Options" opens it), 60 pictures a second. With cfad6d02 (run 52595983952 green; the HUD lies below the picture where there is room): Tekken 3 upright with upscaling and WFG, turned to landscape from the menu in the middle of it, the game went on, no crash. The owner played it upright on the Odin (Super Mario World and a DS game, 2:38 PM): works; merged on his word, 2:55 PM. NOT tried: a phone turned by hand (Auto), a real controller, the layout editor upright.

## 2026-12-29 1:56 PM EST — 0.8.2 RELEASED (Latest)
- Tag v0.8.2 -> d4054ff0, release run 52590238998, app run 52589027966 (97b0ea41, version 42), 7 files, plain one 110,049,428 bytes. Text docs/releases/0.8.2.md. Backup main-before-0.8.2.
- Next: portrait for old consoles (owner: after 0.8.2 or not, open), answer issue #20 and look at its Street Fighter IV log, testers' answers.

## 2026-12-29 1:48 PM EST — 0.8.2 (owner, 1:45 PM: "push 0.8.2")
- main 6f7219e5 with version 42 / 0.8.2 (97b0ea41), app run 52589027966. Its first try had one failed test, `ports to Android are found, explained and offered[tall]`: IllegalArgumentException at its last picture, HomeTest.kt:144. Only the version differs from a0857608, where it passed (run 52586605209), so the job was run again: green. OPEN: the test can fail by chance, find out why.
- Release text docs/releases/0.8.2.md, README with four new pictures from the Odin (Retro shelf, a console's driver, buttons as keys, Share log).
- Owed by testers: Dead by Daylight past "Steam offline" (Galaxy S25), a Xiaomi with chosen cores, Albion Online, a PlayStation 2 game with only sound.

## 2026-12-29 1:40 PM EST — The list of games survives a reboot (#21 by poyrazmuhasebe, with repairs; feat/library-safe)
- Why (#20): a device went off after a crash, and all added games were gone from the list. library.json was not forced onto the disk; an unreadable one counted as "no games", and the clean-up could then take the other games' Windows folders.
- #21: synced before it takes the old one's place, a copy (.bak), and a mark (.lost) that stops the clean-up.
- Shown on the Odin (a0857608, run 52586605209 green): library.json emptied by hand, the app shows all games out of the copy; after a game's start the list is whole again (20 of 20), no game folder touched. The reboot itself was not repeated.
- Repaired on top, from the two reviews: one change at a time across the app's processes (library.json.lock; a Mac game has its own process), so its new error cannot end a Mac game; one wait for the disk instead of four (1-2 ms here); the message is one that is translated.

## 2026-12-29 12:12 PM EST — Steam stays signed in when a game's starter ends (fix/steam-stays, not merged)
- Why: Dead by Daylight on the S25 comes up now (60 fps, title), and says "Steam offline". His log: signed in at 11:53:23, DeadByDaylight.exe (Easy Anti-Cheat's starter) started at :30 and ended at :37 after it had started the real program, SteamLite signed out at :39 because the program it watches was gone.
- SteamLite can already wait for more programs (WN_STEAM_LAUNCH_CHAIN, made for EA's app). It gets the names of the game's other programs, no installers and helpers; its throwing away of old EA licences is switched off with it.
- For every Steam game with a starter, not only Easy Anti-Cheat.
- Shown on the Odin with a test starter in Brawlhalla's place (put back, hash checked): 0.8.1 signs out while the second program runs; 331673fc (CI 52570685565 green) stays signed in and signs out about two seconds after it has ended. Owed: Dead by Daylight itself on the S25.

## 2026-12-29 12:02 PM EST — "Share log" in the menu of each game (feat/share-log, not merged)
- Why: testers zip the log folder by hand and send an old one. PC games had it only under Settings > Logs and on the page after a problem; Retro games have it in their menu.
- Options > Game > Share log, above Uninstall, for PC and Mac games; it is there once the game has been started. Retro uses the same line now.

## 2026-12-29 11:10 AM EST — DirectX files for ARM stay out of Wines made of PC programs (fix/arm-directx, not merged)
- Why: the tester with the S25 (Dead by Daylight, Easy Anti-Cheat) had picked DXVK v3.2.1-gplasync-arm64ec-a7345f71 and VKD3D arm64ec-3.2-f5210c14. In the x86-64 Wine Steam's part ended the moment it loaded dxgi.dll ("invalid frame", 2 of 2 starts).
- ARM64EC files say x86-64 of themselves. ExeInfo.arm() reads CHPEMetadataPointer in their load configuration; checked on both of his files and their PC versions.
- Shown on the Odin with his two files: before, the same line in the log and the same end; after, Steam and Goose Goose Duck start.
- Components.directX(): in a Wine made of PC programs the app's own DXVK/VKD3D comes instead; the log names what was not used.
- The wait at Steam's start (fix/eac-network) is still to be shown on his phone.

## 2026-12-29 10:55 AM EST — A phone that refuses the choice of cores starts the game all the same (fix/cores-refused, not merged)
- Why: a POCO (Xiaomi 23122PCD1G, Adreno 710, Android 16, 0.8.0) with "Cores: 4–7": "taskset: failed to set pid 31683's affinity: Operation not permitted", ended after 1 s, a log of 69 bytes. The game was started through taskset, and that ends when it is refused, so Wine never ran.
- Fix: Cores.before() asks for the cores first and starts the game either way. Tried on the Odin with a mask that is refused: starts on all cores; with a good one: only on those. Not tried on such a Xiaomi.
- Until then: Cores > all of them.

## 2026-12-29 10:10 AM EST — Steam games with Easy Anti-Cheat waited for ever on strict phones (fix/eac-network, not merged)
- Why: Dead by Daylight on a Galaxy S25 (0.8.0): Steam's part starts, then nothing, 0 frames. The Odin does not show it, its Android does not enforce the rules.
- Cause, shown on the Red Magic (enforcing) as an ordinary app: the Linux Wine still had the original nsiproxy.so. Android refuses if_nameindex() and glibc's getifaddrs() (both give their netlink socket an address), Wine's driver breaks down in the request, and whoever asked for the network cards waits for ever. The same as NecroDancer on 2026-12-25; that fix only went into the app's other Wines.
- Built (6fe26ad4): native/fexlinux/addresses.c (asks without that address, card numbers on a network socket), wine/fixes.py in fexwine.yml (run 52546264276), the file as an asset, EasyAntiCheat.renew puts it into the fetched package. No new download.
- Proof: small program with GetAdaptersAddresses, GetBestInterfaceEx, GetIfTable on the Red Magic: old file never returns, new one returns 2 of 2, same card address both times. App run 52546739711 green; on the Odin Steam and Goose Goose Duck start in this Wine with the new file.
- Not proven: a whole Steam start on a strict phone (the Red Magic is signed out of Steam there). Next: the tester with the S25.

## 2026-12-29 9:28 AM EST — Pull requests #17, #18, #19 merged (main)
- All by poyrazmuhasebe, read line by line, Claude's review "ready", owner: yes. #17: the arrow in Mac games shows when a stick or the gyro moves the pointer, "Buttons as keys" is gone from Retro. #18: a stopped copy counts only what is missing (the leftover of #9). #19: fixes for single games also by the Steam number the art finder knows (Arcanum, Far Cry 2 from GOG).
- Tested together with this morning's Retro work before main. Backup main-before-pr17-19. NOT device-tested.
- Open on GitHub: issues #1, #4, #8, #13. Release 0.8.2: not yet (owner, 9:26 AM).

## 2026-12-29 9:24 AM EST — Merged: all of this morning's Retro work (main)
- feat/retro-drivers with feat/retro-shelf, feat/retro-logs, fix/back-closes-menu and fix/ps2-blending in it; owner: "works well. merge it" (Odin, build ebd16537, run 52538470232). Backup main-before-retro-drivers.
- Retro shelf: FYZ's wish (Telegram): the chosen console large behind the page, all consoles in a row; the button "Layout" on the Retro page switches, the page of tiles stays the standard. Own cover and background for each console (Settings > Art). Drawings in 900 pixels, from the theme Systematic.
- Retro logs lie in logs/Retro/<console>/<game>; engine.log says after 3, 10, 20 ... seconds whether the picture is black and whether there is sound; info.txt has the file, engine, driver and BIOS. Share log in the menu and in a game's options. For Andy Tran's PlayStation 2 with only sound (his log is still to come).
- Back closed the menu of a Windows game and opened it again: proven right on the Red Magic (menu, game, menu, game).
- For the next release: README (Retro section, table of what works, pictures of the shelf and the driver choice), release text.

## 2026-12-29 9:12 AM EST — A graphics driver for every console that can use one (main)
- Owner, 8:51 and 8:53 AM: each system should have a driver choice as PC games have: ours recommended, the phone's own, installed ones, import. Owner on PS2 with our Turnip (cdda55f4): "much better".
- PS1 (SwanStation), PS2 (LRPS2, ARMSX2), PSP, GameCube, Wii, Dreamcast: Engine tab > Graphics driver, the same picker as for PC games (`PartPick`, `AddComponent`). Without a choice ours on Adreno 6xx and newer; with "Phone's own" the engines draw as before (OpenGL, Flycast and LRPS2 Vulkan). N64 (GLES engine) and the engines that draw on the processor have no use for a driver and show no line.
- A driver opened as a file knows no windows. Dolphin and PPSSPP ask for a surface and a swapchain, use neither: `native/retro/vk.h` answers for it (door, deviceDoor, makeInstance, makeDevice) and takes those extensions out again before they reach the driver. PPSSPP looks everything up with dlsym before it has an instance: `helper`.
- Bench, Odin, app's own settings: 4 PSP, 3 GameCube, 3 Wii, 4 PS1, 4 Dreamcast games at full speed with the right picture; Zelda, God of War and Crazy Taxi the same as before next to each other, lowest second GameCube 33 -> 37, PSP 44 -> 55. Saved states made with OpenGL load with it (PSP, GameCube, PS1, Dreamcast).

## 2026-12-29 8:30 AM EST — PS2 pictures on Qualcomm's driver and our own driver for it (main)
- Owner's picture (8:19 AM, Odin, Need for Speed Underground 2, 4x): blocks beside a black car. With his saved spot in the bench: the car is green with purple decals; black and blocks come with every blending accuracy above Minimum in Vulkan, right with paraLLEl-GS, OpenGL and Minimum.
- Cause: VK_EXT_rasterization_order_attachment_access, as used by LRPS2, does not work on Qualcomm's own driver (Adreno 830, 512.800.72). `native/retro/vk.h` hides it there; the engine puts barriers in between and all levels are right. A driver the user has chosen keeps it.
- That way is slow: owner, 8:41 AM, blending High at 4x: 24.7 a second (bench 25.8). Our own Turnip has no such fault and is fast: at that spot, 4x: High 50, Basic 60, Minimum 60, all with the right picture; Burnout 3 60. Qualcomm's with the fix: 26, 32, 50.
- So the PS2 engine draws with our Turnip on Qualcomm phones (Core.ours; a "Graphics driver" choice in the console's Engine tab). LRPS2 asked Android's Vulkan for its functions whatever driver it was handed, and crashed with another one: `Vk::choose` opens the driver before the engine starts, `Vk::redirect` leads the engine's dlsym to it.
- Tekken 5, San Andreas, Crash: openings right with Turnip. Not tried in the app yet. Mali: nobody to try.

## 2026-12-29 7:26 AM EST — ICU for launchers that need it (main)
- Tester (Telegram, 0.8.1, POCO with Adreno 730): Albion Online (Steam 761890) ends before a picture, with both Wines. Log: `loader_init "icuuc.dll" failed to initialize`, c0000142. Cause: our Wine's icu.dll, icuuc.dll and icuin.dll only lead on to ICU 68, which Proton ships apart and we do not; so every program that needs ICU at its start (Qt 6 with its browser) ends at once.
- Fix: WindowsPart.ICU, 64-bit, 9.9 MB, the Unicode Consortium's own build (sums as in DroidDeck-Proton's icu/README), packed as icu-68.2.tzst in the Nightlies release directgames-parts. Found from the files of the game, or from the log after a failed start.
- Proof without a screen on the Odin, own small program that needs icuuc and icuin: both Wines fail the same way without it and give right answers with it. Build run 52516832755 green. Albion Online itself NOT tried. Backup main-before-icu.
- #15 tested on the Red Magic and merged from there (7:10 AM); #7, #9, #14 are still being tested there.
- Open: FYZ asks for Retro consoles that look like the Games tab (large picture behind, own art): user's word.

## 2026-12-29 7:12 AM EST — Pull request #15 merged after a test on the Red Magic (owner, 6:33 AM: "if good have it merge")
- #15 (poyrazmuhasebe, issue #10): the on-screen controller is there from the start of a game. Red Magic 12 Pro, Adreno 850, its test app beside main, own test program that asks XInput at its start: main = no controller, it comes 0.7 s later (2 of 2); #15 = there at once (3 of 3), the on-screen A arrives on the same controller. On-screen buttons Off = not there. A real controller, plugged in before or after the start, is the same first controller. Horizon Zero Dawn: D-pad and A of the screen work in its menu. No crash.
- Not tried: Ys X itself (not at hand), steering with a keyboard and mouse connected. Backup refs/backup/20261229/main-before-pr15. Not released.

## 2026-12-29 6:47 AM EST — Tasks > Performance no longer springs back up (main)
- Mali tester (Telegram, 0.8.0, Mali-G720, video): the page went back to the top by itself. Cause: moved by a finger a list came to rest at the nearest top of a line; with the tall processor card at the top that was the card's own top, also from the very end of the list. Fix: the end of a list is a resting place too (`ListPlace.nearest`), for all menus.
- Proof: `a page moved to its end with a finger stays there` fails without the fix (run 52513393466) and passes with it (run 52513389272, all jobs green). A first version of the test passed without the fix: the test menu counts as moved by a controller, so touch has to be said. NOT device-tested.
- Backup main-before-performance-scroll. His second point (variables: one per line) needs nothing.
- The Red Magic tests #7, #9, #14, #15 at the moment and merges #15 if good.

## 2026-12-29 6:30 AM EST — Pull request #9 merged, Claude reviews by itself (main)
- Claude's review runs by itself (secret set 6:23 AM, feat/claude-review merged, backup main-before-claude-review): first run on #9 took ~90 s, verdict ready, one small point: "Not enough space" can be shown wrongly when a stopped copy or ZIP move is continued (`Fill.Rooms()` counts the whole size, `PortData.needs()` does not). OPEN, small.
- #9 (sizes before an installation, poyrazmuhasebe) merged at 6e76b2d9 after reading its last commit eacd08a and with all five jobs green (run 52509716070). Backup main-before-install-sizes. NOT device-tested.
- #15 (on-screen controller there from the start, issue #10): read, harmless, small, green, CodeRabbit without a finding, fits with #9. Waits for the user's word.
- Next: #7, #9, #14 to be tried on the Odin when the screen is free; then the next release (user's word).

## 2026-12-29 6:20 AM EST: #7 and #14 of poyrazmuhasebe merged (owner, 6:11 AM: "merge them if ready")
- #7: a controller's buttons as keys and mouse. All tests green together with Retro; tried by lgc2935 on an RG477V and an Odin 3 before the pointer became slower. #14: sound of videos (Dragon Quest Builders 2, #11; tried by zdyyy95); new parts parts-9856e758 from media run 52501455056.
- Read in full before merging: nothing harmful. Backup refs/backup/20261229/main-before-pr7-pr14.
- #9 (sizes) waits: CodeRabbit found a refused move that would fit, and no "Again" after a failed request.
- Next: this build on the Odin.

## 2026-12-29 6:15 AM EST: 0.8.1 RELEASED (tag 1e537041, release run 52507485087), README in a new shape
- Seven files; the plain one is byte for byte the tested build. Installed on the Odin.
- README: badges, contents, sections to open, and a line that AI tools are used in development (owner, 6:09 AM). The next release text keeps "What's new" there up to date.

## 2026-12-29 6:10 AM EST: 0.8.1 with Retro (owner, 6:02 AM: "release 0.8.1 with retro instead, then look at the pull requests")
- In it: everything of feat/retro and Saves > Retro (feat/retro-saves, backup and restore proven on the Odin). Build 9bab8a39, run 52506770024.
- Pull requests of others now get CodeRabbit's look, all tests and an app to try beside the real one (pr-test.yml, no secrets; GitHub blocks pull_request_target by default, so old builds go once a day). First use: #9 and #7.

## 2026-12-29 5:05 AM EST: the owner's test, memory cards, a rare freeze (feat/retro 47c0d82e, on the Odin)
- Owner, 4:17-4:22 AM: Burnout 3 "works well" (59.9 a second, WFG 120, memory card, states). "wrap it up" at 5:01 AM.
- Fixed: memory cards of PlayStation 2 lay among the engine's own files and would have gone with the app; now a link to DirectGames/Retro/saves/ps2/memcards, what was there moves (owner's card compared, same). Dreamcast: a card for each game, with the saves.
- Fixed: about 2 of 100 starts closed at once ("Reading a state that was created after the snapshot"): Shelf was made while the first picture was drawn; now before it, also for Mac games.
- OPEN, cause unknown: Burnout 3 sometimes stands still at its first LOADING bar, about 8 s after the start (0 a second, sound gone, menu works). With WFG on 4 times (2 of 8 in the counted row, none in 13 after it and none in 12 at the end); off: 0 of 17; the engine alone (bench): 0 of about 40 fresh starts and 60 restarts with a state loaded. The emulated processor's thread runs without its cycle count moving (MTGS.c mtgs_wait_or_wedge gives doubles once a second). Loading a state does not free it.
- Next for it: /sdcard/Download/cardtest/many.sh (many starts, keeps the stacks of a freeze), then registers and code at the spot; try without ONCE, LSFG instead of WFG, ARMSX2.
- Not done: a whole race, changing discs, adding one console's folder, long play.
- Lesson: a frozen game's picture is older than the last thing I did; the first suspect (loading a state) was wrong. Look at the picture before, too.

## 2026-12-29 12:45 AM EST: Retro tab, every game tried in the app (feat/retro, on the Odin)
- All 111 games of 31 consoles started from the app on the Odin 3 Portal: right picture, their console's speed, no crash. Controls with the real controller in Sonic, Metal Slug 3 (coin, start), San Andreas (stick) and Wii Sports (pointer); a finger in New Super Mario Bros. (DS). Not played further than their first scenes.
- Red Magic 12 Pro (strict SELinux), build 231d0df5: PlayStation 2, GameCube, PSP, Dreamcast with on-screen buttons at full speed. New Super Mario Bros. needs the console's own files there.
- Fixed on the way: .7z of older versions; saved states 160 to 17 MB; the place is kept when the app is left (Load where you stopped); the app's icon closed the open game, also for Windows games (MainActivity was singleTask); very short presses; Nunchuk and the pointer's height on the Wii; rings in the tube look; covers missing at libretro's server come from its GitHub; a missing BIOS opens the page to choose it.
- Frame generation gets only new pictures: San Andreas 30 to 60 (LSFG x2).
- Open: discs changed in a game with several (none at hand), Famicom Disk System, Game Boy Color and SG-1000 (no games at hand), Mali phones, long play.

## 2026-12-28 11:35 PM EST: Retro tab, games of old consoles (feat/retro, first test on the Odin)
- Owner, 10:21-10:34 PM: a Retro tab with each console as a tile and its games behind it; a folder with all games or one console's folder is added, BIOS found by itself, covers fetched; settings per console in and out of a game; side menu, frame generation where possible; build all, test all, an app in the morning.
- Built: native/retro (libdgretro.so, our own host for libretro engines: OpenGL ES, Vulkan and plain pictures, sound, saved states), retro/ (34 consoles, 35 engines from buildbot.libretro.com, covers from thumbnails.libretro.com, BIOS by name and MD5), ui/RetroPages.kt, ui/RetroOverlay.kt. Process ":retro", one engine per process.
- Settings come from the engines themselves; a short list first, the rest behind "All settings"; for one game or for all of a console.
- Host alone (bench, about 110 games of 31 consoles on the Odin 3 Portal): every one draws and runs at its console's speed, states saved and loaded.
- App e26f31fb (run 52446864901, green), Odin: Roms folder on the SD card added, 31 consoles and 111 games at once, covers, PlayStation 2 with LSFG 60 to 120, states with pictures, side menu.
- Mistakes: covers one after another (now four at a time), "Load state" only after the menu was opened again, two DS screens above each other on a wide display.

## 2026-12-28 10:19 PM EST: 0.8.0 RELEASED (tag 94601558, release run 52439849592)
- Seven files; the plain one has the same contents as the tested build. On the Odin and the Red Magic.
- Finished branches feat/eac and fix/store-signin removed, kept as refs/backup/20261228/branches/.

## 2026-12-28 10:17 PM EST: 0.8.0 (owner, 10:04 PM: "get it all on main then release if all is good"; build 2427d7df, run 52438413586 green)
- In it since the last entries: a Mac game picked by itself is found alone (DEFCON's folder holds two versions, both were listed), version 0.8.0 (40).
- Checked with this build: Odin, Rocket League past Easy Anti-Cheat (200, 301) and signed in to Epic; Red Magic, DEFCON found from its .app folder; frame generation off, on, off in a running Mac game (build 6b3ccc19).
- Seen: with the SD card busy (another program copying) the start waited over a minute for reading the game's files, without a word on the screen. Later: say what it does.

## 2026-12-28 9:45 PM EST: games added by hand never ask for an Ubisoft or EA sign-in (fix/store-signin 814c503e, not on main yet)
- Why: a tester's The Crew 2 (added by hand, no store mark on its page) got Ubisoft's login page at Play; from the desktop it started. Owner's rule: only games from Steam that need it, or games from a store, may ask.
- Built: Ubisoft.on needs a store, Ea.on needs Steam. Tests: CoreTest (both), HomeTest (Play opens the game while nobody is signed in).
- With it our stand-ins for Ubisoft and EA are off for games added by hand, also for people who are signed in.
- Then (owner, 9:48 PM): a switch "Ubisoft sign-in" / "EA sign-in" in Options > Game, off, shown only for a game added by hand that has that part (GameEntry.account; 6b3ccc19, run 52436107749 green, all languages).
- Odin, 6b3ccc19: The Crew 2 (added by hand) starts without our stand-in and shows its world after 40 s; the switch is there and off. That Play asks while nobody is signed in and the switch is on: in HomeTest only.
- Next: main on the owner's word; part of the coming release.

## 2026-12-28 9:37 PM EST: Easy Anti-Cheat, Mac picture and more ON MAIN (owner's order; tested code 7baa4662, run 52433957264 green)
- Rocket League online as a new user on the Odin without root (owner, 9:31 PM, app e5b52e9c): question, download, fresh Windows, Epic sign-in, match with 7 real players, no kick.
- Correction to the entry before: the package had no name lookup, so its "301" were the empty anti-cheat until the app began to write resolv.conf and hosts at each start (Net.servers, EasyAntiCheat.network). A check counts only with "Response Code: 200", no "null client" and EOS_Success.
- Closed and started again at once, a game was ended by the clean-up of its first start: Runner.stop works once, start() ends the old one first.
- Mac games: with frame generation or upscaling the picture was enlarged twice (right and bottom cut off); our part now draws in a view of its own. Proven on the Red Magic with Control. The same controller state is told once. "Mac game (folder)" in Add game.
- Open: buttons counted twice in Lies of P (Mac; a tester's log is asked for), Rocket League itself on a phone with enforcing SELinux, other games with Easy Anti-Cheat, frame generation switched off and on in a Mac game.

## 2026-12-28 8:26 PM EST: Easy Anti-Cheat without root, fetched by the app itself (feat/eac c6d378db, on the Odin)
- Online match without root (owner, 7:31-7:34 PM, app f570a1aa): real server, BotsNone, protected session 130 s, no violation.
- One package (native/fexlinux/pack.sh, workflow linuxpack, 129 MB, 667 MB unpacked) on Nightlies directgames-parts/linux-2.tar.zst; core/EasyAntiCheat.kt fetches it when a game asks for it the first time, after a question with size and risk. App build 52424044279, all tests green.
- Proven on the Odin 3 Portal as a new user: question, download, 301, title screen 120 fps. Strict phone (Red Magic, enforcing, app filter), as an ordinary app outside DirectGames: 301 twice, picture with a test program ~460 fps. Rocket League itself has not run there.
- Mistakes on the way: a library too old for the driver, our four display/sound files missing, links that led out of the package (the app's unpacker refused them, unpacking by hand had hidden it).
- Also new: Add game > "Mac game (folder)"; not tried on a phone yet.

## 2026-12-28 7:15 PM EST: Easy Anti-Cheat WITHOUT ROOT, cause of 256 found (feat/eac, app build running)
- DroidDeck (org main ea28ca75) passes Rocket League's current module on the Odin without root (301). A kernel recording of both showed why: EAC reads comm/cmdline/status of the game's PARENT. Ours had ended, so the parent was the hidden process 1. My reading "it wants to see process 1" was wrong; root and the phone's debugging access only worked because process 1 is visible there.
- Fix: native/extra/parent.c (child subreaper, stays alive) + DroidDeck's 0029. Test as DirectGames' own user without root: 301, 2 of 2; without 0029: 261, 2 of 2. rooted.c, ns.c and the question for root are gone.
- Not tested yet: the app build, online play this way, a phone with enforcing SELinux and the app system call filter.

## 2026-12-28 6:15 PM EST: Rocket League online with Easy Anti-Cheat, real players (owner, 6:08-6:12 PM; feat/eac 8502c7ad, rooted Odin 3 Portal)
- The game's log: TryToPlayOnlineWithAntiCheat, a server in US-East (casual, Knock Out), "EAC: Beginning protected session", about two minutes, left by the player, "Ended protected session". No kick, no violation. About 119 frames a second.
- The phone reached Android's heat stage "emergency" at 120 frames a second while charging.
- Open: longer play, other games, phones that enforce SELinux, parts to download, switch, warning, translations.

## 2026-12-28 6:01 PM EST: Rocket League played (a match against bots); sound, controller and loading screen built in (feat/eac 8502c7ad)
- Owner, 5:44 PM: first match (part of the game's intro match against bots, on the phone; left after 43 s of play), controller by hand-made setting, 60 then 120 frames a second, Easy Anti-Cheat on, no violation in the log, 256 s.
- Cause of the dead controller: Microsoft's own xinput1_3.dll beside the game finds nothing in Wine. Such an original now gives way to Wine's; Wine sees the pads through native/dgpads built for x86-64 Linux.
- Sound: The412Banner/directaudio's relay. Test tone: no dropouts, 12 ms.
- App run 52402933461 (HomeTest-tall failed once on the page of Android ports, passed on repeat), pack 52404011584. Device: fresh Windows folder, menu after about a minute.
- Open: whether the owner hears it, an online match (his word), parts to download, switch, warning, translations, phones that enforce SELinux.

## 2026-12-28 5:11 PM EST: Rocket League's title screen with Easy Anti-Cheat, in the app (feat/eac a786f2ec, root)
- App run 52392125117, pack 52392995145, installed on the Odin 3 Portal. New: core/EasyAntiCheat.kt, third kind of Wine, native/extra/rooted.c.
- Device: signed in with the owner's Epic account (his word), "301 successfully loaded", "bAntiCheatEnabled=(True)", no violation; title screen at 1280x720, about 62 frames a second, 5.4 GB of memory. Closed there. No match.
- Mistake: told the owner that the phone would ask for root. Magisk 31.1 does not ask; the switch is in its Superuser tab. The app has to say so.
- Open: menu, controller, sound, a match (ask first), parts to download, the late end of Wine after the .NET setup, phones that enforce SELinux.

## 2026-12-28 4:41 PM EST: Easy Anti-Cheat with root: picture part works, Rocket League starts (feat/eac)
- Owner: "let's build the root method for now". A real /proc in mounts of its own (ns.c), 0029 left out again.
- Built: DroidDeck's FEX changes kept in native/fexlinux/droiddeck, Vulkan bridge on (run 52388438168); display part for the x86-64 Linux Wine (fexwine, run 52388685330); native/dgvk for Linux with names of its own (exports.rs); screen buffers made by the app (dglink MAKE/MADE).
- Device (Odin 3 Portal, stand-in for the app, no screen): Vulkan and DirectX 11 cube about 510 frames a second, picture right; DirectX 12 starts. Rocket League: "301 successfully loaded", game starts, builds shaders, ends itself without Epic's start data.
- Open: Epic start data (owner's account), app parts, sound, controller, game speed; compressed buffers not yet seen on a display; phones that enforce SELinux.

## 2026-12-28 3:52 PM EST: Easy Anti-Cheat without root: the exact point where it says no (feat/eac, not built further)
- As an ordinary app (user, groups, call filter, SELinux domain of the app; Odin is PERMISSIVE, an enforcing phone is still owed) with internet: module downloads (200), then "Launch Error: 256". Same result 5 of 5.
- One thing at a time: real /proc + no call filter = 301 (3 of 3). Phone's /proc (hidepid) + no filter = 256 (5 of 5), also with a fresh /proc mounted with hidepid. Real /proc + the app's limits = 256, too (1 run, cause not looked for).
- File requests compared: EAC's launcher opens /proc/1/comm, then cmdline and status. Android hides process 1 from apps (ENOENT): it ends right there. DroidDeck's 0029 (mount line) does not cover it, and their patches equal ours.
- EAC's module for Rocket League: last-modified 2026-12-18. DroidDeck's Rocket League success on an Odin 3 was 12-11; Gears of War got 301 on an unrooted Samsung on 12-27 (their issue 5165). So: probably newer, stricter module per game (inferred, not proven).
- NOT done: answering for process 1. That would be made-up evidence for the anti-cheat's own check, outside of what the owner agreed to. Owner decides about the way on.
- Fixed on the way: the Linux base carried Docker's .dockerenv and empty proc/sys folders that hid the real ones (a PC program saw no processes at all).

## 2026-12-28 2:22 PM EST: Release 0.7.9
- Owner, 2:08 PM: Mac logs, main and release, then Easy Anti-Cheat. Main took fix/game-folder (backup main-before-0.7.9).
- App run 52365529244 (fff183a3, version code 39), five jobs green. RELEASED, latest: v0.7.9 = 4690b280, release run 52367209204, 7 files; the plain one sha256 cd291c9a..., the same bytes as the test app.
- Device test (REDMAGIC 12 Pro, hidden screen): folders and own sizes with test programs; Control for Mac: driver, size, speed line (21 a second while loading) and a forced crash are in the logs. With the phone asleep the game loads very slowly, that is the phone.
- Open: Civilization VI and American Truck Simulator themselves (testers), Mac games at 1280x720 (tester F), Speedhack mod of Bill.

## 2026-12-28 2:10 PM EST: 0.7.9 being put together (owner, 2:08 PM: Mac logs, main + release, then Easy Anti-Cheat)
- The folder rule of f23f9b77 also took "windows" and "windows_steam": narrowed (ed25f616). Old and new rule compared on 378 programs of our devices and the testers' logs: only Civilization VI and American Truck Simulator change. Device test with the test program repeated: both find their files.
- Logs of Mac games (688fede): driver and size under "== Start", screen.log with the speed every ten seconds, the crash and its place first in faults.txt, crash.txt also for the ":mac" process.
- Babizi, 7:57 AM: own picture size works in Tomb Raider.

## 2026-12-28 1:56 PM EST: Games in folders like Win64Steam reach their files again (fix/game-folder, not merged, DEVICE-PROVEN with a test program)
- Logs of Civilization VI (Galaxy S26 Ultra, ends after a second) and American Truck Simulator (Mali-G77): the games ran as G:\Win64Steam\... and G:\win_x64\..., the root of drive G: right above them, so everything further up was out of reach. The folder names were only known in their exact spelling.
- Fix f23f9b77: names by pattern (Win64Steam, Win64EOS, win_x64, WinGDK, Bin64_dx11), with tests for games' names that begin like that. A missing file of the game's own (steam_api.dll) no longer points to "Run installer".
- App run 52362150704, five jobs green. REDMAGIC 12 Pro, hidden screen, a test program laid out like both games: before, nothing found; after, everything. The two games themselves: not tried yet (testers).

## 2026-12-28 5:17 AM EST: Own picture sizes below 1024x768 did not count (fix/own-size, DEVICE-PROVEN on the Red Magic)
- Babizi's logs (0.7.7, Mali-G57, Tomb Raider GOTY, own size 1280x680): "Changing (null) display settings returned -2", then "desktop is now 1280x768". Every start with 1280x680 shows it; with 1280x720 not.
- Cause: Wine's virtual desktop offers a fixed list of sizes, its largest, and the one named in Software\Wine\Explorer\Desktops. We never wrote that name. A size that is not in the list was refused, and the desktop stayed at the largest, at least 1024x768. 1200x900, tried before 0.7.7, is its own largest and so worked.
- Fix: the size is written there before each start (WindowsFolder.desktop), with a test. App run 52274240975, all five jobs green.
- Device test, 5:20 to 5:25 AM (REDMAGIC 12 Pro, hidden screen, small program that lists and sets the sizes): 0.7.8 refuses 1280x680 and stays at 1280x768. With the fix 1280x680, 854x480 and 320x200 are listed and used; 1280x720 and 1200x900 as before. Not tried with Tomb Raider itself (Babizi has it).

## 2026-12-28 5:04 AM EST: Release 0.7.8
- Owner, 4:52 and 4:53 AM: everything on main, then release 0.7.8. Main took the joined, tested BattlEye and Mac games branches (backup main-before-battleye-mac).
- App run 52270520446 (cfe3fb52, version code 38), all five jobs green. RELEASED, latest: v0.7.8 = a9a6b462, release run 52271706128, 7 files; the plain one sha256 0689affd...
- The part that runs Mac games lies in Nightlies, release directgames-parts (mac-engine-3e2fbc7.tar.zst, sha256 5c808566..., with its source): the same file as in the Mac test app 11706a96.
- Not tried on a device yet: the app fetching that part, the list with three ways to start Grand Theft Auto V, story saves after going back from online.
- Open: one kick by BattlEye without a known cause, the lock-up at "Initializing" (SocialClubHelper.exe in Box64), the HUD still says D3D10 for Grand Theft Auto V.

## 2026-12-28 2:46 AM EST — Control: black characters solved, it was our graphics driver (feat/mac, driver fix in Banners-Turnip)
- Cause: the Adreno 850 writes the result of `rgetpos` (position of an MSAA sample) to half registers whatever type is asked for. Turnip asked for full ones, so the position never arrived and register r(N/2) was overwritten; in Control's material shaders (4x MSAA) that was the slot number of the fog texture, and the fog hid the characters.
- Fix: Banners-Turnip `fix/a850-sample-pos` (patches/one/a850_sample_pos_half.py). Device-proven on the Red Magic 12 Pro: same place in gameplay as Qualcomm's driver, 46 fps as before; official tests (sample positions / interpolation) 12 failures before, 0 after, Qualcomm 0.
- Correction: the entry below says "not a missing barrier" (right) and suggests the phone's own driver for this chip; with the fixed driver that is not needed.
- On the phone: driver "Banners-Turnip A850 fix (test)" added and chosen for Control; save restored.
- Open: merge + release of the driver (user), then the new driver part in the app.
## 2026-12-28 4:49 AM EST - GTA Online held for about 18 minutes (feat/battleye, test app 0bf5c953, device-proven on the Odin)
Owner's test, 4:18-4:40 AM: fresh start, Online from the menu, public session with more than 20 players, no kick; left through the game's menu (1310 s, exit code 0). About 29 fps, the processor is the limit (100 degrees, graphics chip at about 24 %).
The entry below (kicked because Rockstar does not allow it) was the wrong conclusion. The kick of 4:06 AM has no known cause yet.
Open: that kick, the lock-up at "Initializing", story saves on the way back.

## 2026-12-28 4:15 AM EST - Correction: GTA Online is kicked by BattlEye (feat/battleye, test app 0bf5c953 on the Odin)
Device test by the owner, 4:03-4:12 AM, app sets everything up itself: first join: "You were kicked from the session by BattlEye"; joined again from Story Mode, about 15 s in the session, then quit. The session of 3:38 AM lasted about a minute too: calling it working was too early.
Players on Linux report the same: the runtime alone, then a kick after about a minute; Rockstar has not allowed BattlEye there. No way around it is built. A longer session to be sure is still open.
Second start: stood at "Initializing": SocialClubHelper.exe waits for ever on an inner lock of Box64. Cause open.
Lesson: an online session counts only after several minutes.

## 2026-12-28 3:57 AM EST - BattlEye in the app; GTA V asks what is played (feat/battleye, NOT device-tested as an app yet)
Why: the owner, 3:40 and 3:48 AM: build it into the app; at the start of GTA V ask for Story Mode or GTA Online.
Built: core/BattlEye.kt (finds BattlEye beside a game, loads Valve's runtime from Steam and x86-64 Wine, sets what Box64 needs), a switch per game (on by itself for Unturned), one list for GTA V: Story Mode with Steam, Story Mode with Rockstar only, GTA Online (always Steam). Asked at every start unless it is to be remembered. Story Mode stays on ARM Wine with FEX.
main (new graphics driver) is in; parts with both: parts-1140c170.
Joined with Mac games for testing only: test/battleye-mac. feat/mac itself is not touched.
Saves: story saves (SGTA5*) are the same files in both Windows folders after going from story to online (compared on the Odin); the way back is still to be tested.
Earlier today by hand, 3:38 AM: GTA Online in a public session with 8 others, "Clean Player", 41-63 fps; the game ended with a fault after 292 s, cause open.
Next: test app on the Odin without the values set by hand (copy of the library: Download/.library-before-battleye-test.json).

## 2026-12-28 3:24 AM EST - BattlEye, the official way (feat/battleye, WORKS by hand on the Odin, not in the app yet)
Why: the owner, 2:10 AM: build a way to use BattlEye here with our own method (GTA Online asks for it).
How: Valve's "Proton BattlEye Runtime" (Steam app 1161040, the app loads it with the user's sign-in) in our x86-64 Wine under Box64. Nothing of BattlEye is changed or answered for.
Built: Box64 with six repairs (native/box64/android.patch: registers at signals, fdsan, return place), native/box64/glibc (what Android's C library lacks), x86-64 Wine before a game's first start (WindowsFolder.turn).
Device test, 3:21-3:24 AM (Odin 3 Portal): Unturned with SteamLite on "DeadAlive Russia PVE #1" (VAC and BattlEye required): "BattlEye client message: Initialized (v1.250)", "Server computed GUID", 100 pictures a second, not sent away while watched (about three minutes). Needs BOX64_DYNAREC_SAFEFLAGS=2 and BOX64_DYNAREC_CALLRET=0.
Before the repairs about one start in five of this Unity game stood still or crashed; after them 10 of 10 went well.
Mistake on the way: the missing BEClient_x64.so in GTA V's folder was taken as proof that Rockstar does not allow it; Unturned has none either.
Open: into the app (find the BattlEye folder, load the runtime and x86-64 Wine, preset), Unturned's server list (stood still with the old Box64, not tried again), GTA Online (listed as not allowed; not tried), offering the repairs to Box64.

## 2026-12-28 3:33 AM EST: New graphics driver in the app (fix/driver-20261228, on main, tried on two chips)
- Banners-Turnip AIO 20261228-r2 in place of 20261216-r2: people and clothes were black with MSAA on the Adreno 850 (seen in Control for Mac), solved there; 12 days of newer Mesa for every chip.
- `pack/part.py` takes a part that has another name, and zip files; new parts: parts-bf26aa3c.
- Tried (in the Mac test app 11706a96, same parts): Red Magic 12 Pro (Adreno 850): Control, Horizon Zero Dawn; Odin 3 Portal (Adreno 830): DiRT Showdown (DX11), Horizon Zero Dawn (DX12) to their menus, no crash. Tests green (run 52255391565). Not tried: Adreno 6xx / 7xx.
- The app brings its driver with a release and does not look for a newer one by itself.

## 2026-12-28 1:49 AM EST: Release 0.7.7
- Owner, 1:47 AM: "release 0.7.7". On main since 1:45 AM: Rockstar support with the start question, SD card downloads, Steam sign-in protection, opacity, own and 4:3 sizes, desktop buttons, held D-pad.
- App run 52242308718 (4e372cf2, version code 37). README: new pictures (Rockstar's question, stores), table, sizes.
- RELEASED, latest: v0.7.7 = ced22471, release run 52242895747, 7 files; the plain one (sha256 051c6a83...) is on the Odin since 1:53 AM. The Red Magic keeps the Mac test version for now.
- Owed: loading Rockstar's saves on another device, GTA Online (its anti-cheat), other Rockstar games.

## 2026-12-28 1:40 AM EST - Rockstar games ask "Steam" or "Rockstar only" (feat/rockstar-start-choice, tried on the Odin)
Why: the owner asked for the choice; the usual names (SteamLite, Goldberg "Offline", Game .exe) do not fit, and these games never asked at all.
Built: 2384ceb6 (first start and Options; no Game .exe, no Start offline there; other games unchanged; all languages). Run 52240460403 green.
Device test (Odin): the question looks right in portrait; "Rockstar only" with Remember off: signed in, main menu, no Steam running, choice not kept. NOT tried on the device: the line in Options, Remember on.
Next: main = owner's word.

## 2026-12-28 12:59 AM EST — Control: people are black with our driver, right with the phone's own (Red Magic, PROVEN)

- Owner's video (5:59, 12:36 to 12:42 AM): played 340 s, 34,016 frames, no errors in the log; 14 to 24 FPS on Ultra at 1920x1080, 64 to 76 on Low. Jesse is a black shape on every level but for short moments; hair and rooms are right.
- Same spot in the hall, in play, three starts on the hidden screen, 720p Low, GPU held at 636 MHz: Banners-Turnip AIO 20261216-r2 (Adreno 850) black, 46 FPS; Qualcomm 512.891.9 lit, 45 FPS; Turnip with TU_DEBUG=flushall black, 30 to 40 FPS (also the people outside). So no missing wait between passes; something in how our driver draws or shades the animated people.
- Control on the Red Magic is set to "Phone's own". The save and all other choices were put back.
- Open: cause in Turnip A8xx (next: TU_DEBUG nolrz, noubwc, sysmem/gmem; the game's MSAA off; Odin's Adreno 830), and whether Mac games should take the phone's own driver by themselves = owner's word.

## 2026-12-28 12:36 AM EST - Rockstar: GTA V runs signed in (feat/rockstar, on main)
Why: GTA V takes our sign-in ("Applying ticket"), then looks for Profiles/<number>/profile.dat, which Rockstar's launcher leaves behind, and without it stays "NOT LOGGED IN".
Built: `profile.rs` writes that file for the signed-in user at each start and takes it away at the end; the key comes from the user's own socialclub.dll. The sign-in is now made out for the game (ExchangeTitleAccessToken); a Steam game gets the launcher's options (-fromRGL -useSteam -steamAppId -rglLanguage); Steam's client starts our stand-in directly.
Proof: engine tests 363 green, Rockstar's own reader (socialclub.dll 2.4.0.319 in an emulator) takes the file. NOT yet tried in the game.
Also: Steam's sign-in is no longer thrown away after one refusal (it was gone at 12:21 AM after about 12 starts in 20 minutes; what Steam answered was not recorded, now it is). Tested with the made-up Steam.
Build: run 52232808803 (e32f2c93, without that Steam fix).
Device test 12:42-12:52 AM EST (Odin 3 Portal, e32f2c93, start without Steam): signed in ("Sign in complete ... online"), main menu with live news, Story Mode started, prologue is played at 63 fps (1280x720, DX11, vsync half). First run ended with code 0 at the menu, Quit was probably chosen by two people pressing at once. Second run 12:48-1:10 AM, user played 22 min: two saves (own + autosave), achievement "Welcome to Los Santos", normal end. Third run 1:13-1:16 AM, app d76cebd6, by the user: normal start through SteamLite WORKS, both saves there and Story Mode went on from them, "Welcome to Los Santos" shown again at the start, menu now has ONLINE. NOT tested: whether the achievement reached the Steam account, GTA Online, saves on another device, other Rockstar games. The achievement IS on the owner's Steam account (his picture, 1:14 AM).
Test lines taken out (033b1765): they had put the Rockstar account number into rockstar.log. Run 52238481344 green; on the Odin at 1:25 AM: started through SteamLite, signed in, main menu.
Owner, 1:22 AM: Rockstar support, the faster downloads to SD cards and the Steam sign-in protection go to main. Not a release.
Done from: install on the Odin, start GTA V without Steam ("goldberg"); then take the TRY lines out.

## 2026-12-28 12:32 AM EST — Mac games: unpacking a .dmg like a download (feat/mac 1e607ee4, building)

Owner 12:28 AM: a percentage in the pop-up, and it should minimize to the box at the top.

- The pop-up shows percent, speed and how much; "Minimize" (or X) leaves it to the list of downloads and the box at the top; Pause, Go on, Stop and delete there. The phone stays awake (LoadService), one image at a time.
- Broken off (app ended by Android): it waits in the list as Paused and goes on where it was, instead of beginning anew.
- Tried outside the app with OpenTTD's .dmg: pause, go on with a new installer, files the same byte for byte; stop leaves nothing, the image stays.

## 2026-12-28 12:28 AM EST — Mac games: Control runs to its menu (f3f2cc54, Red Magic, by the owner)

- His own .dmg (27.8 GB packed, 46 GB unpacked) through "Add game". 52 s: 144 FPS in the menu, 1.8 GB of memory, no faults, ended by itself in 1.1 s. Playing is next.

## 2026-12-28 12:17 AM EST — Mac games: test app f3f2cc54 (feat/mac, on the Red Magic, waiting on the Odin)

- Starting Steam's client twice (1558ee1a) did NOT help the very first start: it says "ready" about 7 s before it knows what the account has. Now the app waits for its list (f3f2cc54). NOT tried again yet: the same account was in use on the Odin (GTA V), and Steam allows one place at a time.
- .dmg through "Add game" works (OpenTTD). Automatic backups hold DEFCON's saves.
- Run 52229618069 green; test app DirectGames-mac-f3f2cc54.apk (sha 2e3fa96d...) installed on the Red Magic, lies in the Odin's Download, not installed there.

## 2026-12-28 12:01 AM EST — Mac games run (feat/mac, PROVEN on the Red Magic on a screen of its own, Odin next)

- LÖVE 11.5 (free, OpenGL): 60 FPS on the first try; HUD, on-screen buttons, our menu, SGSR and WFG x2 switched on while it ran, quit "ended by itself after 1.1 s", log and choices kept.
- DEFCON (Steam 1520, the owner's): "Version: Mac" offered, 146 MB, starts, touch works, "Steam auth accepted: full game licence", his name in the lobby.
- Fixed on the way: links in Steam's Mac files were not made into copies ("The folder cannot be written"); Valve's client answers no game in its very first run, so it is started twice then.
- Does not run: OpenTTD (draws through CAOpenGLLayer, which Machlator does not have). Cancel works. Its .dmg is read and unpacked right.
- How it was tried: a virtual display (scrcpy server 3.3.3, new_display) and `am start --display N` as root, so the owner's screen stayed free (/root/work/mactest).
- Not tried: controller, gyro, LSFG, GOG, Epic, cloud saves with files in them, .dmg through the page, a large game, any phone but this one.

## 2026-12-27 11:31 PM EST — Mac games (feat/mac, built, NOT tried on a device yet)

Owner's go 11:04 PM: all steps on the Red Magic, on this branch (off 89bc5c81), then the test on the Odin. No main, no release.

- Engine: Machlator 0.6.49 (3e2fbc7) unchanged, built from source by mac.yml (run 52221786059, green). 12 MB packed. It lies in files/mac and is fetched on first use; a test app carries it (assets/parts/mac-engine.tar.zst). For a release it has to be put on Nightlies (directgames-parts) or into the app: owner's word.
- MacActivity (the app's process: parts, saves, sign-ins, log; comes back even when Android ended the app meanwhile) -> MacScreen (":mac", the engine; ends with the game). Settings are read from the file again when another process changed it.
- Menu, HUD, frame limit, LSFG/WFG, upscaling and effects (through dgscreen, as with streams), layouts, touch, mouse, keys, gyro, vibration. A controller becomes mouse and keys for games that know none (Automatic/On/Off).
- Add game: a folder with .app, or a .dmg (the image stays). "Mac" sign. Options without the Windows parts.
- Steam, GOG, Epic: "Version: Windows / Mac", shown only when the first bytes of the game's program show an ARM part. Links in the files become copies. Cloud saves for all three.
- Steam online: Valve's own client for Android, from Valve's server, in ":macsteam", signed in with the app's sign-in; our own connection steps aside meanwhile. "Start offline" without it.
- Tests: Rust 366, MacTest 4. Texts in 33 languages.
- Next: green build, test app, DEFCON (Steam) on the Odin.

## 2026-12-27 10:12 PM EST — Steam games to an SD card load about twice as fast? (feat/rockstar, being tried)

- GTA V to the Odin's card: 57 GB in two hours. The app had written 61.8 GB, the card 106.9 GB; at times nothing of the game came for a minute while the card wrote.
- Cause: the pieces of a file were fetched in the order of Steam's list. exFAT fills a file with zeros up to a place that is written behind its end, so large files were written nearly twice. Now front to back (depot_writer.rs, with a test).
- To measure: the rest of GTA V with the new build.

## 2026-12-27 8:11 PM EST — Rockstar, step 2: starting a game (feat/rockstar, not tried yet)

- 8:04 PM: the owner signed in on the Odin, works. GTA V Legacy (Steam, 120 GB) is loading to the SD card.
- native/rockstar: DroidDeck's stand-in for the launcher, taken over with two changes (where it logs, ten minutes instead of two for the hand-over). It starts the game and answers on the pipes.
- Engine: title.rgl is read (the real one, too), the Social Club comes out of the launcher's newest build (GTA V from Steam brings none), one copy for all games, linked into each Windows; hand-over in launch.json (0600, deleted when read and after the game); registry; rockstar.log without anything of the user.
- With SteamLite Steam's client starts the stand-in in PlayGTAV.exe's place: that one checks signatures.
- Open: whether a copy from Steam takes this. If the account does not have the game at Rockstar, Steam has to be linked first (GameNative does it in the sign-in page with a Steam ticket).

## 2026-12-27 7:45 PM EST — Rockstar, step 1: signing in (feat/rockstar, in work)

Owner's go 7:35 PM: sign-in and one game he owns first (GTA V, from Steam), the rest only when that runs.

- native/stores/src/shop/rockstar: Rockstar's own page (the launcher's form, for which a script of ours plays the launcher), code -> lasting sign-in -> ticket; "titles" = what the account has. After DroidDeck (GPL-3.0). Everything is kept encrypted by the app like the other sign-ins; nothing of it goes into logs.
- The computer Rockstar sees is made once and stays (files/rockstar.json).
- Rust: 5 tests. The page itself answers from here (200); signing in with an account is NOT tried yet.
- Next: he signs in; then the stand-in for the launcher (DroidDeck's tools/rockstar-launcher), the Social Club's files, linking Steam to Rockstar on the first start (GameNative does that). GTA V is over 100 GB: ask before loading.

## 2026-12-27 7:21 PM EST — Button opacity, own picture size, buttons on the desktop (fix/opacity-resolution-rockstar, PROVEN on the Odin)

Why: Babizi (0.7.5/0.7.6): opacity "goes back to 60", asks for a resolution of one's own, no on-screen buttons in Battlefield Bad Company 2.

- Opacity: in 0.7.5 the choice was kept but the menu went on showing the old value; 4b2c104 (in 0.7.6) mended that. New: steps of 10 % (there was no 70), and a test for the app and for one game.
- Picture size: "Custom" below the list, for all games and for one: 320-3840 by 200-2160.
- Bad Company 2: started from "Open desktop" (wfm.exe in wine.log), where the buttons were always hidden, "Always" or not. Now they come as soon as a game draws there. The log now says when the desktop was opened.
- GitHub issue 2 (RG477V, a 4:3 screen): 4:3 sizes in the list as well (640x480, 800x600, 1024x768, 1280x960).
- GitHub issue 1 (held buttons let go, Silver Pines and Call of Duty; half the pictures): not found yet, no log and no version given. Found on the way: on controllers whose D-pad sends keys, a direction held longer than 0.4 s also went to Windows as an arrow key and stayed down there. Mended; whether it is what he sees is open.
- GTA V "Social Club error": the copy has its own socialclub.dll in the game's folder and ExeIntegrityBypassAgainstRGL.asi; nothing to mend here.
- Tried on the Odin, 7:41 PM EST (0facb4ec, run 52194979242): 1200x900 typed, 90 refused; 70 % still there after the app was ended, 30 % in AIO alone and at once; buttons came with AIO on the desktop and went with it; no crash. The list now closes when "Custom" is chosen (after that build).
- Rockstar: DirectGames has nothing for it. DroidDeck does (sign-in, library, downloads, helper for the launcher's pipes, GPL-3.0). Plan first, the user decides.

## 2026-12-27 12:53 AM EST: Release 0.7.6
- Owner, 12:42 AM: release what is on main; Recomps stays experimental, tried with several of his own games, not thoroughly beyond that.
- App from run 52065011699 (20398c0a), five jobs green. Contents: gyro, graphics card menu, EA's cloud saves and achievements, Mali usage, menus at once, less delay with frame generation, Recomps.
- Last fix before it: a port's saves go up to Steam only after the cloud's own are kept on the phone as a .zip (fix/port-cloud-backup).
- README: new pictures (library, Recomps, a port, layouts, graphics cards), taken on the Odin.
- Owed: an achievement really earned in an EA game; more ports; evener pictures with frame generation.
- Next: Mac games with Machlator's engine, on a branch of its own.
## 2026-12-26 11:30 PM EST: Recomps, Android ports of PC games (feat/recomps, on main, one port PROVEN on the Odin)
- Why: owner, 11:15 PM: "can we just add the same recomp support to DirectGames for now, to be the same as droiddeck?"; 11:16 PM: "it will need to list if steam, game saves, etc are supported with the app and DirectGames as well to sync and run".
- New page "Recomps" (5th tab) with the lists of Recompa and Decomp Buddy (PC, DOS and Mac games only), the user's own games first; "Android port" on a game's page. Matching, trust in a maker's key, copy, move and .zip rules are DroidDeck's (GPL-3.0), credited in the files.
- Getting files to a port: copy or move an installed game, or load it straight into the folder: Steam (also the Mac or Linux build and older versions, links written as copies), GOG, Epic, Amazon.
- "What works": what the port can do (Steam sign-in, cloud saves, achievements, online play, controller, mods) is read from the lists' texts and its project page; "Not mentioned" when nobody says so. Tried on the 90 most used ports.
- Steam's cloud for ports without their own (ports/PortSaves.kt): only where the place of the saves is certain, i.e. the folder of game files a port names, or one the user points to. Off until switched on, a backup first, nothing is deleted in the cloud.
- Engine: Owned.data {os, branch, port}; "branches"; saves with option "port". Its tests pass but three of EA's (lsx greeting), which fail on main in the same way.
- DEVICE, Odin, 11:50 PM (d4681a85): 511 ports, 43 of them of the owner's games; Streets of Rage Remake: 415 MB copied, app installed through Android's question, in the library, opens with Play (its own first page; it then wants access to all files, which is the owner's to give). A port of a Steam game shows its real size. NOT tried: loading from a store into a port's folder, Mac and Linux builds, moving, .zip, Steam's cloud for ports, an update of a port.
- Found there and fixed: Android brought back the question of an earlier, given up installation (FLAG_ACTIVITY_CLEAR_TASK, also for the app's own updates); the lists took 70 MB (now 6.5).
- 2026-12-27 12:06 AM: the port of Streets of Rage Remake RUNS (Odin, test/all 0166a072, owner gave it access to files). Its "controls seem off" came from an empty save in the Windows copy (0 bytes): the port took it for a save and left its own starter save out. Empty saves are no longer copied; the pad with the starter save in place is still to be confirmed.
- 12:20 AM: the owner plays Streets of Rage Remake with the controller, all fine. Merged to main 12:33 AM together with feat/fg-less-delay (checks: run 52062863191, all five green). Still owed: a port of a Steam game, loading files from a store, Steam's cloud for a port.
- Left out against DroidDeck: DLLs a few ports want from the game's DirectX installers (it uses Linux tools for that), OpenSA2's own .zip check.
## 2026-12-26 11:50 PM EST: Less delay with frame generation (feat/fg-less-delay, on main, PROVEN by FYZ)
- Why: FYZ (Telegram, 11:32 PM): "There's a delay on gyro movement if framegen is on, both in LSFG and WFG"; owner: the app should adjust by itself when it is on.
- His log (Crysis 3, 2x on 120 Hz): 38 to 43 pictures a second without it, exactly 29.9 with it for minutes. The game's own vsync is on; missing 60 it falls to 30. On top of the half frame every frame generation needs come the frames DXVK lines up, three unless told otherwise.
- With pictures made in between "Game's choice" now means vsync off (the app's own limit keeps the time; "On" stays on), changed at once while playing; and from the next start of the game DXVK and VKD3D line up one frame only (maxFrameLatency, VKD3D_SWAPCHAIN_LATENCY_FRAMES; both are in the versions we ship).
- The log's "taken by Android" counted on with frame generation, up to 63000 ms: only a mistake in the counting, gone.
- PROVEN by FYZ (2026-12-27 12:12 AM, test/all 0166a072, Crysis 3): "You fix it. No more delay." His log: DXVK took maxFrameLatency 1, the game ran at 29 to 47 instead of exactly 29.9.
- Open: the pictures are spaced less evenly now (44 to 69 a second shown, each for 1 to 6 refreshes; before a steady 60). Vsync "On" brings the old way back.
- Idea for later: turn each picture by what the gyro moved since it was drawn, as the fit knows how far the view turns.

## 2026-12-26 10:38 PM EST: The game's menu shows a change at once (fix/menu-live, on main)
- Why: the owner's gyro tester on Telegram (POCO F5 class phone, Adreno 725, Crysis 3, gyro on the mouse, aimed 211 s): "the gyro works. Gyro setting is more simple than in Bannerlator", but a changed setting keeps its old words until the menu is closed and opened again.
- The lines of a menu are drawn again only when what they are given is new, and the settings object is always the same one. All lines for the controller and the buttons on the screen had it (also Vibration, Stick dead zone, Swap), not only the gyro's. Now Settings and Handling count their changes in a value the pages see (Settings.changes), so whoever shows a setting is drawn again. Test in MenuTest; on its own without the fix: run 52051490112.
- Lines inside a folded group ("Fit to this game", "Reverse up and down") stand to the right like the others.
## 2026-12-26 10:25 PM EST: Graphics usage in the HUD on newer Mali chips (feat/mali-counters, on main, PROVEN on a Mali-G925)
- Why: delta5281 (Xiaomi, Mali-G925): "what do you need to make gpu counter for the hud working for mali users?" (10:03 PM). The reader is in since 0.7.2, as in Bannerlator, but gave up without a word, and nobody had ever confirmed it on a phone.
- Newer drivers have done away with the old reader. Now a second way, as in Arm's libGPUCounters (kinstr_prfcnt), when the first fails; the clock as in Orion. result.txt says on Mali phones what was tried, where it stopped and the last numbers. Tested here against a made-up driver only.
- PROVEN by delta5281 (10:50 PM, 5167a4b4): "perfect. Gpu counter is working now". His log: older reader: error 25; newer reader works; last 24 %, 438 MHz of up to 1612.
- Mali chips with a two-digit number (G57 ...) stay out: on some old phones these calls restart the device.

## 2026-12-26 9:27 PM EST: Achievements of EA's games from Steam (feat/ea-achievements, not merged, NOT device-tested)
- Why: owner: "if bannerlator had in game achievements can't we make sure to have them also?" (9:22 PM), with a picture of Bannerlator's card for "Rooftop Duel" in Jedi: Survivor (there EA's own program hands them on to Steam).
- Jedi: Survivor has no Steam part at all. It tells EA's program by number (QueryAchievements, GrantAchievement); Steam's names end in the same numbers (Achievement_GOSCC_a1 to a53). ea/earned.rs finds Steam's entry, the app shows its usual card and unlocks it at Steam; without a connection it waits in earned.txt for the next start.
- Only whole ones: with a progress the amount EA wants counts (asked from EA's list), without knowing it 100. Names without such numbers are left alone. ea.log says what the game gave and what became of it.
- Two runs on the Odin (9:39 and 9:45 PM): it writes its version twice in the greeting, first with nothing in it; we took that one, so the key was wrong and it stayed silent for good. Now it asks GetConfig, GetGameInfo, GetProfile, GetAuthCode, QueryAchievements (53 told, 1 earned: Rooftop Duel) and QueryEntitlements. EA's own names are "a1" to "a53" and each counts to 100. An achievement earned here: not seen yet.
- Owner: gyro, the card menu and EA's cloud saves are on main (9:26 PM, b46dcfe5; before: refs/backup/20261226/main-before-gyro-card-ea). Not released.

## 2026-12-26 8:59 PM EST: EA's cloud saves, and the right program for EA's games from Steam (feat/ea-cloud on top of feat/graphics-card, not merged, PROVEN on the Odin)
- Why: owner: Jedi: Survivor from Steam "is not booting right" (8:37 PM), then "runs fine. but I don't have a game save that should have come from the cloud automatically" (8:54 PM).
- Start: Steam's only start entry for it is link2ea://, which we skip; GameFinder.find then took each folder inside for a game of its own and the first was __Installer (Touchup.exe). Now GameFinder.main: EA's installerdata.xml names the program, else the best one of the whole folder. Wrong entries are put right when the app starts. Proven by hand on the Odin with the corrected entry (main menu, DirectX 12).
- Saves: EA's games keep them with EA wherever they were bought. native/stores/src/shop/ea/saves.rs is DroidDeck's EaCloud + EaSaveRules (GPL-3.0; #4153, #4168): rules from EA's catalog, lock, list, signed transfers, the snapshot stamp EA's own program looks at. Same way as for the other stores: down before the start, up at the end, the user is asked when both sides are new, a backup before anything is overwritten. EA games without a cloud at EA keep Steam's.
- PROVEN with e452b530 (run 52041835273, installed 9:09 PM): owner 9:22 PM "cloud save worked", he plays on in his save of 12-18 (made in Bannerlator/DroidDeck). At the end the changed settings file went up to EA; both sides then the same. A backup was made before.
- EA's achievements: the game reports them to EA's program ("GrantAchievement"), ours does not answer that yet, so nothing unlocks at Steam.
- Test with a made-up EA server: first save, second device, other spelling of folders, damaged file, every lock given back.

## 2026-12-26 7:05 PM EST: Games can be told of another graphics card (feat/graphics-card on top of feat/gyro, not merged, PROVEN on the Odin)
- Why: owner: "sounds like we need a spoof menu in DirectGames like we do in Bannerlator, can you add it?" (7:01 PM). Forza Horizon 5 (GosuC4tch3r, Adreno 830) runs in Bannerlator, which tells it of a GeForce RTX 3070, and ends here right after listing the graphics card. UNPROVEN until he has tried it.
- "Graphics card games see" is no longer for Mali phones only: Options > Components, and System in a game. 28 NVIDIA, 16 AMD, 10 Intel cards, numbers checked against the PCI ID list. Old choices of Mali phones are kept.
- DirectX 8 to 12: DXVK's own options with number and name, now in a file (DXVK_CONFIG_FILE), which every DXVK reads; the variable alone does nothing before 2.5. So Anisotropic filtering, Texture sharpness and the frame rate cap now work with 2.4.1 too. A dxvk.conf beside the game is added at the end and counts more.
- Vulkan games: native/dgvk/src/card.rs, not for DXVK, vkd3d and Zink themselves. OpenGL: Mesa's force_gl_vendor and force_gl_renderer.
- PROVEN on the Odin with 76d2b745 (7:19 PM, app run 52030228384 five jobs green, parts-da7ded98): with a GeForce RTX 3070 or a Radeon RX 6800 XT chosen, DXGI, Direct3D 9, Vulkan, OpenGL and Windows' list all say so; without, all as before. DiRT Showdown (DXVK 2.4.1) runs as an RTX 3070, 0 crashes. Forza Horizon 5 itself: waiting for the tester (he says it also runs in Bannerlator on Wayland without another card).
- Windows' own list of display devices says the same (winedirect.drv, DG_CARD). Needed for Vulkan as well: Wine puts the name from that list over what the driver says. So new parts.
- Before, seen with a small test program on the Odin (7:09 PM): every interface says "DirectGames", 5143:0000. Turnip's real number for these chips does not fit into 16 bits, so games get device 0000.

## 2026-12-26 5:24 PM EST: Aiming by moving the phone (feat/gyro, not merged, NOT device-tested)
- Why: owner: "build it as best you can and I'll give it to a tester who regularly uses gyro" (5:20 PM). Bannerlator has gyro with about ten settings; open report there: L2 does not start it (it reads L2 as a button).
- play/Gyro.kt: Tilt (the calculation, tested without a phone), AimButton, Gyro (sensors at 200 Hz on a thread of their own; a controller's own gyro first, Android 12 and newer). Turning counts around what is up in the room, so upright, leant back and flat are the same. Slow movements are evened out, fast ones go through at once, nothing is cut off. The sensor's own error is taken off after half a second as still as on a table; a hand trembles more.
- To the game: added to the right stick, or as mouse movement, while the button is held; L2 counts from 12 % on. Off unless chosen; for the app or one game; streams have the stick.
- Simulated (hand with tremble and sensor noise, 200 readings a second, a game at 60 pictures): the calculation itself is exact, but games read sticks differently (ignored part 10 to 30 %, straight to squared, 60 to 180 degrees a second). With standard values slow aiming came out at 0 to 145 % of what was meant. So a game can be measured: Controls > Gyro > Fit to this game turns the view and asks for A when it starts and when it has gone round, at full and half stick, with the aim button held (Tuner). After that 98 to 108 % in the same simulation, for every pace. For a mouse it counts the steps for one turn.
- Speed is the real one: 2x = the view turns 2 degrees for each of the phone. Fast flicks beyond what a game's stick can do are lost; the mouse has no such limit. Smoothing Off, Light (20 ms), Strong (60 ms).
- 5:50-6:07 PM: owner tried ced8685e in Sekiro: "feels good", all directions right; the questions of the setup confused him, and the second one began when the view was moving already. So:
- **The app finds it out by itself** (6:17 PM, native/dgscreen/src/turn.rs): while it runs, post.rs makes a 320x180 grey copy of every picture; 72 small blocks say how far it moved sideways, what stands still (a figure, writing) does not count. At full stick one whole turn, noticed because the first picture comes back = degrees a second; then up to 15 positions of the stick down to where nothing moves; dead zone and curve are fitted to them. Tested in a drawn world with eight kinds of game (10 to 30 % ignored, curve 1 to 3, 60 to 300 degrees a second, 30 to 60 pictures, dark, swaying): top speed within 0.3 %, dead zone within 0.5 points, 13 to 21 s. On the owner's Sekiro videos it follows the camera; 0.1 ms a picture. Where it cannot (HDR games, nothing to see, nothing turns) the app asks as before, starting lower when the view moved too soon.
- Pads is locked now, as the sensors come on another thread. controller.txt says which sensor, the choices, how long and how fast it was aimed, and the error at rest.
- PROVEN on a615de4c by the owner in Sekiro ("gyro worked"): 215 degrees a second (his own round before: 209), dead zone 34 %, curve 1.52. The middle values were uneven (0.9:0.32, 0.8:0.37, 0.7:0.31): the camera circles the figure, so near walls rush by, and how fast the picture moves is not how fast the view turns.
- So (6:40 PM): the pictures of the full turn are kept with their directions, later ones are looked up among them, and the slower stick positions are measured in degrees. Drawn worlds with a circling camera added to the tests: ten games within 0.5 % of top speed, every stick position within 0.02.
- All gyro settings are in a menu of their own, Controls > Gyro (owner, 6:30 PM), with shorter names.
- PROVEN by a regular gyro user (FYZ, Telegram, Adreno 725, Crysis 3, mouse, 11:09 PM): "Fit to the game makes everything simple for gyro", 1x turns as far as the phone, 2x twice as far; the menu fix works.
- Open: a controller with its own gyro, games' different dead zones.

## 2026-12-26 4:36 PM EST: Release 0.7.5
- Owner: "release" (4:34 PM). versionCode 35. Everything since 0.7.4: layouts, streams, 1080p videos, .NET through helpers, controller log, games in a folder. Only the version differs from the tested 8e2334a2. App run 52011999426. Main before: refs/backup/20261226/main-before-0.7.5. Merged branches deleted (backups refs/backup/20261226/branches).
- After it: README pictures (layouts), install on the Odin and the Red Magic.

## 2026-12-26 2:43 PM EST: Games no longer run from the root of a drive (feat/controller-log, on main, Sekiro PROVEN)
- Why: owner: Sekiro walks in Bannerlator (his video, same folder on the card), only turns here. I had said it was the copy; that does not hold.
- Compared: same Wine (11.0-19.1), same Direct controller, FEX 2612 here and 2612.1 there, driver by a wrapper there. The clear difference: here "G:\\sekiro.exe", there "F:\\Winlator\\Games\\Sekiro\\sekiro.exe". G: was the game's own folder, so every game added by hand lay in the root of a drive (NecroDancer's "../data" was the same kind of fault).
- Now G: is the folder above it: "G:\\Sekiro\\sekiro.exe" (Drives.seat). Program and working folder still say the same, which mod loaders need. Seen by the owner: G: on the desktop now shows the folder the game lies in, with its neighbours.
- Run 51998602208 five jobs green; 8e2334a2 on the Odin 2:45 PM. PROVEN 2:47 PM: the owner's Sekiro walks (his video); nothing else was changed for the game.
- Owner: "merge to main" (2:49 PM). Main before: refs/backup/20261226/main-before-game-folder. Not released (next 0.7.5).
- CHECKED on the Odin with 8e2334a2, 2:56-3:07 PM and 4:20 PM: a test program with Ultimate ASI Loader 10.1.4 (64 and 32 bit) loads its plugin and takes the file from the update folder; DiRT Showdown, Balatro, Streets of Rage Remake, Mewgenics, Noita, Ninja Gaiden Sigma, GTA 4, Titanfall 2, The Crew 2 (still by Z:, Ubisoft's helper), Horizon Zero Dawn, Cyberpunk 2077 and Hades (Steam, C:) start, draw and quit; no crash in Android's log. Only as far as their first screens. GTA 4 with a tester's real mods and NecroDancer not run.
- MW3 (Babizi, Mali-G57) froze in the menu with translator presets without TSO; with Performance (TSO) and the DirectDraw wrapper off it works (he confirmed).

## 2026-12-26 2:37 PM EST: The logs say what a controller handed to the game (feat/controller-log, on main)
- Why: owner: "add it", after his own Sekiro run (left stick turns the figure, it does not walk). The logs only said that a controller was there, not what it sent.
- controller.txt gets "What the game was handed": at most one line a second and controller, and at the end how far each stick and trigger went and for how long the left stick was all the way (play/PadTrace.kt). Only while logs are on. It is what we hand over, not what the game makes of it.
- Not in it: a way for Sekiro itself. His copy is cracked, no help with that; a copy from Steam has not been tried.

## 2026-12-26 12:52 PM EST: 1080p videos, .NET for Hades, stores asked again, one more PanVK (fix/testers-1226, on main)
- Why: testers' logs of the morning (all 0.7.4). Owner: "1 yes", "add the driver to the list".
- **Videos in 1080p (Darksiders Genesis, delta5281, black screen):** H.264 stores 1088 lines for 1080. Our video part asked for memory for 1088 where the reader gives only 1080 and refused every picture. Seen again on the Odin with a test clip: all 1080p H.264 videos through Media Foundation's source reader failed (NV12, YUY2 and RGB), on every phone; 720p was fine. Now the plain size is taken where only that fits; the YUY2 picture is the same as the source, point for point.
- **Hades (iamtooshaar):** its error reporter is a .NET library that the engine loads; only the program itself was looked at. Such helpers count when another file asks for them by name. The message says .NET now, too.
- **Stores:** a list that could not be read is asked again after 15 s, then less and less often, up to every 5 minutes.
- **Driver:** PanVK by MrClone22 for Mali-G925 (Dimensity 9400), only listed on Mali phones; not tried here.
- winegstreamer.so is built by media.yml now (before by hand); Wine's headers for it lie in the draft release wine-headers-da03271e. parts.yml takes it (input media), parts-6e231def.
- Open: MW3 (Babizi), Sekiro's stick (delta5281, nash333).

## 2026-12-26 3:37 AM EST: Five layouts for the games (feat/layouts, on main)
- Why: owner: other ways to show the games than the one shelf, for landscape and portrait, and the page itself improved. He was shown mock-ups (layouts, chooser, A-Z switch) and said "all of it, on a new branch off main" (3:21 AM).
- Shelf (as before, improved), Rows (played last, then a row for each store; for one store a row for each letter), Wall, List, Showcase: ui/Games.kt. Chosen with the button beside the search or Settings > Screen > Layout; landscape and portrait each keep their own (Settings.gameLayout). Letters to jump with in Shelf, Wall and List, each with its own switch; L2 and R2 go from letter to letter (core/GameLayout.kt, Letters).
- For all of them: the stores are signs, only the chosen one says its name and how many games there are; sideways they stand beside the tabs. Games that can be streamed are no longer pale. A line of facts: store, cloud, Game Pass, where it lies, when it was played. The large picture of a game that is not installed is fetched when one stays with it.
- Runs: 51921908046, 51922348713 and 51922846261 (tests wrong, and one right: the Showcase lost the controller with every step, fixed in 0d330578), 51923510528 five jobs green.
- 0d330578 installed on the Odin and the Red Magic 3:48 AM. Looked at on the Red Magic with 927 real games: all five layouts, both ways round, the chooser; no crash. After that: "Yesterday" with a capital, buttons darker on bright pictures: fc1e3894, run 51924321434 five jobs green, on the Red Magic 3:55 AM.
- Owner tried it on the Odin (fc1e3894) and said "merge" (12:33 PM). Main before: refs/backup/20261226/main-before-layouts. Not released (next 0.7.5).

## 2026-12-26 3:17 AM EST: Xbox streams get what games have (feat/stream-picture, on main)
- Why: owner: streaming works, vibration too, but its menu had no HUD, no picture options and no frame generation, and "Connection" said 0 FPS; the streamer should look and feel like the rest; streamed games should stand with the installed ones.
- Menu with the five tabs of a game. HUD with "Xbox · 12 ms". The pictures are counted where they are handed to the screen (play/FrameTimes.kt); WebRTC never sees them.
- While nothing is chosen the decoder draws straight onto the screen as before. With frame generation, upscaling or effects it draws into a surface of native/dgscreen/src/video.rs, which makes ordinary colours of it (OpenGL ES of the phone's driver) and logs in to the screen engine like a game. The choice counts for all streams (Settings.streamLook). Multipliers only as far as the display goes.
- A game that was streamed, or pinned on its page, stands with the installed ones with a STREAM tag (Settings.streams).
- The engine frees its graphics device when it ends (post.rs); before, that stayed until the app was closed. Eight starts in a row: memory stays the same.
- Runs 51918163948 (one test looked for a button that was out of sight) and 51918830211 (five jobs green). Odin, 6b53ed91: owner tried it with Assassin's Creed Origins, "works great": menu, HUD, 60 FPS at 1920x1080, pin; then with LSFG on, no crash; "merge" 3:17 AM. How LSFG and the colours looked was not said, upscaling not seen.
- Main before: refs/backup/20261226/main-before-stream-picture. Not released (next 0.7.5).

## 2026-12-26 — Release 0.7.4 (release/0.7.4)
2:30 AM EST. Owner: "push a new release" (2:25 AM), "worst case we fix it if users report issues" (Dante has not answered about GTA 4's mods). versionCode 34. Same app as c092212c, which is installed on the Odin, but for the version; app run 51915284526, five jobs green. SteamLite v15, which Start offline needs, is out since 1:22 AM.
- Published 2:31 AM: release run 51915758564, tag v0.7.4 on f2589549, seven files, latest; text the same; against the tested c092212c only the version and 4 bytes of build time in dgubi differ. Main before: refs/backup/20261226/main-before-0.7.4. Installed on the Odin (DiRT Showdown runs) and the Red Magic. README with three new pictures. Branches in main are gone (backups under refs/backup/20261226/branches).
- Seen: after a short hiccup of Microsoft's sign-in the store page keeps saying "No connection to the store" for Xbox until the app is opened anew. To do: try again by itself.
- IIIap: "castle crashers worked offline" (Retroid Pocket Duo, build 63d8a275).

## 2026-12-26 1:44 AM EST: Battlefield 1, and right words when a game does not start (on main, owner: yes, 1:52 AM; not released)
- Owner: Battlefield 1 says "The screen did not answer". That line came from setting up Windows on the first start, before the game; the 2nd and 3rd start said "ended before it showed a picture". Only what comes after the last wineserver start counts now.
- EA's pass and licence were given. bf1.exe ends 0.3 s after EA's Activation64.dll, without an error. The game has had EA's kernel anti-cheat since autumn 2024 and has not run under Wine or on the Steam Deck since. Cause = most likely that; not proven in the log. The anti-cheat is not worked around.
- Such games now say "This game uses EA's anti-cheat, which does not work here" (33 languages), when they end without a picture.

## 2026-12-26 1:41 AM EST: On main: Steam offline, one path for mod loaders, presets as files
- Owner: "merge" (1:40 AM). Fast-forward from c5f23174 (backup refs/backup/20261226/main-before-offline-presets); the code is 63d8a275, tested on the Odin, run 51907327360 five jobs green. Not released.
- Test build 63d8a275 is with Dante (GTA 4 mods) and IIIap (Castle Crashers offline); neither has answered.
- Mewgenics (IIIap): an unknown SOVEREIGN64.dll beside the game, loaded through WINMM.dll, changes our dinput8 at run time, then the game crashes. No fix here; he was asked where it comes from.

## 2026-12-26 1:26 AM EST: Presets as files, SteamLite v15 is out (feat/preset-files, on top of feat/steam-offline, not merged)
- Why: owner: share presets as files and bring in those of other emulators. Bannerlator, WinNative, Orion and WinXclipse all write ".wbp" (three lines ID, Name, EnvVars), MiceWine ".mwp" (JSON list with fixed places).
- core/PresetFiles.kt reads both and any text that names FEX_ or BOX64_ settings; folders, records and libraries in a file are left out; the translator is known from the settings. "Share" on the page of one's own preset writes DirectGames/Presets/*.wbp and opens Android's share menu; "Import" in the list shows the preset first, Save keeps it. "Make your own" is "New" now, so that three buttons fit.
- Odin, 63d8a275 (run 51907327360, five jobs green): import of a .wbp and share proven on the device. A file from a real other app is not tried yet (written here in Bannerlator's form).
- SteamLite v15 published 1:22 AM (owner: yes). Proven: with the old one in place and already looked for today, "Start offline" fetches v15 by itself; Left 4 Dead 2 reaches its main menu offline.
- Saves: the app itself syncs before and after a game whenever the phone has internet, offline start or not. Achievements earned offline: Steam's client keeps them for the next online start of that game; not tested.

## 2026-12-26 1:00 AM EST: Steam offline, and one path for mod loaders (feat/steam-offline, not merged)
- Why: Castle Crashers (IIIap) carries Steam's own copy protection and wants the real Steam; owner: a switch that starts SteamLite offline even with internet, only after one online start. Dante: GTA 4's mods work in Bannerlator, not here.
- "Start offline" in the start sheet and the game's Steam lines; ready once Steam's client has kept its pass, its home settings and its receipt for this game, otherwise a note asks for one online start. Uses Steam's own offline mode; needs SteamLite agent p13 (Bannerlator branch feat/steamlite-offline, NOT published). With an older SteamLite the app looks for a new one at once and otherwise refuses, so it never goes online by mistake.
- Odin, dc30af23 with p13 put in by hand, Left 4 Dead 2: online start runs; offline with internet runs ("BLoggedOn=0"); offline with the app's internet cut (iptables, both IPv4 and IPv6) runs. A start while another game still closes is refused; that is no offline fault.
- Mods: the program was named Z:\storage\..., its working folder G:\...; Ultimate ASI Loader compares both and left the update folder out. Programs now start by the drive letter Wine names the folder with (not EA and Ubisoft, whose helpers set both). Proven with a test program; DiRT Showdown, Balatro, Streets of Rage Remake (all "G:\") and Trackmania still start. GTA 4 with mods is NOT proven, Dante tests.
- Local Rust tests: three of EA fail on the phone with and without this work (/proc/net/tcp is hidden there).
- Open: owner's word for SteamLite v15 and for main.

## 2026-12-26 12:12 AM EST: Ubisoft's games without Ubisoft Connect (feat/ubisoft)
- Why: Trackmania from Steam says "Ubisoft Connect is not currently installed". Owner: do it as with EA, with what DroidDeck has.
- Engine native/stores/src/shop/ubisoft: sign-in on Ubisoft's page, the account's products and a real ticket from Ubisoft's servers, answers to the game's pipes over a local line with a key. native/ubi (dgubi.exe) opens those pipes inside Windows and starts the game. Ubisoft's 16 own files are taken one by one out of its installer (9 MB of 263), checked to be equal to it.
- **Proven by the owner on the Odin, 12:07 AM (b5aa7322): Trackmania runs, signed in, first try.** All five jobs of run 51897212770 green. Found in the log: after the end the helper waited 15 s for nothing; now 2 s when the game had run for a minute.
- Denuvo's part and games that need the starter are written but not proven. Texts in 33 languages.
- chryss (Adreno 610): "Fixed in 0.7.3, games boot too" = the FEX for older processors is proven.

## 2026-12-25 — Release 0.7.3 (release/0.7.3)
10:55 PM EST. Owner: "now release 0.7.3". versionCode 33. Same app as 4396ea9a (installed on the Odin, tried there) but for the version. Release texts in Bannerlator's style from now on (owner, 10:51 PM); 0.7.2's page redone. chryss and Mirror's Edge (REF4IK) have not answered yet.
- Published 10:57 PM: app run 51893100209 (five jobs green), release run 51893391845, tag v0.7.3 on bcc85da4, seven files, latest; text and sums checked; only the version differs from the tested 4396ea9a. Main before: refs/backup/20261225/main-before-0.7.3. Installed on the Odin (DiRT Showdown runs) and the Red Magic, sha 48b73403.

## 2026-12-25 — PhysX as a Windows component (feat/physx, not merged)
10:32 PM EST. Why: Mirror's Edge (REF4IK, Telegram) ends 3 s after its PhysX loader; owner: yes to PhysX.
- WindowsPart.PHYSX: NVIDIA's own installer (27 MB, from NVIDIA), unpacked by native/stores/src/seven.rs (sevenz-rust2); 8 versions 2.7.1 to 2.8.3, 54 MB, one copy for all games, told to a game's Windows through the registry. Comes by itself where a game has PhysXLoader.dll without PhysXCore.dll. Left out: what only works on an NVIDIA card.
- Odin (55cd60de, run 51890025298 green): a test program that asks the loader for a physics world gets "not found" before and a working one with 2.7.3, 2.8.0, 2.8.1 and 2.8.3. Mirror's Edge itself is NOT proven.
- feat/game-fixes is on main (87212789, backup refs/backup/20261225/main-before-game-fixes). New parts with the FEX for older processors: parts-32dedc0f.

## 2026-12-25 — Game fixes from DroidDeck, FEX for older processors (feat/game-fixes, not merged)
10:18 PM EST. Why: the user picked DroidDeck's ready-made game fixes; chryss (Adreno 610) gets "Windows could not be set up".
- Built (e2ece8e1, c2941f41): core/FileFixes.kt, rules by a game's own files; FEX values only while the usual preset is in use, with a code folder of their own; the user's arguments and variables count more. Left out: what is for gamescope, Proton's scripts or special FEX builds.
- FEX: ours was built with TUNE_CPU=native and has ARMv8.1 atomics without a check; processors like Cortex-A73/A53 stop there. The PPA build of the same version has none; pack/part.py puts it in (parts.yml input `part`). First setup: "Share log" when it fails.
- CI run 51887838223: all five jobs green. Odin (c2941f41, installed): AIO DX11 6102/6200 against 6073 before, DX9 7651 against 7632; Windows made anew with this FEX in 9 s; DiRT Showdown (32 bit) runs; a rule's values reach the game.
- NOT proven: the single games of the rules (none here), an ARMv8.0 phone (chryss).
- Open: draft parts with this FEX before a release (parts.yml, part "FEX 2612"), PhysX as a Windows part (Mirror's Edge, REF4IK), the same FEX flag in Nightlies.

## 2026-12-25 9:52 PM EST: Presets of one's own (feat/own-presets, on main)
- Asked for by Rithy-T (Telegram), who knows it from Bannerlator. Owner, 9:36 PM: simple for advanced users, no crowded menus; looks approved 9:40 PM; "looks good. when done yes add to main" 9:52 PM.
- PC code translator > Preset: below the list a button "Make your own", and "Edit" while one's own is chosen. The page starts as a copy of one of ours: name, start, five settings, the rest under More, each with its technical name and a "?". For FEX and Box64 (Cross86 has nothing to set). Own ones stand on top of the list, for every game and as the general choice; files/presets.json.
- What a setting does is from the manuals of FEX 2612 and Box64 0.4.4 (core/OwnPresets.kt, Knob). 66 new texts in 33 languages.
- Translated code is kept apart by the values of an own preset (Runner.codeFolder), so a changed preset never runs old code; the old folder goes. A removed preset sends its games back to the general choice. The log names what was changed.
- App run 51886293112 (71f38fb9) green, pictures looked at. On the Odin a game started with an own preset: its values in the log, its own code folder, no crash (6d1d7de3, the same but for the indent under More). Backup refs/backup/20261225/main-before-own-presets. Not released.

## 2026-12-25 9:21 PM EST: Editions of Xbox games (fix/xbox-editions)
- Owner, 9:16 and 9:18 PM: DirectGames 667 all / 62 owned / 605 Game Pass / 559 cloud, Even Better Xcloud with the same account 681 / 63 / 618 / 578; "add".
- Compared with its own list (the products run through our catalog.rs): what streams is often an edition ("Forza Horizon 5 Standard Edition"), a bundle of the PC game. We dropped that, so 17 games had no Stream button (Forza Horizon 5, Halo Infinite, Age of Empires II, Avowed ...) and Black Ops 7 was missing. Now an edition gives its game the button and its owner; a game of its own that only comes with a PC program stays one.
- After: 666 of the 681 cards, 577 cloud. The other 15 are the same game shown twice there. Nothing is missing.
- The lists of the stores are read anew after an update of the app.
- Build bf3ce743 (app run 51883240113), installed on both 9:26 PM. On the Odin 668 / 62 / 606 / 577, Forza Horizon 5 and Halo Infinite with Stream and Install, sign-ins kept. Owner, 9:30 PM: "add to main only". Not released.

## 2026-12-25 9:03 PM EST: 0.7.2 (owner, 9:01 PM: "release 0.7.2")
- Everything since 0.7.1: Xbox streaming (owner: "stream worked"), the whole Xbox library, own frame limit (owner: "fps custom works"), EA without the EA app, details page, one computer, Home button, Mali effects, half a Windows made again.
- Published 9:06 PM (app run 51881124738, release run 51881478403, tag on 23bb6dda, seven files, latest). Installed on the Red Magic and the Odin 3 Portal 9:07 PM. The work goes on on the Odin.
- Same app as test build 4a0d4aa1 on the Red Magic but for the version. Main before streaming: refs/backup/20261225/main-before-xbox-stream. versionCode 32.
- Not confirmed yet: the counts of the Xbox library against Even Better Xcloud, vibration in a stream, chryss's start.

## 2026-12-25 8:44 PM EST: Xbox streaming, the whole Xbox library, own frame limit (feat/xbox-stream, being built, nothing tried on a phone)
- Owner: "put on main, then Xbox streaming"; looks approved at 8:34 PM (Download/DirectGames-mockups). The library must be as complete as Bannerlator's, DroidDeck's and Even Better Xcloud's; Xbox drops down All, Owned, Game Pass, Installed, Cloud; a custom frame limit at the top of the list, left and right one by one.
- Engine: catalog.rs has what only streams (two public lists of Microsoft's), what was bought on a console (only in the list of what may be streamed) and joins the PC and console editions of a game. stream.rs gets the console.
- App: play/StreamActivity, play/Stream (the connection), org/webrtc/ScreenDecoders (each picture straight onto the screen), ui/StreamOverlay. Pads can now send elsewhere than to Windows. The large part of WebRTC (11 MB) is not in the APK.
- Build 4a0d4aa1 (app run 51879730890, all green), installed on the Red Magic 8:51 PM. Owner, 8:56 PM: "stream worked, fps custom works". Not yet confirmed: the counts of the library, vibration, what happens when the app is left.

## 2026-12-25 8:35 PM EST: "symlink failed: ENOENT" at the start (chryss, no log; branch fix/windows-setup)
- A folder of the game's Windows was missing when a link was to be put into it. That happens when the pattern all games are copied from is only half there: Wine can give up while it sets one up, and nobody looked at the result. His phone and Wine are not known, so this is what the code allows, not what was seen.
- Now a pattern only counts when both halves of Windows are full, and is made again otherwise; missing folders of a game are made. A start that fails before the game's log begins leaves one, too, with what Wine said while it set up Windows, and the screen says so in plain words.
- Forza Horizon 5 (GosuC4tch3r, OnePlus 13, five starts with FEX and Box64EC): it ends by itself after 35 to 47 s without an error, right after it has seen the graphics card. The same in Bannerlator on 2026-10-23: its protection against changes ends it. Nothing to mend here.

## 2026-12-25 8:20 PM EST: On main (owner, 8:19 PM: "put on main, then Xbox streaming"), no release yet
- Proven by the owner on the Red Magic with 8a697763: details page, Home button (GameSir), Need for Speed Most Wanted started twice. Both starts are the same computer: ea-machine.json was made once and used again, the day of C: is 2024-09-28 21:53:05 after both, a licence for 71530 both times. The game reaches us after 7 s (11 s before).
- Babizi (Mali-G57), test build 339c2036: "Now it fixed" (Crysis 2); his logs are to come.
- Parts parts-0afe74ec. App run 51875299232. Draft of the text: docs/releases/0.7.2.md.

## 2026-12-25 8:10 PM EST: Joint branch feat/0.7.2: EA, one computer, Home button, Mali effects, a page for every game
- feat/details-page (259c9eb1, all tests green in run 51874417699) and feat/ea joined. The page: art, name, store, genre, maker, year, a few lines, screenshots, size, free space, language, controller; Install turns into Play and Options. For all five stores and for games added by hand (looked up at Steam by name). core/Details.kt, ui/DetailsPage.kt.
- In the library a game that is not installed now only offers Details, and its page Install (owner, 8:00 PM). Play stays one tap.

## 2026-12-25 8:15 PM EST: One computer for all games; Home button (feat/ea)
- Owner, 7:58 PM: Need for Speed Most Wanted "launched fine" (Red Magic, aa4c0fd4): 274 s, 12324 pictures, "the game that was started", licence for 71530 of nine numbers. He asks whether it always is the same computer: EA and Denuvo allow a few a day, and DroidDeck ran into that on 2026-12-12.
- Looked into. Same already: the number of Windows, name, serial numbers, disk. Two were not:
  - The day Windows was installed: Wine takes it from the time of C:, which changes when a game puts a file there. EA's older licences count it. Now core/Identity.kt.
  - The network card's address where Android tells it: a chance address for each Wi-Fi and restart. The layers have a patch for that since 11-27 (stable_mac), but our own build of nsiproxy.so (since 0.7, this afternoon) was made without the layers' patches. Now in wine/fixes.py. The Red Magic (Android 17) was not touched by it, others are, with 0.7 and 0.7.1.
- Owner, 8:05 PM: games must see the same computer at every launch. So number, day and network address are all made from the number Android gives the app on this phone (its checksum, not the number itself): the same in every game, on every Wi-Fi, after updates and after a new installation. A test holds the values for one made-up phone, so that no later version changes them by accident. Another translator or graphics driver still is another computer for newer EA licences, as they count the processor and the graphics card.
- All licences are asked for at once (5 s before), and the one the account owns is the game's number from then on.
- The button in the middle of a controller opens and closes the menu in the game (owner's GameSir, which says it is a PlayStation 4 controller).

## 2026-12-25 7:30 PM EST: EA's games without EA's program (feat/ea, in work, no game started yet)
- Why: the owner's Need for Speed Most Wanted (2012, from Steam) stood still after 3 pictures. It needs EA's program, and nothing of that kind was set up. The owner wants no EA Desktop (2.5 GB, much memory) but a small stand-in, as with GOG.
- How: the way of DroidDeck's EA store (Kurt Himebauch, GPL-3.0; it rests on Maxima by ArmchairDevelopers, GPL-3.0), written anew in Rust: native/stores/src/shop/ea. Signing in once on EA's page, a licence for this phone from EA, and an answering service on 127.0.0.1:3216 while the game runs. The licence counts what Windows says of the machine, so Windows is asked once in each game's folder (ea-machine.json).
- App: a row "EA" under Stores; games with __Installer/installerdata.xml from Steam or added by hand start this way by themselves, without Steam's client; without an EA account the sign-in comes first. ea.log in the game's logs, without passes and names.
- Tests: 19 in Rust with an EA server and a game played by the tests; checksums and helper programs byte for byte as in DroidDeck.
- Open: cloud saves of EA, EA's own library as a store, copies from Epic, starting without a connection.
## 2026-12-25 6:45 PM EST: Mali with PanVK: scrambled picture with an effect on (fix/mali-effects, not yet proven on his phone)
- Babizi's logs and video of 0.7.1 (Mali-G57, PanVK): Crysis 2 runs in DirectX 11 at 48 to 60 a second, but the picture is dots and stripes. It is his only game with an effect on (Deband 100). A picture with an effect, upscaling or made-up frames goes through dgscreen's own display buffers, and these were still laid out compressed; only the game's own buffers (dgvk) got plain rows in 94911a50.
- Now one rule for both, dgdriver::plain. screen.log says "buffers in plain rows".
- Same logs: Bad Company 2 runs (17242 pictures in 229 s), Black and Tomb Raider work, by his word. Modern Warfare 3 gets past the network list of 0.7 and now stands still after ddraw.dll brought in dxwrapper.dll (DirectDraw wrapper "DirectX 7 to 9"); to try: wrapper None.
- His copy of Delta Force Xtreme 2 starts a hidden program from Temp in every run, which downloads and tries to run files; TombRaider.exe had grown by 16,896 bytes after each such run. A file virus, very likely.

## 2026-12-25 5:30 PM EST: 0.7.1 (owner, 5:24 PM: put it on main and release); Brawlhalla online, Steam connection page, dead IPv6
- **Brawlhalla solved**, owner on the Red Magic, 5:21 PM (c9afebc1, sha b25b60bc). It asks GetBestInterfaceEx, Wine's nsiproxy.sys reads /proc/net/route for that, and Android refuses the file: error 50, "Incorrect Version". ip.c now builds the routes from the addresses (UDP connect and getifaddrs, with DG_GATEWAY from the app). DroidDeck 0.8 shows the same on this phone; Bannerlator's Wine reads the same file. This corrects the entry below, which had ruled out everything on our side.
- **Dead IPv6** (IIIap's logs): his network gives out IPv6 that leads nowhere, SteamLite's certificate check hung twice for 21 s and the list of servers failed after 23 s. The app asks two IPv6 addresses once for each network; if none answers, games look up names as IPv4 only (libdgnet4.so). Not proven on his device yet.
- **Servers for SteamLite**: cmlist.json and WN_STEAM_CMLIST from the app's own connection. Counter-Strike: Source signs in after 1.7 s, before 5.3 s.
- **Steam connection page**: cog beside Steam (library, Stores), 27 places, speed, network test. Seen working by the owner.
- **CI**: since 12-24 11:14 PM the test step could not fail (tee without pipefail). Put right; the tests of 0.7 had truly passed.
- Parts parts-10f31510. versionCode 31.

## 2026-12-25 4:40 PM EST: Steam Input, log privacy, network card, hand-over to SteamLite (feat/steam-input, on main by the owner's word, no release yet)
- Steam Input: Left 4 Dead 2 had no controls. It never reads a controller itself but asks Steam for it, and nobody had switched that on in SteamLite (Bannerlator has a switch per game). Now automatic: a game that brings its own list of actions, or one of Valve's engine (bin/inputsystem.dll names SteamInput) that Steam knows a controller layout for; Store tab: Automatic, On, Off. Layouts: the game's own, else Valve's templates from the SteamLite package. First try still failed: Steam gives out the layout before the game starts, and our on-screen controller was plugged in at the first touch only. For these games place 1 now counts as plugged in from the start.
- Proven on the Red Magic (d0cef846, sha 18d6a741): Left 4 Dead 2 with on-screen controls, online on "CORE-SS :: US Coop", 24 players, whose server answers VAC on: the first VAC server joined from DirectGames. Counter-Strike: Source: 28 minutes on a server, 189 pictures a second on average.
- Logs: SteamLite's log held the phone's public address inside what it says about the sign-in (ip_subject, ip_confirmer); it was not taken out in 0.4 to 0.7. Now it is.
- Network cards: Android 17 hides their addresses (SIOCGIFHWADDR refused), so games saw cards of no kind without an address. The kind now comes from the card's flags, the address is made up from a random number kept in the app (DG_NETWORK_ID).
- Hand-over: a Steam connection of the app that was just being made when a game started could still finish and push SteamLite out. It gives way now.
- Brawlhalla says "Incorrect version" and stays offline. Not found: files, version, address, translator (Cross86 the same) are ruled out, and DroidDeck shows the same on this phone and Wi-Fi. Next: another connection.
- Parts parts-a5c4a725. App run 51846541324.

## 2026-12-25 2:19 PM EST: 0.7 is out
Owner, 2:17 PM: "skip virus checks for now on". release.yml's scan is off unless asked for (91ff3529). Release run 51835294240, app run 51831245815, parts-ff4a6f54.
Checked on the public file: Latest, tag v0.7 == 91ff3529, 7 files, com.directgames 0.7 (30), own key, parts as built, sha 83cf8dbf (the same app the scan looked at).

## 2026-12-25 2:13 PM EST: 0.7 is NOT out: the scan before the release raised a new alarm (Odin session)
- Release run 51831587478 (main c975dd4f, app run 51831245815) stopped at the VirusTotal step, 1:51 PM. Nothing was published: no tag v0.7, 0.6 is still Latest.
- DirectGames-0.7.apk, sha 83cf8dbf...: 7 of 59. Six are the known ones with Bitdefender's guess (Arcabit, BitDefender, CTX, Emsisoft, GData, VIPRE). New and not in pack/virustotal-known: Google, "Detected", without a name.
- Looked into, each scanned by itself:
  - Between the parts of 0.6 (parts-8f72b701) and 0.7 (parts-ff4a6f54) only five different files changed, none of them a Windows file: nsiproxy.so and winedirect.so for both kinds of Wine, and OpenGL's libgallium. Google finds nothing in any of them. Microsoft alone takes libgallium for "Wacatac.B!ml", a guess by machine learning (the one in 0.6: 0 of 65).
  - The app of 0.7 without the parts: 1 of 67, only the public test key it carries before the release signs it.
  - The public DirectGames-0.6.apk, scanned for the first time: 6 of 58, the same six.
  - What Google means is not found. It did not answer in time for 0.6, so 0.6 is no proof either way; it finds nothing in the app of 0.7 without the parts. By elimination the alarm would come from the parts that are the same in 0.6 (Wine's Windows files, where Google raised alarms in the search of 12-24), but that is not proven: the scan of the packed Wine of 0.6 was still waiting at 2:12 PM.
- Not done, as it is the owner's decision: a run without the scan, or Google in the list of known alarms. A change of pack/virustotal-known needs a new app run first (release.yml compares everything but texts with the green run).
- The release text is finished: docs/releases/0.7.md (Fixes, thanks to the testers).
- README brought up to 0.7 (owner, 1:48 PM): speed table, Add button, triggers, .NET size, testers' devices and thanks, Wine Mono. What is new is marked "from 0.7", as 0.6 is still the download.
- Open: the owner decides; then release.yml with run=51831245815 and tag=v0.7, check tag, 7 files, package, version, key, Latest.

## 2026-12-25 1:44 PM EST: 0.7 (owner: "get directgames up to date on main, release a new 0.7")
versionCode 30, versionName 0.7 (31171106). Parts parts-ff4a6f54. Everything since 0.6: speed, .NET, Add button, triggers, freeze and game folder fixes. App run 51831245815, then release.yml.

## 2026-12-25 1:32 PM EST: Programs in a folder inside the game find the rest of it (fix/network-list, on main, proven with Crypt of the NecroDancer)
Why: the owner's Crypt of the NecroDancer 4.2.1 showed its title but no walls, floors or music, and "error loading level".
- Its own log: "Non-existent directory '../data'". G: was given to NecroDancer64, the folder of the program, and Wine names the start folder by the drive that fits best: G:\. Nothing lies above a drive, so "../data" was looked for in NecroDancer64 (its "../mods" was made there too).
- GameNames.folder now takes the folder with GOG's goggame-*.info, or the one right below Steam's "common", or the one above if program parts (.dll) lie there. Test: "the game's folder is the whole game". It also gives such games their right name when added.

## 2026-12-25 1:30 PM EST: Freeze at the start of GOG games (fix/network-list, on main, proven with Timespinner)
Why: Timespinner stood still before the first picture on a tester's Retroid Duo (Android 16) and on the owner's Red Magic (Android 17); so did the tester's Crypt of the NecroDancer, an older 32-bit one with Galaxy.dll. The owner's NecroDancer 4.2.1 (64-bit, newer Galaxy64.dll) runs at 60 a second on the Red Magic without the fix.
- Cause, proven on the Red Magic with a small program that only calls Galaxy.dll's GalaxyInstance.Init: Galaxy asks Windows for the network cards. Wine's nsiproxy calls if_nameindex(), which newer Androids refuse apps (NULL, "permission denied"). Wine did not look at that, its driver's thread broke down with the lock held, and the question was never answered.
- Fix: wine/fixes.py (also holds the raw input fix that was in winedirect.yml) lets ndis.c take the devices from getifaddrs() when if_nameindex() gives nothing. winedirect.yml builds nsiproxy.so for both kinds of Wine; swap.py puts it into the packed Wine and beside our display part, so Wines added by hand get it too.
- Before: the small program waits for ever in Init. With the new nsiproxy.so: Init and sign-in return, the program ends.
- The same source is in Bannerlator's Wine layers and DroidDeck's Bionic one.
- Red Magic, app c18b426f packed with parts-ff4a6f54 (sha 69e011fa), 1:39 to 1:42 PM: Timespinner runs at a steady 60 a second and closes cleanly (before: no picture at all); Crypt of the NecroDancer shows its lobby whole and its log names no missing file. The testers' own phones: not yet.
- Lesson: the test must run outside proot; inside it if_nameindex works.
## 2026-12-25 01:29 PM EST: The last of the speed work is on main (e83176fe)
Owner: "merge to main". main (37a9e177, joined at 1:04 PM) lacked 1403922, where the trial of speed hints waits for a steady frame rate; merged, and the speed table of the 0.7 draft now has the real counts. App run 51828722780 all green before main moved; backup refs/backup/20261225/main-before-faster-frames. That build is installed on the Odin: DirectX 11 cube runs, no crash. The Add button, .NET games and triggers were not tried there.

## 2026-12-25 1:05 PM EST: Add button, .NET, triggers, joined with the speed work (feat/all-0.7 c68a6c7f, merged to main)
Owner, 12:58 PM: "merge all together on main and make new build", and keep it for the next release's description (docs/releases/0.7.md, a draft that grows until the release).
- Add button below the lists of drivers and other components in a game's options (d7663c8e, owner's wish 12:23 PM). What is added is there for every game; only the game it was added from changes to it. Removing stays in the settings. MenuTest walks to it with the controller.
- .NET and XNA games (a17f0fdc): a tester's Timespinner log said "mscoree.dll not found"; .NET was switched off and not there. Now Wine Mono 10.4.1 (the version our Wine asks for) is a Windows component, fetched from its own release page when the game's program is a .NET one (known by its header, for 64-bit ones name no .dll), one copy for all games. Each game's Windows is told where it lies (RuntimePath) and has its installer run once. Checked with our Wine and FEX without a display: Mono's own tests, 32-bit 27 + 105, 64-bit 27, all passed.
- Triggers that only send presses (4ba4066e): Retroid's trigger mode "digital". The device says it can tell how far they are pressed, so presses were ignored. Cause confirmed by the tester (mode "both" worked). Now what arrives counts.
- Tester logs, Mali-G57 with 94911a50: Tomb Raider runs in DirectX 11 (44-56 a second; its first run stood still after 10 s). Modern Warfare 3 hangs, its main thread waiting for wineserver; so does Crypt of the NecroDancer on a Retroid Duo before its first picture. There driver, esync and FEX's saved code are ruled out by one run each. Cause unknown.
- App run 51825697589 (c68a6c7f) all green, packed run 51826205566 with parts-ef9e14cb: DirectGames-0.7-test-c68a6c7f.apk, sha a119ba22. Backup refs/backup/20261225/main-before-all-0.7.
- Last round on the Odin with 07eb6e0, average / slowest 1 %: Vulkan 4118/1824, OpenGL 10307/3196, DirectX 12 7024/2395, 11 5945/1945, 10 6003/2010, 9 7681/2466, 8 7641/2359, 7 8386/2383. These averages come from AIO's result file, which leaves out very short frames: by real count DirectX 12 is 8 % ahead of Bannerlator (see the entry below). 1403922 (the trial of speed hints waits for a steady frame rate) came after this merge; it is on main since 1:30 PM.
- First .NET game on a tester's phone (a17f0fdc, Retroid Duo): Timespinner fetched .NET by itself, its own FNA ran and DXVK made the screen buffers; then it stood still like Crypt of the NecroDancer. Both are GOG copies added by hand that load GOG's Galaxy.dll, for which comet is only set up when the game comes from the store. To find out next. The loading screen shows nothing while .NET is unpacked: to improve.
- Not tried yet: a .NET game's picture, the triggers' new code on a Retroid, the Add button by the owner.

## 2026-12-25 12:53 PM EST: As fast as Bannerlator in every interface (branch feat/faster-frames)
Why: the AIO cube (standalone, 15 s each) ran 1.1 to 3.5 times faster in Bannerlator with the same driver, DXVK and VKD3D files; the owner wants the same speed, average and slowest 1 %.
Found by measuring (simpleperf, sched and kgsl traces, dumpsys SurfaceFlinger), in the order found:
- Wine calls the display part's `update` with every picture. We passed the unchanged place on each time, and the app painted the whole desktop and sent Android a change for it. Now only news counts (engine.rs CLIENT, window.c is_news); with that the question to wineserver for the desktop's name with every picture is gone too.
- Zink: turning vsync off asked for a new swapchain with the size "unknown", failed and tried again with every picture, each time with a new connection to the app (mesa.patch). So OpenGL games could not turn vsync off by themselves either.
- Android mixed our layers on the graphics chip at every refresh and interrupted the game. The display chip only turns compressed pictures. Game buffers are now compressed on Qualcomm phones (usage bit 28; the newer "snapalloc" handles start with 0, 1, flags; blue-first formats never get it, but Turnip keeps red first in all compressed pictures, so they go into red-first buffers). Our own pictures (windows, pointer) are drawn already turned (desktop.rs Turn, Screen.turn).
- Shown directly, a buffer comes back a whole refresh later: 8 instead of 5, and the game waits up to 2 ms for one the display is done with instead of drawing into one it still reads.
- Windows are drawn on a thread of their own (dgwindows), changes go to Android from another (dghand), and the frame counter no longer sorts 10,000 numbers four times a second where the game's buffers are handed back.
- GALLIUM_THREAD=0 as in Bannerlator: OpenGL +38 %, DirectX 7 +47 %, and a known silent crash less.
- Speed hints also for half idle threads while the graphics chip has room, kept only if the game gets 4 % faster.
Result, installed app 1403922d on the Odin (pictures a second as each app's screen engine counted them over 15 s / slowest 1 %; one run each, 1:10-1:15 PM):
| | 0.6 | Bannerlator | now |
|---|---|---|---|
| Vulkan | 3144 / 1381 | 3661 / 1834 | 4306 / 2143 |
| OpenGL | 4297 / 1225 | 8523 / 3091 | 10208 / 3251 |
| DirectX 12 | 4640 / 1329 | 8794 / 2711 | 9531 / 2717 |
| DirectX 11 | 3629 / 1145 | 6469 / 2101 | 7937 / 2134 |
| DirectX 10 | 3664 / 1169 | 6472 / 2183 | 7857 / 2189 |
| DirectX 9 | 3775 / 1372 | 7320 / 2453 | 8453 / 2598 |
| DirectX 8 | 3765 / 1357 | 7307 / 2400 | 8448 / 2480 |
| DirectX 7 | 2511 / 927 | 8687 / 2311 | 8390 / 2312 |
AIO's own result file leaves out frames shorter than 0.02 ms (src/bench.c, AIO_BENCH_MIN_FT_MS), so its averages are too low where frames come in bursts (DirectX 8 to 12). By that file DirectX 12 seemed to gain 30 % from the speed hint; really it gained nothing, and the trial rightly takes the hint back.
Also looked at: Balatro (OpenGL, 585 a second, right colours), DiRT Showdown (menu, HDR buffers, right colours), LSFG 60 to 120 on a compressed blue-first picture. No crash in any run.
Tried and left out: Bannerlator's kgsl poll fix (this driver no longer needs it), ntsync, no logs, no HDR: no difference.
Builds: winedirect 51817738552 (arm64ec) and 51822032177 (x86_64), opengl 51818319000, parts 51823805662 = parts-ef9e14cb, app 51826223743 (1403922d, green). Not merged.

## 2026-12-25 10:50 AM EST — 0.6, the first public release, out at 10:53 AM
- Owner, 10:41-10:47 AM: release 0.6, public repository, the only release shown (0.4 and 0.5 are deleted), short but full text, accurate README with the scrubbed logs and screenshots, the Mali-G57 fixes go in.
- History checked before going public: no keys, tokens, private mail or home addresses; authors are noreply addresses.
- Parts: run 51809042474 made parts-8f72b701 from parts-7bbb1ef3 with the display part of 94911a50 (pack/swap.py). Parts are kept as draft releases from now on: release.yml finds them, visitors are not shown them.
- main merged from fix/mali-g57 (backup refs/backup/20261225/main-before-mali-g57). versionCode 29.
- Screenshots (docs/screenshots) taken on the Odin; account names on the stores page covered.
- App run 51809502183 (3f1e3a79) green, release run 51810046465, tag v0.6 -> 8e35d313, 7 files; DirectGames-0.6.apk sha 2ee45991 (published == installed on the Odin 10:55 AM). AIO there: 1411 pictures, clean end, no crash.
- Releases 0.4 and 0.5 deleted (tags stay), parts-7bbb1ef3 is a draft now. Repository public since 10:56 AM; page, pictures and download checked without a login.
- docs/WINEDIRECT.md (owner's wish): what WineDirect is, how it works and how it came to be; linked in the README. The README says that this is a side project and an experiment.
- Not tried: the updater against the public page (the next version will show it).

## 2026-12-25 10:12 AM EST — Mali-G57 with PanVK: scrambled picture, DirectX 11 refused, 1024x768 (branch fix/mali-g57, in work)
- Logs of a second Mali tester (realme RMX3636, MT6789, Mali-G57 MC2, Android 15, driver FristOneRR v4.0.1-test493) from Discord, 7 zips, six of them of 0.2, the last of 63dfe7bd.
- Picture of dots and stripes (Tomb Raider, 31 fps, DirectX 9): PanVK draws plain rows into a display buffer the phone laid out compressed. The same phone and driver had it in Bannerlator with zero-copy, where asking for a buffer the processor may read cured it (tester-proven 12-22). Now here too, for Mesa drivers other than Turnip (swapchain.rs, plain()). DG_PLAIN = 0 or 1 for tests.
- "Failed to create D3D11 device" (Tomb Raider, Bad Company 2): the driver refuses the device because DXVK asks for geometryStreams, which it does not have. Dropped when the driver lacks it (instance.rs, without_streams()).
- Bad Company 2 ends after 30 s: it wants 1024x768 on the whole screen; with a picture size of 1280x720 Wine offers nothing higher than 720. winedirect now reports a screen of at least 1024x768 (the desktop keeps the chosen size), so 1024x768 can be had.
- "Crash in the new update" (Tomb Raider, 63dfe7bd): not the update. TombRaider.exe is another file than in the run before (19,491,840 bytes, was 19,474,944), and steam_api.dll of the game's folder now refuses to start (c0000142). Nothing in the app writes to a game's exe.
- Works for him: Black (XBE recomp, DirectX 12) 30-45 fps. Modern Warfare 3 (11 frames in 56 s) and dfx2 (16 in 66 s) hang, both only seen with 0.2, cause unknown: new logs wanted.
- Runs of 94911a50 green: winedirect 51805007571 (arm64ec), 51805010763 (x86_64), app 51805013809. Test build DirectGames-94911a50.apk (sha beccbc5b) with parts base6 = the released ones with the new winedirect.so, installed on the Odin 10:18 AM.
- Odin, picture size 1280x720, a DirectX 9 program that wants 1024x768 on the whole screen: before D3DERR_NOTAVAILABLE as in Bad Company 2, now a full 4:3 picture at 120 fps. DG_PLAIN=1 (log: "screen buffers in plain rows"): right picture in DirectX 9 and 11, 120 fps. AIO without it as before. No crash. The two Mali fixes themselves can only be seen on his phone.
- To know: games now also see 1280x768 when the picture size is 1280x720.
- Resume: the tester's answer (APK and message handed to the owner). For main: new parts release with this winedirect (pack/PARTS), then merge on the owner's word.

## 2026-12-25 7:57 AM EST — A "?" that explains the variables (merged)
- Owner, 7:48 AM: a "?" button with a simple explanation for each variable. It stands beside every line of the list and beside the ✕ of a variable; it opens what the variable does and, where several values go together, what each value means. 42 new texts in all 33 languages.
- Checked against the sources (DXVK 2.4.1, VKD3D-Proton 3.2, Mesa's docs, the driver and Wine that are installed): "noconform" is not in the driver, "no_upload_hvv" and "small_vram_rebar" do nothing on a phone, where all memory is shared; all three are gone from the list. WINE_LARGE_ADDRESS_AWARE is always on, so only 0 is offered.
- Lead: with WINE_CPU_TOPOLOGY=3:0,6,7 a 64-bit test program saw 4 cores, not 3; where that comes from is not known.
- App run 51788534195 (385b5588) green, installed on the Odin 8:00 AM (sha 17ab335d). Seen there: the ? in the list and beside the ✕, the explanation with its values, back to the list; opening a variable no longer sets anything. No crash.
- MERGED into main 10:07 AM on the owner's word (backup refs/backup/20261225/main-before-explain). Not released.

## 2026-12-25 7:01 AM EST — Automatic per game: cores, known fixes; list of variables; files in file managers (merged)
- Owner's yes at 6:52; his rule at 6:53: everything works by itself with the best setting, the pages are for those who want to tinker.
- text/fixes.txt: 125 entries from Proton's start script (by Steam number or name). On 8 cores its limits of 8 and more change nothing; DiRT and Outcast get 4, Command & Conquer 1.
- Processor cores (Options > System, Settings > Games, Tasks > Performance): Automatic, All, Fast ones (70 % of the fastest and more), Own. taskset puts the game on them, WINE_CPU_TOPOLOGY tells Windows; put on again after a pause.
- Environment variables: list of 19 that do something here, tap values, or write your own.
- FilesProvider: Games, Art, Layouts, Components (read only) in file managers, authority <package>.documents, each variant its own. Never shown: sign-ins, settings, links that lead elsewhere (dosdevices). Deleting goes through Wipe; writing to a file all games share makes a copy for this game first.
- App run 51781807185 (bfd84364) green, installed on the Odin 7:38 AM (sha 1c8b603d). Tested with AIO: cores 0, 6, 7 at the start (all programs of Wine, WINE_CPU_TOPOLOGY=3:0,6,7); other cores while it runs reach every thread; kept over a pause and back; Automatic, All and Own. Android's own file manager: Games by name, Art, Components, Layouts; dosdevices and links not shown; a test folder with links to a folder in Download was deleted there, that folder and its file stayed. No crash of the app.
- Found there and changed: a variable is only set when a value is tapped (its first one was set at once), the last value can be tapped off again; the line "Windows sees only these" is always there, so the page does not jump.
- Not tried on the device: an automatic limit of a known game (none of the owned ones has one; Titanfall 2 gets a variable), copying into and editing files in a file manager.
- App run 51787028339 (9ca804bc) green, installed (sha 135b5a80). Proof with eight busy threads in a running game: cores 0, 6, 7 = only those three at 100 %; "All" tapped = all eight at 100 % at once; core 0 taken away = the other seven. What Windows sees stays as at the start (and it said 4 with three cores: to look at).
- MERGED into main 7:50 AM on the owner's "yes merge both" (backup refs/backup/20261225/main-before-automatic = ed6bcf65). Not released.

## 2026-12-25 6:36 AM EST — Variables for all games, what a frozen game waits in (branch feat/variables-for-all, in work)
- Owner's yes at 6:32 AM. Settings > Games > Environment variables: count for every game, a game's own come after them; WINEDLLOVERRIDES of both are joined.
- programs.txt in the logs names the call each thread waits in, with the file behind it (ppoll on an eventfd = Wine's esync), and always lists a program's first thread. For The Messenger on the Mali-G720.
- App run 51778531049 (63dfe7bd) green, installed on the Odin (sha e0e99070). Tested there: DXVK_HUD=full set for all games shows in AIO; programs.txt names futex, ppoll and socket waits; closing by the menu ended AIO by itself after 0.1 s. This was also the first start of 0.5's code with the parts of 0.4. The settings line itself was not tapped on the device.
- Resume: APK with the tester, two logs of The Messenger wanted (esync, Wine server); merge on the owner's word.

## 2026-12-24 10:45 PM EST — 0.5, released 12-25 12:19 AM EST
- Built and device-proven: update button and sheet, renamed copies for 6 packages, own signing key that takes over from the old one, labelled 32-bit Wine files (base4).
- In release.yml: VirusTotal scan of the plain APK before publishing. The last few 32-bit Wine files that scanners complain about are still being looked for.
- Mali-G720, Android 17 (POCO 2412DPC0AG), log of build 99c770d8 with The Messenger: word that Android took a picture comes after 173-206 ms. "Draws along" and "with a time" did not help. The game itself stops after steam_api64.dll is loaded, as it did in the build before (23 and 34 pictures); cause unknown.
- b32e9e65: the trial remedies are gone. When pictures are taken up late, the app draws them into its own surface with OpenGL ES (native/dgscreen/src/canvas.rs), the way Bannerlator shows its picture. The log now tells apart when Android took a picture and when word of it came. For tests: "late": "1" in settings.json.
- Test on the Odin with "late": "1" (b32e9e65, fa288f10): right picture, 120 shown a second. A program without vsync draws more than is shown, as it should.
- Fixed: a rare crash at the start of a game (IllegalStateException, "Reading a state that was created after the snapshot"): Shelf was made by another thread while the first page was drawn. App.kt now makes the four lists first.
- New tab Tasks in the in-game menu (owner's wish, asked for by the tester): programs, processor share, memory, End task; Windows' own ones are only shown. Tested on the Odin: AIO ended with it, the app closed as after a normal end.
- Owner: background programs must be endable too, and new ones startable: New task (file, command, the tools of the Start menu) on the running desktop (Runner.start).
- App run 51720314436 (fa288f10): all jobs green. Installed on the Odin, sha f6702aae.
- Second log of the tester (Bleak Sword DX, 99c770d8): word from Android comes 200-208 ms after every picture, whatever was tried; 5 fps.
- Third log of the tester (fa288f10, Bleak Sword DX): Android took each picture after 7 ms, but our engine noticed only 190-230 ms later: it slept until its 250 ms time was over, while messages from the game woke it. So an eventfd does not wake it there; cause of that unknown. Now a socket pair wakes it, and after five late notices it looks by itself every 2 ms and writes to the log what its two ends are.
- Tasks tab: three pages as in layout A of the mock-up (owner's pick): Programs, Performance, Details (ui/LoadPages.kt, Runner.cores/facts). A core's share is what the game and this app use of it; Android tells no more.
- CI: Google's copy of Maven Central comes first, and the tests try again when a download is refused (429).
- App run 51723138903 (317e7649) all green, installed on the Odin (sha cd2478a1). Tested there with AIO: the three Tasks pages with real numbers, New task > Notepad over the running program, End task on it, End task on services.exe (its services went too, AIO went on at 120 fps); the new wake-up works, "noticed after 0.0 ms". Typed commands and Choose a file: not tried on the device.
- Merged to main 97b3c643 (11:27 PM EST, owner's word, backup ref main-before-updates).
- **Mistake, corrected:** the wake-up was not the cause. The tester's fourth log (317e7649) has the engine looking every 2 ms and still 170-230 ms late, with one core at 97 %. draw_windows() painted into a buffer of the display and then read all of it to see whether anything was there (Desktop::draw, `any(p != 0)`); on the Mali-G720 that memory is not cached, so 1280x720 points took about 200 ms, for each picture. On the Odin it is cached. The late notices were the engine being busy, not asleep. Lesson: look at how busy a thread is before guessing about sleep.
- Now: windows are painted in ordinary memory and copied only when something has changed; what a program paints under its own full 3D picture is ignored. The guesses are gone again (remedies, own drawing canvas.rs, socket wake-up). The log says how long the engine was busy at most.
- Details page sprang back up after scrolling (tester): its lines were one block to the list; fixed.
- App run 51726912989 (f30d9e9d) all green, installed on the Odin (sha 228803be): AIO 120 fps, engine busy for 1.7 ms at most, Notepad over the running program with typed text, the desktop: all right. Dragging a window not tried.
- 32-bit Wine files rebuilt with GCC (the 12 that scanners disliked): scan running, only crypt32.dll still disliked by the Bitdefender family so far.
- Scan of the whole app with 12 rebuilt 32-bit Wine files: 7 of 58, all repeating Bitdefender's guess, for crypt32.dll and bcrypt.dll. Built with -O1, -O3, -Os or with another maker's name they are disliked all the same. Owner: everything stays in the app for now; whether Wine is loaded at the first start (as Bannerlator does, whose app holds no Wine) is decided another time. The release job stops at such alarms, so that has to be decided before 0.5.
- Owner, 12:13 AM EST: merge and release. 0.5 is released with the parts of 0.4 (parts-7bbb1ef3); the labelled and the rebuilt Wine files wait, as they do not make the scan clean. The eight scanners with Bitdefender's guess are in pack/virustotal-known with the reason, and the release page says it.
- App run 51730260203 (9645a744) green, merged to main (backup refs/backup/20261225/main-before-0.5 = 97b3c643). First release run cancelled: owner, 12:18 AM EST, "skip the virus scan for now". release.yml has a switch for it now (scan, on by default) and takes a green run that differs only in texts; 0.5 does not claim to have been scanned.
- **Released 12:19 AM EST: v0.5 = Latest**, tag on 5e00864e (run 51730876824, scan left out), 7 APKs of 105 MB. Plain one sha256 875999eb..., own key, versionCode 28; checked: names, signature, sums of plain and PuBG. Installed on the Odin; not started there yet (its display was off). Same app code as f30d9e9d, with the parts of 0.4.
- **Proven by the tester, 12-25 (Mali-G720, f30d9e9d):** Bleak Sword DX 71-96 pictures a second instead of 5, FlatOut: Ultimate Carnage 54-57 instead of 4. The Messenger draws 119 a second and stops after about 3 s, just after steam_api64.dll is loaded; all its threads sleep and nothing waits on our side; cause unknown, he is asked for one run with Sync > Wine server.
- Wish: environment variables for all games at once.
- Resume: a short start of 0.5 on the Odin; the Mali tester's log; Wine inside or loaded at the first start (scan); making the repository public.

## 2026-12-24 8:30 PM EST — 0.4 released (main cd232f64, tag v0.4, Latest)

- App run 51701505020 green, main fast-forward (backup refs/backup/20261224/main-before-languages = d9d3a692), release run 51702014716, asset DirectGames-0.4.apk sha 46798165, downloaded, checked and installed on the Odin.
- Open: Crysis 3 tester on 0.4; whether Cyberpunk's sound stays; esync fix for Bannerlator's layers.

## 2026-12-24 8:24 PM EST — 0.4 cut (feat/languages, versionCode 27)

- User: "yes" to merge and release. New parts release parts-7bbb1ef3, made on GitHub (run 51700989172): only wine.tzst is new, its 1750 files are the ones tested on the Odin.
- Resume: app run of this commit green -> refs/backup/20261224/main-before-languages -> main fast-forward -> release.yml (run, tag v0.4) -> verify.

## 2026-12-24 8:17 PM EST — Cyberpunk: sound, settings; Wine's esync mended (feat/languages c66b68c5, installed)

- **Sound:** nine more starts of Cyberpunk 2077 (four of them with fresh caches) with the sound ring read from memory: never silent. The user's silent run (19:19) was its very first start and the only one with "esync_set_event write: Bad file descriptor". Not reproduced, so the cause is not proven.
- **Wine:** proton-wine b18cafe8 (run 51695565355): the test program's 112 errors in 461,000 events are 0 in 421,000. Two races closed: a waiter leaving a manual-reset event before the setter's write, and two threads using an object for the first time. ntdll.so 3c4d497b in the wine part (base2, base.json 0474257d); wine.tzst made by /root/scratch/dg/wine2/repack.py. **pack/PARTS still names the old parts: before the release a new parts release has to be made (on GitHub, not over the owner's Wi-Fi).**
- **"User settings data appear to be corrupted":** we ended a game 2.5 s after asking it to close, in the middle of its writing. Now one that no longer draws gets up to 10 s (one that already stood still: 4 s), and info says how it ended. Device: Cyberpunk "ended by itself after 1.2 s", settings whole.
- **Logs:** programs.txt: what every program did when the game was closed (processor time, busiest threads).
- **Crysis 3 (0.0.4):** a game that minimised itself never came back in that version (direct_SysCommand, f65a87d, 12-24 07:42). Fits a black picture after 3 frames; not proven, the game is not here.

## 2026-12-24 7:49 PM EST — Device tab finished and installed; Crysis 3 report; Cyberpunk's sound (feat/languages)

- 4d5eecb8: run 51695933057 green (all tests, wide and tall, de/ar/ja/ru looked at). Since the last entry: Copy stands beside the cross; panels run from right to left in Arabic too.
- **Cyberpunk's sound:** the one "esync_set_event write: Bad file descriptor" in its log can be made with a test program (112 times in 461,000 events): a waiter sees a manual-reset event and closes it before the setter's write. Harmless there, so not shown to be why the sound died. A fix for it and for a race at an object's first use builds on proton-wine staging/proton_11.19.1-DroidDeck/esync-first-use b18cafe8. Next for the sound: a run with the driver's log.
- **Crysis 3 (Telegram, POCO F5 class, Adreno 725):** DirectGames 0.0.4, DXVK 3.2.1, frame generation 2x on (LSFG 3.1), 32 bit: 3 pictures in 55 s, no crash, no error of ours. Cause unknown; first the current version, frame generation off, new log.

## 2026-12-24 7:36 PM EST — Device tab: language, all details of the phone, both in the logs (feat/languages, building)

**Why:** user: a Device tab in the settings with the language and a page with everything about the phone as in Bannerlator, the language asked at the first start, the same details in the logs, and the page has to flow with the app upright and sideways.
**Built:** `core/DeviceInfo.kt` + `core/CpuCores.kt` + `native/extra/vkinfo.c` (from Bannerlator); `ui/DevicePages.kt` (language list; details as cards, one column upright, two sideways, up/down move the page, Copy); `Setup` asks for the language first and has a button for it; `device.txt` in every game's log folder and in the app's log. Tabs measure their translated words now (they were cut in German: "Artw…") and can be moved sideways when even small letters do not fit. 62 new texts in all 32 languages.
**CI before this:** run 51693761159 (e629630e) built; "the pages in other languages" failed in both sizes because the test wanted to scroll to a tab; fixed.
**Next:** CI, look at the pictures (de, ar, ja, ru + device pages), install, user tries it.

## 2026-12-24 7:35 PM EST — the app in 32 more languages, logs on by default (feat/languages, build running)
- 0.3 is out: main = d9d3a692, release run 51692137391, tag v0.3, asset = file on the Odin (cb89d87d); backup refs/backup/20261224/main-before-gog-tab.
- User: "we have all language support like we do bannerlator? if not we need it thoroughly", "let's make logs on by default going forward".
- core/Words.kt: the code stays English, texts are translated when shown (ui/Text.kt stands before every Text and Toast), also sentences with names or numbers in them and the engine's messages; app/src/main/text/words/*.json, 604 texts, the same 32 languages as Bannerlator with its terms; Settings > Screen > Language, otherwise the phone's; Arabic from right to left; dates, game language and stores follow the choice. Tests: every language has every text with its gaps, every text of the pages is in the list, pages drawn in German, Arabic, Japanese, Russian. AI translations, not read by native speakers.
- Cyberpunk 2077 (added by hand, 108 s, 100 fps in the menu): the user lost the sound at the main menu. The phone's stream ran on; one "esync_set_event write: Bad file descriptor" in the same second (511925.583). Suspicion: a signal closed twice. To do: measure with the game, esync against "Wine server".

## 2026-12-24 7:09 PM EST — 0.3 cut (feat/gog-tab, versionCode 26)
- User likes the cards ("1 yes merge and release"). Resume: app run of this commit green -> install and look -> refs/backup/20261224/main-before-gog-tab -> main fast-forward -> release.yml with tag v0.3.

## 2026-12-24 7:07 PM EST — GOG tab proven on the Odin, polished (feat/gog-tab a7caf5c9, run 51690597094 all green)
- 68e6775c on the Odin with DOOM: a pretend game reported two invented achievements, both cards came with real icons over the game and left; GOG tab with Friends, Achievements (33, still 0 unlocked on the account), Pop-ups; "Nobody has this name at GOG"; Show me online seen from outside ("Playing - DOOM + DOOM II") and gone after switching off; Store tab and Stores > GOG > Friends; quitting ends everything.
- Polished: the name field opens only from "Add friend", the menu hides title and tabs while the keyboard is up, cards 6 dp lower.
- Not proven: a chat and a request with a real second person, the sound heard by the user, a real achievement.

## 2026-12-24 6:55 PM EST — GOG tab and achievement cards (feat/gog-tab 68e6775c, build 51689096716 running)
- 0.2 is out: main = da70be86, release run 51688415486, tag v0.2, file identical to the one on the Odin (b62f6683). Backup refs/backup/20261224/main-before-gog-online.
- User: "like part of the in game side menu for gog games only", "build it all and let me know when it's all done and ready, working to test", "in game achievements popups like we do in bannerlator".
- Built: native/stores/src/shop/gog_social.rs (achievements, friends with their games, requests, asking by name, chat, news; formats from GOG's own chat page), comet tells its news (run.rs), the Steam pages serve GOG too (LocalStore), GOG tab in the in-game menu, Achievements in a GOG game's Store page, Friends in the GOG store, "Show me online" (GOG adds "Playing - ..." itself, renewed every minute), cards at the top right in gold for achievements and cyan for messages with a short sound of our own, "Pop-ups" switch. Steam uses the same cards.
- Checked with GOG's server: achievements of DOOM (33), presence, and that invites, answers, rooms and chat take our requests ("Can't invite yourself"). The user has no friends at GOG, so a real chat needs a second person.
- Next: install, a pretend game (scratch comet/fake.py) reports an invented achievement to see the card on the Odin.

## 2026-12-24 6:38 PM EST — 0.2 cut (feat/galaxy, versionCode 25)
- 30eace83 on the Odin, DOOM's Windows cleaned of Galaxy before: started from the app, signed in by itself, match list after 25 s, user joined a deathmatch with a Steam player ("worked"), 120 fps, 6.3-6.5 GB. App 104.5 MB (+1.3).
- Added: no waiting without a connection (not tried without one), version 0.2, release text. User said yes to merge and release.
- Resume: app run of this commit green -> install and check -> refs/backup main-before-gog-online -> main fast-forward -> `gh workflow run release.yml --ref main -f run=<run> -f tag=v0.2`.

## 2026-12-24 6:35 PM EST — GOG games go online without GOG Galaxy (feat/galaxy 30eace83, build 51686288196 running)
- Galaxy itself worked in the end (needs Microsoft's own C++ files beside it, because an exception inside another one breaks Wine's) and DOOM played online with it, but it took about 2.8 GB of memory and 20 seconds. User: "find a way to launch the games with online gog galaxy without the huge client and memory use".
- Tried by hand: comet 0.4.1 (imLinguin, Apache-2.0) with the store's sign-in answers on port 9977. DOOM: "Successfully signed in", cooperative match with three others at 120 fps, stats and achievements sent, 26 MB. User-proven.
- Built: native/comet (comet as a library, see its CHANGES.md) inside libdgstores, Gog::more("galaxy"/"ended"), stores/Galaxy.kt (one copy of GOG's libraries for playing together, 27 MB loaded once; a service of the name games look for, wine/galaxy/service.c, 4 KB), "GOG online" in a GOG game's Store page, on by default. The option to install Galaxy is out again, so is lending the sign-in (GOG keeps a refresh token good, checked).
- Kept from the first try: the guard for shared Windows files, and missing ones come back (Sharing.mend).
- Odin cleaned: Galaxy, its data, registry entries and Microsoft's installers gone from DOOM's Windows (registry from the copies made before).
- Next: install, DOOM started from its picture with nothing by hand, second GOG game, size of the app.

## 2026-12-24 5:52 PM EST — GOG Galaxy beside a GOG game (feat/galaxy, build running)
- Why: DOOM + DOOM II's online play signs in through GOG's own client ("Galaxy Service is not installed properly"). User: "add an option to install gog galaxy", "have it use the gog store login so users don't have to re login".
- Found by hand in DOOM's desktop: Galaxy 2.1.13.83 installs and runs in our Wine; it needs mfc140u (our Visual C++ 2015-2022 part) and its own last step `GalaxyClient.exe /firstRun /installationSource=usedefault` (its service). Its sign-in is HKCU\Software\GOG.com\Galaxy, refreshToken, plain; proven with a made-up value (GOG answered "Invalid refresh token").
- Bug on the way: its Visual C++ setup, started from the desktop, deleted 20 files (vcruntime140, msvcp140 ...) out of the Wine all games share, because Wine's server deletes what a link points to. "Run installer" was safe before (loosen), the desktop and a store's own setup steps were not. Files put back on the Odin by hand.
- Built (f3cc56c8): stores/Galaxy.kt (one copy for all games in files/galaxy, silent install, started without its window before the game), gog.rs (lends the refresh token, takes back the newer one, with test), native/extra/share.c (guard in Wine's server: delete removes the link, write makes a copy; tested on the phone alone: 18 checks, 4 of them fail without it), Saves without Galaxy's own data.
- Not covered: Wine for x86-64 (its server runs in Box64); there the desktop gets files of its own instead.
- Resume: CI run 51681005268, install, DOOM > Store > GOG Galaxy > Install, check sign-in, multiplayer and memory.

## 2026-12-24 5:29 PM EST — 0.1 released
- https://github.com/The412Banner/DirectGames/releases/tag/v0.1, tag = main bc1ccaaf, app run 51677671461 (all five jobs green), put together by release run 51678396679. Backup of main before: refs/backup/20261224/main-before-icon.

## 2026-12-24 5:26 PM EST — GOG proven by the user: DOOM + DOOM II; its online play needs GOG's helper (feat/stores)
- User: downloaded from GOG in the app, "ran fine" (Vulkan, 120 fps, controller), and asks why multiplayer cannot sign in.
- The game's own kexGalaxy.log: "Failed to authorize with Galaxy client: Galaxy Service is not installed properly or fails to start"; kexPlayfab.log: "Login failed (Galaxy Auth token is invalid)". GOG games ask GOG Galaxy's background program on the PC for a ticket; there is none here.
- Way: [comet](https://github.com/imLinguin/comet) (Apache-2.0, Rust, used by Heroic) stands in for that program, with a small stand-in Windows service; it needs the GOG sign-in the app has. It would bring achievements and leaderboards too. Whether DOOM's servers then let the game in is not known. Offered, not started.
- bc1ccaaf installed 5:24 PM EST (version 0.1, new icon), starts.

## 2026-12-24 5:18 PM EST — Icon and logo; lists that never came to rest (feat/stores)
- User asked for a logo, an icon and names; picked icon 1 (a direction pad whose right arm goes forward), name stays. icon_front/back/mono/small.xml, docs/logo (source icons.py), README header. Other sizes and a social preview picture in Download/DirectGames-logo.
- The hanging home test is explained by its own record: `Lines` in ListPlace.kt kept moving the list to a whole line while something else moved it back, for ever: the options' Controls tab, sideways. On a phone that would redraw without end. Each way is gone only once now, until a finger moves the list.
- 0.1 was not published by the run of b9bbc8f (stopped for this); it follows with both.

## 2026-12-24 5:09 PM EST — README rewritten, release 0.1 (main)
- User: "so what is this project and what can it do, offer now? update the repo readme accordingly", then "make a 0.1 release on the repo as well".
- README: what it is, what it does (games and stores, picture, playing, under the hood), Snapdragon and Mali side by side, where it stands, storage measured again (780 MB installed, Wine 480, x86-64 Wine 330).
- 0.1: versionName 0.1, versionCode 24 (never below that from now on). The packed parts lie in the release named in pack/PARTS (uploaded once); `.github/workflows/release.yml` puts them and a green app run of the same commit together and publishes, so no release goes over the owner's Wi-Fi again. apk.sh gives the same file from the same parts every time.

## 2026-12-24 4:47 PM EST — Mali help, smaller app, doubled frames merged to main
- User: "main and put the main build in my downloads folder". On the Odin since 4:31 PM EST as 5a2f5d97; after it only the log, a workflow taken out and test code. Backup: refs/backup/20261224/main-before-mali. No release.
- Checks: everything was green for 59bb8fb1; for the commits after it all but one: the home tests held sideways sometimes never end ("a game has controls of its own": Compose keeps asking for frames after the Controls tab is opened). It is not new, it also ended the two main runs before. To find: whether the app itself keeps drawing there (battery); the test now writes down what is busy.
- Nightlies: release dxvk-malibridge is out (5d709e9f, 10.6 MB; Latest stays the nightly).

## 2026-12-24 4:32 PM EST — Horizon plays with converted textures (feat/stores)
- 5a2f5d97 installed 4:31 PM EST (47e313e1, 103.2 MB). Horizon Zero Dawn with DG_TEXTURES=small on the Odin: from the menu into the first scenes, 75 s, faces, fur, wood and snow look right (3 screenshots), 47-120 fps with the processor as the limit, no "Heap too small", no crash. Left paused in the background, as the app does it. The test variable is out again.
- In the test place with the AIO: DXVK MaliBridge 3.2 (our build of its source) draws D3D9/10/11, DXML 0.4.0 D3D9/11, both with converted textures as well.
- Nightlies: release dxvk-malibridge being built there (run 51670426097).
- Not tried on a Mali phone; choosing the new downloads in the app itself not tried (the Odin does not show them).

## 2026-12-24 4:23 PM EST — Horizon with converted textures: right picture, then a crash; found (feat/stores)
- 59bb8fb1 installed 4:20 PM EST. Horizon Zero Dawn with DG_TEXTURES=small on the Odin (variable set for the test only, taken out again): menu background looks right (user's screenshot), ~96 fps; then the game's own crash report.
- Cause (its wine.log): "Heap too small for the texture": 2048x2048x36 BC1. BC1 became ASTC, twice its size, but DirectX 12 games lay out their heaps for the sizes they know. For vkd3d-proton BC1 now becomes ETC2 RGB8/RGB8A1, exactly as large (MaliBridge's quick variant, 38.7 dB, 19 ms for two 2048x2048 on the Odin); DirectX 8-11 keeps ASTC (61 dB, 7 ms). All other kinds have the PC's size already.
- User: DXVK MaliBridge goes to the public Nightlies page. Prepared: /root/src/nl/Nightlies-mb branch tmp/dxvk-malibridge (workflow + text), not pushed; first the build of our own workflow is tried on the Odin.

## 2026-12-24 4:14 PM EST — All help for Mali: textures by the graphics chip, more drivers, DXML (feat/stores)
- User: "I want all Mali help available in app".
- Textures (native/dgvk/src/convert.rs, textures.rs): where a chip cannot read BC1-BC7, it now converts them itself. Kept packed: ASTC 4x4 for BC1/2/3/7, EAC for BC4/5, ASTC HDR for BC6H where the chip has it: a quarter of the memory of plain points (BC6H an eighth). Else plain points, made by the chip; the processor's old way stays for the rest. Shaders: MaliBridge's, unchanged. Ours run in command buffers of our own that are put before the game's in vkQueueSubmit/2: nothing of the game's state is touched, and data written after recording (DirectX 12) counts.
- Tested on the Odin with DG_TEXTURES (Turnip and Qualcomm's driver): a test in convert.rs sends every kind (odd size, two layers, long lines, offset) and compares with the processor's result: plain = exact (BC3 to 1/255), small = 34-61 dB, BC6H 40 dB. DiRT Showdown (32-bit, D3D11) looks right at its title; Horizon Zero Dawn (D3D12) runs, its picture not judged yet. A 32-bit game with a driver that places memory by itself could not map memory once textures were ours: fixed (vkMapMemory2 is passed on).
- The Mali sheet's first line is a choice now: Automatic, Small, Best picture, By the processor. All other switches keep AIO's D3D12 cube drawing, too.
- Download list, only on Mali: faux123, HonoVK, DanishSalute (Mali-G1) drivers; DXML 0.4.0 from Orion-Packs (bare files are recognised now).
- DXVK with MaliBridge's changes: only its source is public, built by a workflow in Nightlies (release dxvk-malibridge); the first build was tried here. Its DirectX 12 (MLD3D) is not published.
- Not tried on a Mali phone yet.

## 2026-12-24 3:55 PM EST — Slow frames fix proven on the Odin, 103 MB app tried (feat/stores)
- b1f51c98 (CI 51663801449 green: build + 4 test jobs) installed 3:53 PM EST, 49a1070c, 103.0 MB.
- DiRT Showdown at its title screen, no limit, vsync off, GPU 99 % busy, 120 Hz. Old build: game 182.5 a second, display **60.2**, most pictures stood for 2 refreshes. New: game 181-184, display **120.4**, 1204 of 1204 for one. So the fault was there on every phone as soon as the graphics chip is the limit and vsync is off, not only on Mali.
- The app without its unused code: games page, art, stores (all five signed in), settings, a game's options, HUD with GPU load and heat, start, pause, quit: fine, no crash. Not tried in it: a controller in a game, adding Lossless.dll, a download, a store's sign-in page, Steam start by SteamLite.
- Open: the Mali phone's own result, merge to main (user's word), GPU texture unpacking for Mali (offered).

## 2026-12-24 3:43 PM EST — A Mali sheet, only on Mali phones (feat/stores)
- User: "I like the Mali menu though. adreno guys shouldn't see Mali stuff". `core/Mali.kt`, a line "Mali" under System of a game and under Components in the settings; on other chips neither the line nor the Box64 preset "Performance (Mali)" is shown, and stored choices do nothing.
- For any driver, done by dgvk/DXVK: unpack textures in the app (DG_TEXTURES), graphics memory (DG_MEMORY, 512 MB-6 GB), graphics card games see (custom ids for DXVK), hidden driver features (DG_HIDE). Only shown with a PanVK driver: black triangles fix, geometry memory, tile memory, job size (variables of FristOneRR's v1 read-me, as in Bannerlator; his newest driver has dropped them).
- Tried on the Odin in the test place, D3D11 and D3D9: every one keeps drawing, except hiding transform feedback, without which DXVK has no D3D10/11: left out. D3D12 cube does not run in the test place at all today, so not tried there. Not tried on a Mali phone.
- CI: HomeTest needs 7-8 minutes, the 9-minute limit killed two runs of main; tests are now their own jobs (menus, home upright, home sideways, rest).

## 2026-12-24 3:36 PM EST — First Mali phone; slow graphics chips show more of their frames (feat/stores)
- **Mali works:** Telegram tester Bilal Diarra, Xiaomi Redmi 22101316G (Dimensity, Mali-G68 MC4, Android 14, 7.4 GB): Assassin's Creed Brotherhood (D3D9, DXVK Sarek, PanVK faux123 v2.1.0-beta-13, 960x540) 170 s, 2714 frames, LSFG tried too, no crash. He says Dragon Quest Builders is smooth as well (log not here yet).
- Found in his screen.log: the game draws 13-25 a second, the display gets a new picture only 10-12 times, also with frame generation off and nothing "left out late". Reading of the code: without vsync we always showed the newest frame, the one the chip had only just begun, and waited for it from the start each time. Now the older one that is done sooner stays in front while the chip lags behind (`replaced` in engine.rs, unit test). Not measured yet.
- 103.0 MB app (e0e3857b, 48d86102) installed 3:35 PM EST, starts not tried yet.

## 2026-12-24 3:27 PM EST — Smaller app: about 103 MB instead of 135 (feat/stores)
- User: keep the APK near 100 MB; of the ideas given "just do 1 and 2 for now" (unused code out, Wine packed tighter; not: Box64 and the old-game extras as downloads).
- 1: R8 is on for every build now (`small`, before only for releases): app part 34.8 -> 10.1 MB (trial run 51660457870). WipeCheck and Wipe are kept by rule, as they are run on their own before an install.
- 2: pack.py puts files of one name beside each other and uses zstd 22 with a 128 MB window: parts 100.2 -> 92.9 MB, Wine 57.2 -> 50.3 MB. Contents compared file by file for Wine, helpers, extras: the same.
- To test: everything that is called by name from outside (stores, HUD's GPU readings, controllers, Lossless), unpacking on first start.

## 2026-12-24 3:14 PM EST — Pause and speed merged to main
- User: "merge to main and build main". Tested build 338c42a3 (CI 51648850236 green, on the Odin since 2:04 PM); only this log after it. Backup: refs/backup/20261224/main-before-pause. No release.
- Open: speed hints not yet seen at work, display off while playing, the menu's Pause line, sound during a pause heard by the user.

## 2026-12-24 2:10 PM EST — Pause proven on the Odin, memory measured (feat/stores)
- Main CI 51647739124 (c4f7e7c) green. 338c42a3 installed 2:04 PM EST (4122a36b).
- Pause (AIO, DiRT Showdown): on leaving, all 11 processes stand still, 0 % processor, GPU busy 3 %; notification "Paused"; Resume goes on; Quit game while paused leaves nothing behind (1 s). Sound: the game's stream is a shared one in audioserver and only runs dry (Avail below 0); by that it should be silent, not heard by anyone yet.
- Memory, 6 starts in a row in the same app process: after each 0 game processes, GPU memory back to 308-315 MB, free 9.6-10.0 GB, the app itself 163-174 MB without growing. DiRT Showdown took about 1.4 GB while it ran.
- Not seen yet: the speed hints at work (both tests held their frame rate, then nothing is asked for; look for "DirectGames speed" in logcat during an uncapped game), display off while playing, a long pause, online games (they lose the connection while paused).

## 2026-12-24 2:04 PM EST — Pause in the background, full speed asked for (feat/stores)
- User asked whether logs are scrubbed, memory is given back after a game, the app asks Android for speed, and whether games pause in the background. Found: logs yes; speed only the "game" category; no pause at all.
- Built 338c42a3: leaving the app or switching the display off stops every process of the game (SIGSTOP); coming back shows "Paused" with Resume and Quit game. Also "Pause" in the menu. A game that is only starting goes on until it has started. The notification says "Paused".
- Speed: GameManager state (starting/playing/none), game mode config (no smaller picture, no frame cap from the phone), hints for the busiest threads on the Snapdragon 8 Elite (DroidDeck's, by way of Bannerlator).
- To test on the device: processes stand still, sound silent, back again, quit while paused, display off; memory before and after several games. Bannerlator ends its whole app after each game (XServerDisplayActivity:6342), DirectGames does not.
- Resume: CI 51648850236 -> early.sh -> shipnow.sh.

## 2026-12-24 1:55 PM EST — Merged to main
- User: "yes" to putting today's work on main. Tested build 88429b50 (CI 51645433630 green; GTA IV, Horizon Zero Dawn, Titanfall 2, The Crew 2 started in it or the builds just before). Backup: refs/backup/20261224/main-before-translators. No release.
- Open: a real game on x86-64 Wine, controller and saves there; cnc-ddraw and dd7to9; GPU % on a phone that hides it (tester); GTA V's label; real mod loader; removing a store game on the device; the virus backups on the SD card (delete = user's word); AIO's title bar (own repo, waits for the user).

## 2026-12-24 1:42 PM EST — The Crew 2: D3DGear off (feat/stores)
- User: The Crew 2 starts and closes, twice. Log: D3DGear64.dll loads, one frame, end by itself = the crash known from Bannerlator (12-08). Its library is switched off for TheCrew2.exe / TheCrew2_BE.exe only, as the user wanted it there.
- Installed 1:41 PM (0d1435b9). USER-PROVEN 1:52 PM: The Crew 2 runs (screenshot, Ubisoft logo over the ocean, 30 fps).
- A game's own WINEDLLOVERRIDES (Environment variables) now comes on top of ours; before it replaced them all.
- Horizon Zero Dawn: 1280x720 full screen now, 120 fps (log 1:3x PM). Titanfall 2 ran 59 s, closed by the user. CI of 0f272cc7 green.

## 2026-12-24 1:28 PM EST — A game's window as big as the screen fills it (feat/stores 0f272cc7)
- User: Horizon Zero Dawn starts now (Visual C++ came by itself on the third start), but in a window: outer 1280x720 with title bar, picture 1268x682, though the game calls itself "Borderless".
- winedirect.drv (window.c, direct_WindowMessage): a top-level window with a title bar that covers the whole screen loses title bar and edges and is set to the screen's size, by its own thread; not maximized windows, not the desktop with a taskbar, at most 4 times per window. Runs 51642705252 (arm64ec), 51642711895 (x86-64).
- Proven with a small D3D9 window on both Wines (64 and 32 bit): 1280x720 and 1292x758 fill the screen, 1000x600 and a maximized one stay as they are; AIO unchanged. Installed 1:28 PM (sha 25ee9ac1, WipeCheck SAFE). Not yet seen with Horizon.
- CI of 6e09bead failed only because the tests ran over 6 minutes; they run side by side now, limit 9.

## 2026-12-24 1:15 PM EST — Component downloads are tried again (feat/stores 6e09bead, installed)
- User's 2nd start of Horizon Zero Dawn: same message, because only the 64-bit half of Visual C++ 2015-2022 had come (13:07:47); the 32-bit one failed within half a second, reason unknown (nothing in the system log). All six installers download and unpack fine on the device outside the app, twice.
- Now: three tries for each file, less memory, and the reason is shown on the error screen. Installed 1:14 PM (sha fa959316, WipeCheck SAFE); user starts Horizon next.

## 2026-12-24 1:02 PM EST — Visual C++ with MFC, controls for each game (feat/stores 1996ca0a, installed)
- User: Horizon Zero Dawn says "The game needs mfc140.dll"; "why didn't it happen automatically", "isn't there a win component for this", "why no controller tab for games settings".
- Windows components: Visual C++ 2012, 2013, 2015-2022 = MFC only (Wine has the rest), taken out of Microsoft's own installers (core/Cabinet.kt), downloaded when a game's files ask for it. Proven on the real installers here, not in the app. MFC 2010 is packed another way (LZX) and left out.
- Options > Controls: all of the app's Controls for one game (core/Handling.kt); what equals the app is not kept. The in-game menu's Controls now change that game only.
- Installed 12:59 PM (sha 626800f6, WipeCheck SAFE). CI 51638972451: see next entry if it failed.

## 2026-12-24 12:50 PM EST — Floxif virus gone from the Odin; build cce274c0 installed
- By the user's order the other 41 files repaired too (same tool, all accepted by their checks or without one), backups beside the others. Carriers removed from DirectGames (Streets of Rage Remake), Bannerlator (xuser-1), the SD card's root and Download. Rescan: 0 infected of 1,035 Windows files on SD + internal storage and 5,266 in both apps. The five 3D tests are byte-identical to the release.
- Installed 12:46 PM: cce274c0 (sha 920757f6, CI 51635613881 green): version/winmm/dinput(8)/dsound/xinput1_3/msacm32/dbghelp/winhttp beside a game are used without a switch. Not seen with a real mod loader yet.
- Idea, not asked for: DirectGames could check a game for this virus when it is added.

## 2026-12-24 12:46 PM EST — GTA 4 freed of the Floxif virus on the Odin, game ran fine after (user, 101 s, ~118 fps, no virus trace, 0 new infections)
- User's order: back up, repair, see whether the game still works. 5 files repaired, backups + list in /storage/7B7F-E3AA/Virus-backup-20261224 (.vir), symsrv.dll(.000) and pagefile.pif removed. Other 41 files NOT repaired yet (list /root/scratch/virus/infected.txt, tool clean.py).
- Run before: ARM Wine, 120 fps. Build cce274c0 (mod loaders beside a game) staged, not installed until the test is over.

## 2026-12-24 12:26 PM EST — x86-64 Wine runs inside the app (feat/stores eec11e3a, installed, not on main)
- Installed 12:24 PM (sha fd9bec85, WipeCheck SAFE). Added 11.0-19.1-x86_64 through Settings > Components on the Odin (about 25 s with download), AIO D3D11 on it: 120 fps (display limit), HUD fine, closed by the user normally, logs name Box64 0.4.5 Extreme.
- Found and fixed: the first start failed (ENXIO) because a socket of wineserver in the pattern was copied; an added x86-64 Wine no longer becomes the choice for all games. The general Wine on the Odin was set back to Recommended.
- NOT tested in the app: a real game, controller, saves moving between the two kinds, SteamLite and store starts on x86-64 Wine, sound heard by ear.

## 2026-12-24 12:35 PM EST — x86-64 Wine works outside the app; in the app next (feat/stores f89744a3)
- Box64 (native/box64, 37a6acf7a + android.patch, workflow box64.yml): signal mask kept over longjmp, qsort_r, new wrappers for libaaudio, liblog, __system_property_get. Community 0.4.x builds hang, so only ours is offered for x86-64 Wine.
- Proven in the test place (Odin, script runs): AIO dx7-dx12, Vulkan, OpenGL (64 bit), dx7-dx11, OpenGL (32 bit); sound in real time (64 + 32 bit); video files (64 + 32 bit); https; controller DLL loads.
- Parts: base/box64.tzst (Box64 + x86-64 FFmpeg, 5.5 MB), winedirect.tzst has 11.0-19.1-x86_64, pads.tzst has x86_64. Libraries for Box64 must be linked with --pack-dyn-relocs=none.
- App: core/Kind.kt; a game has one Windows folder per kind of Wine (windows / windows-arm / windows-x86, kind.txt), saves move along. Catalog offers 11.0-19.1-x86_64. NOT yet run inside the app.
- Tester Dante (OnePlus, 8 Elite, Android 17), logs read: GTA V plays (~31 fps), GTA IV and Cyberpunk stop at start with mods and replaced protection files (cracked copies: not looked into). Log flood of NtUserActivateKeyboardLayout silenced.
- User 12:15 PM: all stores signed in (GOG + Xbox fixes confirmed). Leftover own-steam-387860 is gone from the device by itself.

## 2026-12-24 9:40 AM EST — x86-64 Wine: starts, not usable yet (feat/stores, test place only)
- Done: winedirect.yml input `kind=x86_64` builds our display part for x86-64 Wine (run 51603819168, green). App 7ca782c0 (D3D10/D3D7 labels) INSTALLED 9:26 AM, WipeCheck SAFE.
- Test place /data/local/tmp/dg: `w` = DroidDeck-Proton 11.0-19.1 x86_64 (v21), `pfx64`, `x64run.sh SECONDS PROGRAM...` with BX=box64-N (1 = 0.4.2, 2 = 0.4.5-415416f2b, 3 = 0.3.8, 4 = Bannerlator's 0.4.5-gst, 5 = nightly d5b6f5b64) and XE="extra variables"; `svc.sh` switches off the services Bannerlator's "Essential" does. Copies in /root/scratch/dg.
- system32 and syswow64 must exist before `wineboot -i`; Windows is then set up in about 65 s.
- Problem 1 (all 0.4.x, any preset, also without the dynarec): the driver service process (winedevice, MountMgr) stays with SIGUSR1 blocked, so the server's wake-up for a pipe read never arrives; each service times out after 10 s and explorer comes very late. strace shows a mask restored from an old value (looks like a siglongjmp inside Box64), not from Wine's own calls.
- Problem 2 (0.3.8, no problem 1): explorer loads winedirect.drv and our Vulkan part, then hangs in vkCreateInstance on a mutex.
- Then still needed: x86-64 winegstreamer/FFmpeg, controller DLLs (x86-64), OpenGL, the app side (Kind.X86 is known; only the Box64 tab shows).

## 2026-12-24 9:27 AM EST — Translators, DXVK sub-menu, GPU %, clean removal (feat/stores, installed, not on main)
- Why: user: "fex and box presets", then "split with 2 tabs, fexcore and box64 ... box64ec and cross86 ... depending on which type of wine"; "simple settings for dxvk per game and all ... without bloating the menus"; GPU % "—" on some 8 Elite phones; "when games are removed, they clean up their folders right?".
- Built: 5581f0fa (translators + presets as in Bannerlator, removal, GPU readers), 76700435 (DirectX 8-11 sheet, D7VK 2.5 / cnc-ddraw 7.1 / dd7to9), next commit = D3D10 only when DirectX 10 made the device (looks at the caller's stack), D7VK shown as D3D7. CI 51602505868 green, INSTALLED 9:18 AM (sha 07b8a73a, WipeCheck SAFE).
- Presets: core/Presets.kt. FEX default Performance (TSO), Box64 default Extreme, Cross86 its own four. Box64EC = registry Wow64\\amd64 "box64ec.dll" (Bannerlator's way); Box64 for 32-bit = HODLL wowbox64.dll. Box64EC 0.4.5, Cross86 0.1.0, Box64 0.4.4 come with the app (+4.5 MB).
- Device test without the app (Odin, AIO cube, loaddll log): Box64EC dx11/dx9, Cross86 dx11 + 32-bit dx9, wowbox64 32-bit dx9, D7VK dx7 all draw. dx10 = D3D10, dx11 = D3D11. NOT tested: cnc-ddraw, dd7to9, the new sheets on the phone, GPU % on a phone that blocks it, a real game on the new translators.
- Removal: Windows folder, caches, art and logs go; saves become a backup and come back when the game is added again (kept.json). Leftovers of older versions are cleaned at the start (own-steam-387860, 80 MB, should go at the next start). "Stop and delete" in the download list removes the half-loaded game.
- Local packs: /root/scratch/dg/packx.sh NAME FOLDER packs a part anew.
- Open/next: x86-64 Wine (needs our display, sound and controller parts for x86-64 + Box64 for Android), then only the Box64 tab shows for it.

## 2026-12-24 8:09 AM EST - feat/stores merged into main (owner: "put this all on main now")
- main 1b634b22, its content equals the branch 3c5ceaaf (= tested build a598ce44 plus README and logs). Backup: refs/backup/20261224/main-before-stores = 69c8753c. No release, no tag.

## 2026-12-24 8:07 AM EST - a598ce44 installed (sha bd66d613): windows and touch as in Bannerlator
- Owner's points: windowed games had no title bar and no edges (ClipClientSurfaces said the 3D picture is all there is; the frame is kept now, as in our Wayland driver); they open on the desktop; "minimize" is ignored where there is no taskbar; double tap on the title maximizes (proven on the display in AIO). AIO's second bar is painted by AIO itself.
- Desktop icons and Start menu entries never showed: a length in our shortcuts was 2 too high. Fixed, rewritten once in every game.
- Resizing: steps of 40 ms and a window is shown when it is painted. The arrow of the program under the pointer comes back.
- `Touch.kt` rewritten by Bannerlator's rules (far apart = drag, close = wheel, second finger taps = right button, long press then drag). Tested as code; two fingers cannot be sent by a script, so the owner's hand is the test.
- README rewritten, the full credits are in docs/CREDITS.md.

## 2026-12-24 7:36 AM EST - c50097f1 installed, HDR and pointer proven on the display
- On the Odin's display: AIO's HDR page "HDR10 ON, DXGI max 418 nits" (DXVK 2.4.1 reads the real brightness), HUD "D3D11 HDR", dataspace BT2020 PQ in the display's report; pointer by touchpad hits what it shows; 1203 of 1203 pictures stood for one refresh; Android's bars hidden; "Get layouts" keeps place and selection after a preview; Dark Souls shows its own pictures; app idle at 0 % in a long list.
- Fault: the HUD stayed on D3D10 once a D3D10 test had run in the same program (libraries stay loaded). Now read when a device is made. AIO's list window draws every cube into its own D3D11 window, so D3D11 is right there.
- CI: the app is handed over before the tests (`early.sh`, `shipnow.sh`). A Robolectric test of a plain long list never became idle; on the device the same list uses no processor time, so the test covers the lazy list only.

## 2026-12-24 6:52 AM EST - HDR, frame times, clipboard, typing, pointer, drives (feat/stores 3fc3d503, winedirect run 51578038098 green, app run 51579077900)
Owner's order 6:35 AM ("I want it all added") and what came during the work:
- **Pointer** ("the cursor is not where it shows"): our arrow started in the middle, Windows' pointer at 0,0, and ours ignored that a game keeps the pointer in its window. Now both start at one place, every event says where the arrow is, and Windows answers when it disagrees; a press goes where the arrow is seen.
- **HDR10**: dgvk offers it (`DG_HDR`), the game's layer gets the HDR colour space and the game's metadata, Windows gets an EDID with the display's nits and "HDR on", setupapi is loaded because DXVK 2.4 reads the EDID with it but does not load it. Switch Settings > Screen > HDR (only on HDR displays, off at first), the HUD adds "HDR". Effects, upscaling and frame generation are left out for an HDR picture.
- **Frame times**: `VK_KHR_present_id` + `present_wait` (`dgvk/src/timing.rs`); DXVK and VKD3D use them by themselves. `DG_TIMING=0` switches it off for comparing.
- **Clipboard** (text, both ways): the phone's text is only announced; it is read when a program pastes.
- **Keyboard in text boxes**: comes up when a text box is touched and no keyboard is connected; Settings > Controls.
- **Exact interface names** (`dgvk/src/api.rs`, Bannerlator's way): D3D8/9/10/11/12, DDraw, OpenGL, Vulkan; the newest moving picture counts (the owner's AIO picture said D3D11 for DirectDraw).
- **Windows' edges**: can be taken 16 points beside the window (they are 4 thin).
- **Drives for every game** (owner's order): D: Downloads, E: internal storage, F: SD card, G: the game's folder, H: and on others; named icons on the desktop.
- Proven without a display (headless, Odin): Start menu by relative movement, resize beside the edge, paste + copy in Notepad, typing signal, D3D8/9/10/11 names, HDR10 screen buffers in AIO --hdr, DXVK with presentWait. NOT yet on the display.
- In the works (branch feat/layout-images): pictures on on-screen buttons, "Get layouts" keeps its place.

## 2026-12-24 12:15 AM EST - Android's bars hidden everywhere (owner), cloud look after a quit proven
- Owner: status and navigation bar must be hidden. Now in all pages and panels (`play/Whole.kt`), a swipe from the edge shows them for a moment.
- Device-proven on aa6d51fd: after quitting Dead In Bermuda the cloud was compared (cloud.json 12:12 AM), Frames 33463, no personal data found in 30 log files. A real save going up is NOT proven yet (no new game was started).
- Steam's own `steam_autocloud.vdf` no longer counts as a save (87 shop tests pass).
- Owner went to bed; testing goes on in the morning. Open: real save up/down, share zip, Lossless.dll from Steam, save import, friends list, portrait look; Epic/GOG answer; Amazon/Xbox sign-in; remove Dead In Bermuda after the save test.

## 2026-12-24 12:10 AM EST - aa6d51fd installed (sha ad4a322b), more proven on the device
- Device-proven: Get layouts (shared list), layout editor (move, button sheet, Add, delete), install from the store list, Dead In Bermuda with SteamLite at 120 fps (German only because the game saved it at an earlier start; the owner changed it in the game's options).
- "99 %" for 80 s = the SD card: 60 MB with fsync 42 MB/s, 250 MB 3.4 MB/s, also by plain dd. The list now says "Writing to the SD card" (next build).
- Running: owner plays Dead In Bermuda; after it closes check cloud.json, result.txt, scrubbing, share zip. Remove the game afterwards.

## 2026-12-23 11:59 PM EST - Brawlhalla through Steam works; two faults found while quitting it (feat/stores, build next)
- Device-proven (24a54164): Brawlhalla with SteamLite (error 17 fixed by the record for Steamworks Shared): game menu at 120 fps, achievements list in the game (2 of 65), "Closing the game", all processes gone, logs folder filled (31 files).
- FAULT: the frame count was read after the game's window was gone, so it was always 0 after a quit: the cloud upload was skipped ("if shown") and result.txt said "Frames: 0". Now counted while it runs.
- FAULT: the scrubber left Steam's short account number (`userdata/N`, `for user N`) and home network addresses. Fixed + tests; older logs are cleaned again before sharing (mark ".clean" has a rule number).
- "Record logs" was switched ON for this test in the owner's app (was off).
- UI since 11:25 PM: same size on every phone, pinned tabs, L1/R1 L2/R2 signs, Settings > Controls and > Logs, Saves tabs, save import/export, Cancel at start, errors close by themselves, Steam online sign.
- Next: install, quit test with cloud, share zip, editor, Get layouts, Lossless.dll from Steam. Epic/GOG wait for the owner's answer; Amazon/Xbox need his sign-in.

## 2026-12-23 11:25 PM EST - user feedback build (feat/stores b420ab8a, run 51508777590)
- User tested while I did: likes it; asked for Orientation (in, Settings > Screen), layouts import/builder (in: Winlator .icp/.icpx, 71 shared ones all read, own editor in game and in Options, share as .icp), closing texts (Closing the game / Syncing saves with Steam / Backing up saves), Saves page tabs (Added + each store).
- Device-proven tonight with the real Steam account: library 130, installs to SD (90 MB/s), SteamLite (17 s to the game, 120 fps, clean end), Goldberg (and the game's own DLL back afterwards), guides in the game, keyboard and mouse mode.
- Fixed from tests: achievements list while SteamLite runs; Windows gets the phone's language (LC_ALL).
- Open: cloud saves with a real save (after a quit the look seemed not to run), achievement notes, Lossless.dll from Steam, Epic/GOG (asked: may sign out BL), Amazon/Xbox need the user's sign-in.

## 2026-12-23 11:05 PM EST - 0.0.4 (0dee5470) installed on the Odin, Steam works with a real account
- Signed in with Bannerlator's Steam sign-in (user: yes, for tests), 130 games with covers, "the static speaks my name" installed on the SD card.
- Next: starts with SteamLite/Goldberg/exe, achievements, cloud, friends, Lossless.dll; next build has Orientation (user order 11:03 PM), "No games found", focus in the install sheet.

## 2026-12-23 10:39 PM EST - all five stores in one engine (feat/stores, builds running, nothing tried with an account)
- Merged: Steam, Epic, GOG, Amazon, Xbox (each in Rust, tested against made-up servers; 86 tests). SteamLite/Goldberg/plain start in `steam_start.rs`, packages on demand in `parts.rs`.
- App: one library with filters, store signs, SD sign, install, one download list, sign-in inside the app (Steam code/password, Microsoft's pages in our panel), Steam start question, cloud saves around a game, Steam tab (friends, chat, achievements, guides), achievement notes, keyboard and mouse mode, pointer rests, Lossless.dll from Steam, uninstall.
- Xbox package (12.6 MB) goes into the APK for now (assets/parts): publishing it needs the user's word.
- Open: device test, SteamLite without Bannerlator, sign-in question to the user, own signing key last.

## 2026-12-23 9:46 PM EST — v0.0.3 (4f7e8143, run 51493895326 green, sha 5b7faca7, INSTALLED): the desktop as in Bannerlator, touchpad gestures
- Owner on 0.0.2: no wallpaper, not his file manager, Start menu without icons, nothing can be dragged.
- `core/WindowsDesktop.kt`: our fresh registry never says what an .exe is, so Wine found no icons; now it does. Bannerlator's dark colours; a picture in its two blues makes this Wine draw its Windows 10 wallpaper; `wfm.exe` with libcdio; Start menu and icons, the game's own among them. Set up once, the user's changes stay.
- Wine closes a desktop when its last program ends: `wine/stay` keeps one there.
- `play/Touch.kt`: as a touchpad a tap could only click. Now tap and drag, long press, wheel and right button with two fingers.
- Looked at in test pictures. Owner's next orders: on-screen buttons first, then all of Bannerlator's stores (plan: memory `directgames-stores-plan`), a keyboard and mouse mode.

## 2026-12-23 9:18 PM EST — v0.0.2 (ad2c9678, run 51490150907 green, sha 7765c9f3, INSTALLED 9:21 PM EST): a game's Windows desktop
- Owner: a desktop, but only in each game's options. System > Open desktop starts `explorer /desktop=shell` in that game's Windows: the layer's own Windows 10 style taskbar and Start menu, its background (our display part now passes the desktop window on, only for this desktop), the game's folder as drive D: until the next start.
- Proof without a display: taskbar, Start menu by click, File Manager looked at in pictures (`desk.sh`; the headless example photographs ordinary windows now and clicks where DG_CLICKS says). DiRT still draws with the new display part. NOT yet seen in the app.

## 2026-12-23 9:08 PM EST — v0.0.1, first called 0.9.0 (b1a3ea95, run 51488864835 green, sha 60952d76, INSTALLED 9:13 PM EST): Android games in the library, menus walked through by a test
- Owner: menus still hid lines when scrolled past an open list and back (video 8:52 PM); very thin lines between choices; Android games in Add game (9:06 PM).
- An open list keeps the controller until something is chosen or B closes it. A list scrolls only itself: short lists pushed the whole menu away before (Compose passes on what a list cannot scroll).
- `MenuTest`: walks through the real menu lines with a controller's keys and a finger, without a phone, checks after every step that nothing is cut or missing, and leaves pictures (artifact `menu-pictures`). It found two of these faults by itself. Pictures are looked at before a version is installed.
- "Android game" in Add game: installed apps that call themselves games, all others in a second tab, several at once, with their icons; art by name; Android opens them (`core/AndroidGames.kt`). No Windows folder, HUD or in-game menu for them.
- Owner removed the added Wine. MISTAKE found then: a game that changed to another Wine kept about 150 links (language tables) to the old one. Repaired at each game's next start.

## 2026-12-23 8:47 PM EST — v0.8.3 (15eaae5b, run 51485215433 green, sha fa10423c, INSTALLED 8:47 PM EST): menus that stay in place
- Owner (video 8:42 PM): after choosing something the menu's top line was sometimes cut off. Cause: an opening list scrolled the menu to make room and nothing brought it back.
- `ui/ListPlace.kt`: a menu always comes to rest with a whole line at its top (at its end too), an open list keeps its own line in view, closing it returns to the place before. Title and tabs hang from the top and no longer move when the number of lines changes.
- Frame generation gives back the frame limit from before when it is switched off. The suggestion uses the best ten seconds of the last two minutes, so films at 30 do not count, and no longer appears by itself in an open menu.

## 2026-12-23 8:43 PM EST — v0.8.2 (9f9c803e, run 51484333786 green, WipeCheck SAFE, sha e7c53817, INSTALLED 8:42 PM EST)
- Evenness measured in the owner's DiRT run on v0.8.1 (WFG ×2, 60 -> 120): in steady driving all of about 1200 pictures in ten seconds stood for exactly one refresh (1203/1203, 1204/1204), none late. The display really runs at 120.4 Hz and the limiter follows it (16.61 ms). WFG costs 1.4-2.8 ms of graphics time per game frame.

## 2026-12-23 8:38 PM EST — v0.8.1 (f645c999, INSTALLED 8:38 PM EST): drop-down lists
- v0.8.0 PROVEN ON SCREEN by the owner's video (DiRT Showdown, 8:24-8:27 PM): without frame generation 127 FPS at 99 % graphics load; LSFG 30 ×4 = 120 at 48 %, LSFG 60 ×2 = 120 at 81-89 %, WFG ×2 = 119-120; Lossless.dll import, limits and refresh rate work, no errors seen. He says it seemed to work well.
- Seen in the video: the suggestion took a game held at 30 for one that can do no more and offered 30 ×4. v0.8.2 remembers what the game did without the limit.
- Owner after v0.8.0: choices should drop down instead of stepping through; a list shows three and a half rows, the half one being the hint that more follows; menus stay uncrowded; the in-game menu opens where it was closed; Lossless.dll belongs to LSFG only.
- MISTAKE in v0.8.0: frame generation stepped Off -> LSFG -> WFG and LSFG asked for its file first, so WFG could not be chosen without a Lossless.dll.
- `ui/Picks.kt`: `Pick` (one choice, closes), `PickSome` (several, stays open), `Fold` (seldom used lines). One list open at a time, B closes the list first, lists rest on whole rows. Used in the in-game menu, a game's options and the settings.
- In-game tabs: Game, Frames, Picture, HUD, Controls. Tab, line and scroll position are kept.
- While Lossless.dll is taken in (about 10 s) its line says so.
- The phone drops the app's log messages, so the engine writes into the game's log now, every ten seconds with how many refreshes each picture stood.

## 2026-12-23 8:11 PM EST — v0.8.0 (74cfbe79, run 51480736872 green, sha 75f67380, INSTALLED 8:22 PM EST): upscaling, screen effects, LSFG and WFG
- Owner's order: screen effects, upscaling, LSFG (asks for Lossless.dll until there is a Steam store) and WFG; then: use Turnip for it as Bannerlator can, match the refresh rate, offer only frame limits that fit the display, suggest a step.
- `native/dgscreen/src/post.rs`: one more thread with its own Vulkan device in the app. It reads the game's buffers without a copy into the processor, makes pictures in between, enlarges, adds effects, and gives finished buffers with their time to the display. With everything off it does not exist and frames go out untouched as before.
- `native/bannerlator`: the parts taken over from Bannerlator (GPL-3.0, so this repo now has that licence too). LSFG's shaders come from the user's own Lossless.dll on the phone (`native/extra`).
- Turnip or the phone's driver for this work (720p, x2, Odin 3 Portal): LSFG 3.1 2.0 ms against 3.6, LSFG 4 5.2 against 8.9. So it uses the game's driver unless told otherwise. CORRECTION: I had said an app cannot load Turnip; it can (linkernsbypass), I had not tried.
- `core/Pace.kt`: with frame generation the limit goes in steps the display shows evenly (60 -> 120, 40 x3, 30 x4); the refresh rate goes to the lowest one that fits; a suggestion appears when the game does not hold its step. The limiter uses the display's measured rhythm.
- The first use of LSFG 4 needs 1.7 s to get ready; the game is shown as it is meanwhile.
- Proof: pictures of all three engines and several effects looked at, made on the device without a display; the engine's own tests. NOT yet seen on screen in the app.

## 2026-12-23 7:54 PM EST — v0.7.9 (branch feat/opengl, building): videos in older games
- `wine/winegstreamer/parser.c`: our own reader behind DirectShow and the Windows Media reader ("wg_parser"), 850 lines on the FFmpeg we already ship (libavformat). Who asks for a picture decodes it; only the file's bytes come from Wine's reading thread. No GStreamer.
- Proof without a display, 32-bit and 64-bit: .avi (Cinepak + PCM, DivX 3 + MP3), .mpg, .wmv (WMV1, WMV2 + WMA), .mp3 through both interfaces: number of pictures and length of sound right, plays in real time to the end, jumps to the middle, a decoded picture is the same as the original. NOT tried with a real old game.
- Owner's next order: screen effects, upscaling, frame generation with LSFG (asks for Lossless.dll) and WFG.

## 2026-12-23 7:44 PM EST — v0.7.8 (c7e588ec, INSTALLED 7:46 PM EST): the HUD stays where it was put, for each game
- Owner: the menu fix and the small graph work. The HUD did not come back where he had moved it: it was put there while still hidden, without a size, and so always landed in the corner.
- Its place is now kept per game (a new game starts with the last one) and set once the HUD is on screen. It may hang over the edge as far as it was dragged, but always stays in reach.

## 2026-12-23 7:40 PM EST — v0.7.7 (5fb4cdc5): OpenGL's graph small, in the top left corner
- Owner: it was far too big. Now 96x50 points of the game's own picture instead of 251x100 at double size; a graph this small shows only its highest and lowest number (patch in Mesa, the numbers lay on top of each other). Looked at in Balatro without a display. The HUD starts in the same corner and lies over it when it is there.

## 2026-12-23 7:34 PM EST — v0.7.6 (049b79e0, INSTALLED 7:36 PM EST): the in-game menu keeps its selection
- Owner confirms on screen (v0.7.5): Balatro with its controller and right name, the menu with tabs, vsync off (about 570-600 FPS at the title), OpenGL's graph.
- Bug he found: after a screenshot, or after changing Touch in Controls, nothing was selected and the controller could not get back in. Two causes: the lines were made anew after each change (also on the app's Settings and Components pages), and Android gave the buttons to the game's view behind the menu.
- Now the lines stay, the game's view takes no buttons while the menu is open, and a button that finds nothing selected brings back the last line.

## 2026-12-23 7:21 PM EST — v0.7.5 (43a8c662, INSTALLED 7:26 PM EST): games share everything of Windows that never changes
- Owner's wish: as GameHub does it, Wine unpacked once, each game only a small Windows folder of its own for saves and components. That was so already for Wine's libraries (1609 links in a game), but 56 MB of a game's 60 MB were still copies: side-by-side libraries, themes, sorting tables, drivers, explorer.
- `core/Sharing.kt`: those are links to one pattern now. A game keeps its registry (3.9 MB), settings, users' files and what an installer brought in another version. Old games are made thin at their next start (byte compare). A new game is there at once.
- "Run installer" first gives the game files of its own, so an installer cannot write through a link into what all games use; the next start shares again what is still the same. Before, such a write would have changed Wine for every game. A game that runs an installer by itself is not covered.
- Patterns no Wine and no game uses are deleted (one from 0.3 was left, 58 MB).
- Proof without a display: DiRT (32-bit, controller) and Balatro (64-bit) from a folder thinned the same way (471 MB of copies in the test setup -> 6 MB). `SharingCheck` ran the app's code on copies of the owner's four games: every file reads the same, 58 -> 5 MB each in 0.1 s.

## 2026-12-23 7:16 PM EST — v0.7.4 (bf4b4855, INSTALLED 7:18 PM EST): what comes with the app is marked
- Owner had the built-in Proton and the same one from the catalog side by side and asked what the difference is (none that matters; the added copy is 96 MB larger). Parts now carry "Built in" or "Added", and the download list marks the Proton that is already there.
- Owner's new rule: DirectGames versions are installed without asking (after the checks, with no game running).

## 2026-12-23 6:43 PM EST — v0.7.3 (e8a422c1, run 51466573609 green, WipeCheck SAFE, staged sha e114060c, NOT installed): DiRT Showdown quit at its start
- Owner on v0.7.2: DiRT goes straight back to the library. Reproduced without a display as soon as a controller is there.
- Cause: a Wine bug, not ours and not new in 0.7. For 32-bit games `wow64_NtUserGetRawInputDeviceList` writes as many entries as the game says it has room for, not as many as there are; DiRT gives bytes there, so its stack is overwritten and it jumps to address 0. It asks only when DirectInput shows a controller, which ours do since v0.4.0. The benchmark's start option skips that part of the game, so the comparison ran.
- Fix from newer Wine (one line), built with our display part as wow64win.dll. Games link to Wine's copy, so all get it.
- Proof without a display: DiRT with a controller stays up (before: gone after a few seconds, every time), esync and ntsync, pictures looked at. The same bug is in the Proton 11.0-19.1 layer Bannerlator and DroidDeck use.
- Owner's wish: the loading screen has one plain bar from empty to full, no numbers (`play/Loading.kt`): time to the first picture, then shaders built, both against the last start.

## 2026-12-23 5:17 PM EST — v0.7.2 (a363a79a, run 51451341812 green, staged sha 5c2461c9, NOT installed): controller in Balatro, in-game menu with tabs and live choices
- Owner on v0.7.1: Balatro runs, but no controller, and the start screen says "LÖVE". Wishes: OpenGL frame graph and vsync switch, shown by themselves for OpenGL games, in the game's side menu, with tabs, as much as possible live.
- Controller: Balatro reads it through SDL 2.28, whose raw input way finds the pad but gets no buttons (reproduced with a small program of ours on Balatro's own engine; a plain SDL program does get them, why is open). SDL_JOYSTICK_RAWINPUT=0 leads SDL to XInput, our direct way: Balatro's intro skips and its menu marks buttons.
- Live, through a new message on the frame link (OPTIONS): vsync (game's choice / on / off) for every graphics interface, OpenGL's own frame graph (patch in Mesa: it asks our Vulkan part each frame). All screen buffer sets are now five; with vsync at most three frames are under way, as before.
- The side that draws names itself (OpenGL, DirectX, DirectX 12), so the graph's line appears only for OpenGL.
- Menu tabs: Game; Picture (limit, vsync, shape, graph); HUD (style, size, opacity, lock, nine groups); Controls (vibration, dead zone, swapped buttons, touchpad, pointer speed). Picture choices stay with the game.
- Names of engines (LÖVE, Godot, Flash ...) no longer count as a game's name.

## 2026-12-23 4:58 PM EST — v0.7.1 (bd9fb751, run 51447376885 green, WipeCheck SAFE, staged sha 46c554cc, NOT installed): pictures in the file picker
- Owner's request: storages are two picture tiles, "Internal storage" and "SD card" with free space (the card's own label "android" was shown before), programs show their own icon, folders and files have drawn icons instead of emoji. New `ui/Files.kt`; replaces the staged 0.7.0 and includes its OpenGL. Icons looked at as pictures, the picker itself NOT seen on the device yet.

## 2026-12-23 4:48 PM EST — OpenGL games (branch feat/opengl, v0.7.0 298ff03b, app run 51446040889 green, WipeCheck SAFE, staged sha a01bdb28, NOT installed)
- `wine/opengl`: Mesa d8cfbe82 with Zink only (OpenGL on Vulkan) and our own EGL platform (`platform_direct.c`), where a window is a number and a size. A 135-line patch teaches Zink our kind of window. It presents through our Vulkan part like DirectX does, so without a copy. 13.7 MB installed. Workflow opengl.yml.
- `winedirect.drv/opengl.c`: the few lines Wine needs for it; everything else is Wine's own EGL code (WINE_USE_EGL=1).
- Proof without a display (Odin): OpenGL 4.6 compatibility in 64-bit and 32-bit programs, resized window, vsync on and off; Balatro's title screen right on our Turnip AND on Qualcomm's own driver with textures unpacked (the Mali way). NOT tested in the app, NOT on a Mali phone. A phone driver without nullDescriptor (VK_EXT_robustness2) cannot run Zink.
- DirectX 1-7 comes with it: Wine draws those games through OpenGL. The AIO test's OpenGL, DirectX 8 and DirectX 7 cubes looked at, all right.
- The stand-in for the app gives buffers back after 16 ms, so about 310 frames a second is its limit, not OpenGL's.
- Correction: the "mouse arrow left on the picture" seen in the DiRT comparison was the game's own marker for a car behind. No bug.

## 2026-12-23 4:28 PM EST — DiRT Showdown benchmark: Bannerlator 3.5.0-pre2 against DirectGames 0.6.0 (owner's order), a TIE
- Odin 3, on battery, fan and performance mode as set (4 / 2). Same game folder, same settings file (1280x720, 8x MSAA, vsync off), same Turnip AIO 20261216-r2 and DXVK 2.4.1 (same files by hash), ntsync, no frame limit or generation. Different: FEX 2612 here, 2612+55 nightly there; Bannerlator through Wayland. Order B D D B.
- Average FPS: B 133.0 and 132.4, D 130.5 and 132.0 (mean 132.7 against 131.2, 1.1 % lower). Lowest: B 101.5 and 103.4, D 91.0 and 98.4 (mean 102.5 against 94.7).
- 19-20 W in all four; graphics chip 95-98 % busy at 93-99 % of the same clock and 95 C: the chip is the limit, so this test cannot show what the shorter way to the display saves. Not measured: delay from button to picture, tests limited by the processor.
- The race itself differs in length each time (57 to 74 s), and two runs each are few. DirectGames' first run was its first with the new shader and code stores.

## 2026-12-23 4:17 PM EST — v0.6.0 (71134411, run 51439596914 green, WipeCheck SAFE, staged sha a9108f0c, NOT installed): phones without our driver (Mali), shaders kept and prepared, variables
- Owner confirmed v0.5.0: Ninja Gaiden (videos, controller), Streets of Rage (size, controller, FPS), Android's buttons.
- 32-bit games on phone makers' drivers: `native/dgvk/src/memory.rs`. Wine needs memory below 4 GB, which such drivers cannot give (reproduced on the Odin with Qualcomm's driver). We answer VK_EXT_map_memory_placed ourselves; memory comes as an Android buffer whose file we map in the right place. Which way works is found out at the start by a real copy on the graphics chip.
- PC textures (BC1-7) on chips that cannot read them: `textures.rs` unpacks them on the way in. Forced with DG_TEXTURES=1 for tests.
- Shaders: Turnip did NOT keep finished shaders on Android (needs MESA_SHADER_CACHE_DISABLE=false): fixed. For phone drivers `shaders.rs` saves the driver's cache. Translated program code is kept too (FEX), DirectX 12's file is one per driver. The loading screen stays while DXVK rebuilds what the game used before.
- The app takes DXVK Sarek whenever the phone's own driver is in use, not only on Mali.
- Environment variables per game; start options also as NAME=value %command% -option.
- Proof without a display (Odin, Qualcomm's driver, memory + textures + Sarek as on Mali): DiRT Showdown runs, pictures looked at (logos, text, ground). NOT tested on any Mali phone, NOT tested in the app.
- New for tests: DG_SHOTS=folder saves a picture every two seconds.

## 2026-12-23 3:28 PM EST — v0.5.0 (818c36be, app run 51429358973 green) with GAME VIDEOS, staged, NOT installed
- `wine/winegstreamer/media.c`: our own Unix half of winegstreamer.dll on FFmpeg (decoders, picture and sound conversion), 43 KB; no GStreamer, no GLib. FFmpeg 8.0.1 cut down to what games use (`wine/ffmpeg.sh`, workflow ffmpeg.yml, run 51429569413): 4.5 MB installed instead of 17 MB. Wine reads files with winedmo (`DisableGstByteStreamHandler`=1). App package 107 -> about 110 MB.
- Proof without a display (Odin): 1080p WMV2 + WMA through Media Foundation in 64-bit and 32-bit programs, about 6x real time as NV12, picture and colours looked at; Ninja Gaiden Sigma plays its first clip to the end (20 s) and goes on to the main intro at normal pace. In the app itself NOT tested.
- Games already set up get it at their next start (registration, a few seconds, once). New games have it from the pattern.
- Not there yet: the old DirectShow and Windows Media readers (`wg_parser`), so some games from before about 2010 still have no videos.
- Owner's test of v0.4.0: controller works in Ninja Gaiden and Streets of Rage, Streets of Rage fills the height. Its FPS stayed 0 (frame count was missing): fixed here.

## 2026-12-23 3:11 PM EST — v0.4.0 (93e4f3de) INSTALLED on the owner's yes, app switched on again, first start SAFE
- Full file lists of internal storage and SD card before and after the first start (which rebuilds the Windows pattern, the step that did the damage): nothing gone, twice.
- Bug: a built-in part that only changed its name was not unpacked, then its old folder was removed ("Wine is missing"). Repaired on the device by hand, fixed in the code (name and folder count too). Needs a build before anybody else updates.

## 2026-12-23 2:49 PM EST — DATA LOSS: DirectGames v0.2.0 emptied the Odin's /sdcard at 2:00:07 PM (app disabled)
- Cause (proven): after the update to v0.2.0 the app rebuilt its Windows pattern: `makeTemplate` -> Kotlin `deleteRecursively()`, which follows links; the old pattern's `dosdevices/d:` pointed to /storage/emulated/0. 160.9 GB, 10,515 listed files gone (Jedi Survivor 139.65 GB, Download 18 GB, screenshots, recordings). The SD card lost nothing (53,856 of 53,856 listed files present). v0.3.1 has the same fault: `com.directgames` is DISABLED on the Odin and must stay so until a fixed version is installed.
- Fix: `Wipe.folder` (never follows links, only inside the app's own files) replaces every recursive delete; the pattern keeps no drive but C:; two tests (links to outside survive; no other recursive delete in the source). NOT built or device-tested yet.
- BUILT + SAFE ON ANDROID 2:55 PM EST: v0.4.0 93e4f3de (run 51424430327 green; restoring a save also no longer deletes in the user's own folder), on-device check `WipeCheck` = SAFE, staged Download/DirectGames-93e4f3de.apk sha256 b691d628 (host == device). NOT installed; the app stays disabled until the owner says yes.
- Lesson: this exact fault (drive link + recursive delete) already cost data on 11-16 in another project. Any code that deletes a Wine folder gets the link test BEFORE its first install.
- List of lost files: /root/archive/odin-wipe-20261223 (local only).

## 2026-12-23 2:31 PM EST — v0.3.1 (e7f7c883, run 51419024962 green, staged sha 8568aaf2, NOT installed): crash fix (v0.3.0 installed 2:26 PM, crashed on Add game)
- v0.3.0 stopped when a game was added or the library was read: Android's pattern library refuses a lone `}`; Java on a PC accepts it, so the unit tests passed. Fixed.
- New check `tools/patterns/check.sh`: compiles every pattern of the app with Android's own library on the device (33 patterns, 0 bad; it reports the old mistake when put back). Run it before every install that touches a pattern.

## 2026-12-23 2:19 PM EST — v0.3.0: fixes from the v0.2.0 test, 3D art, art finder, previews, tabs (main adfd673, app run 51417981493 green, tests included), staged Download/DirectGames-adfd6731.apk sha256 a5728e89 (host == device), NOT installed, NOT device-tested
- Owner's test of v0.2.0: FPS stuck at the screen's 120, no controller in panels, in-game refresh list stuck at 60. Fixed in c4a0b3a: newest frame wins without vsync (dgvk 5 images, dgscreen drops older ones), Wine desktop raised to the screen's best rate and the mode list opened (registry `EmulateModelist`/`EmulateModeset`, NtUserChangeDisplaySettings crash came from a missing vkGetPhysicalDeviceProperties2KHR), focus on the first line of every panel and menu. Headless check: list 60 + 120, now @120.
- Bug in v0.2.0: Windows components could not download (broken address). Fixed, address checked.
- "Why low FPS": DiRT ran 1280x720 with 8x MSAA, GPU 99 %, 95 °C; Bannerlator's DiRT is 1024x768. The game was held back by the GPU, not by our path.
- Art (written fresh, Bannerlator's rules as the model): GameNames (steam_appid, Steam manifests, GOG info, program and folder names; numbers must agree, editions may differ, unsure = nothing), Artwork (Steam's listed files, then SteamGridDB, also for games that left Steam such as DiRT Showdown), Scene (sharp art, slow sway, tilted covers, floating logo), trailers through media3 (off by default, Wi-Fi only, silent). One shelf page for both directions instead of the portrait grid. No grid lines over the art.
- Settings: Picture / Games / Art / About. Game options: Game / Picture / System / Art. L2/R2 (in panels also L1/R1) change tabs.

## 2026-12-23 1:57 PM EST — v0.2.0 built (app run 51411887908, tests green), staged, NOT installed, NOT device-tested
- New: Direct controller from Bannerlator (XInput + DirectInput + vibration, files from BL 3.5.0-pre2), FusionHUD v1.2, save manager (automatic backups, restore, import), Windows components (found from the game's files, downloaded and switched on by themselves; retry once when a file is missing), Run installer, sync choice (esync / ntsync / Wine server), phone keyboard, add component = kind -> community repos or a local file.
- Owner's DiRT save copied from Bannerlator (19 files identical; backup Download/DirectGames-backup/dirt-20261223-134002).
- "Why was it 36 fps?" NOT PROVEN. In the same session our layer reached the display at 117.6 fps for one second. The screenshot was on the first visit to a new screen without any shader cache (173 ms hitches). Also our counter could skip frames whose fence was still open: fixed. To settle: second run with a warm cache, then the same benchmark in Bannerlator.
- Builds: app 3:40 min -> native libraries kept by source hash, shrinking only for releases, configuration cache; Wine tree kept whole between winedirect builds. First run still filled the caches; the gain shows from the next build on.

## 2026-12-23 1:37 PM EST — FIRST GAME ON SCREEN (Odin 3, afa2a573, installed on the owner's yes)
- Owner did the setup and added DiRT Showdown; it runs from our app with no X11 and no Wayland: 1280x720, 117.6 fps over 125 frames at the display (SurfaceFlinger --latency of our game layer; median 8.30 ms, slowest 16.60 ms), GPU 51 %, an audio stream open. One short read-only sample while the owner played, menu or race unknown, NOT a comparison with Bannerlator.
- Game's Windows folder template: 58 MB (was 471 MB of copies).
- CORRECTION to "no copy": our part never copies the frame, but on the Odin Android itself combines the layers on the GPU (HWC "CLIENT"), with our game layer rotated by 90 degrees (the panel is built upright). Whether Bannerlator gets the same treatment is not measured.
- Bug: a program with an empty product name got the next entry as its name (Streets of Rage Remake). Fixed with a test, in the next build.

## 2026-12-23 1:33 PM EST — First APK staged (main, code afa2a573), NOT installed, NOT device-tested
- App run 51406844617 green (unit tests included); winedirect run 51404639767 green, later driver fixes compiled on the device with tools/winedirect-local.sh and packed. Winedirect CI on afa2a573 or later has the same source: rebuild from CI before any public build.
- APK: /sdcard/Download/DirectGames-afa2a573.apk, 81.6 MB, sha256 7ddd20aa (host == device), test key.
- Headless proof with native/dgscreen/examples/headless (stand-in app, ordinary user, no display): test window at the right place, clicks and keys exact; DirectX 11 swapchain; DiRT Showdown (32-bit) draws 1280x720 frames. The 61/s seen there is the stand-in's own pace, not a speed result.
- Found on the way: Wine has two desktops and gives input to the "active" one (NtUserSwitchDesktop needed); this Wine's default Z: points into another app's folder (we set our own); DiRT needs OpenAL32.dll (OpenAL Soft bundled); Wine's desktop stays open when a game fails (the app watches the game itself).
- Untested: app on a real display (look, layers, no-copy proof), sound, controllers, downloads/imports, Mali, phones with SELinux enforcing.
- Next: owner's yes to install, first start, DiRT on screen, logcat, then the comparison with Bannerlator.

## 2026-12-23 1:10 PM EST — First full version written (main), builds running
- winedirect (our Wine display part, C): Wine keeps its own desktop, we only report windows, pictures, pointer and the game's place. Windows are found, stacked and activated by Wine itself, so there is no window manager. Built on Actions (winedirect.yml) against proton-wine da03271e with `make dlls/winedirect.drv/all` only.
- dgvk (Rust): is Wine's libvulkan.so.1. Uses VK_EXT_headless_surface with the window number in `flags`; swapchain images are Android display buffers; fences go both ways as sync files. No thread of its own.
- dgscreen (Rust): one thread; one display layer per game window, one for ordinary windows (with holes where games show), one for the pointer.
- App: Compose, library/components/settings, add by folder or .exe, download and import, Pads (XInput through a shared file page), touch, mouse, keyboard.
- Parts in the app: pack/pack.py puts Wine, helpers, DXVK 2.4.1 and Sarek, VKD3D 3.2, FEX 2612, Turnip AIO into assets/base (about 90 MB). Done on the device, then the APK from Actions is completed and signed with the test key locally: no public upload needed.
- A game's Windows folder is made from a template whose copies of Wine's files are turned into links.
- Next: get both builds green, pack, sign, stage in Download, ask before installing, first start on the Odin.

## 2026-12-23 — Phase 0 started (main)
- Design approved by the owner at 12:37 PM EST. Plan: docs/superpowers/plans/2026-12-23-phase0-risk-checks.md
- **Task 1 PASS (Odin 3, plain process, ordinary user):** phone driver and Banners-Turnip AIO both open directly (driver module symbol HMI, no libadrenotools, no loader) and paint a display buffer. Phone driver has no VK_EXT_map_memory_placed and no external_memory_host (32-bit games will need help there); Turnip has map_memory_placed.
- **Task 2 PASS:** trimmed Wine 11.0-19.1 runs 64-bit and 32-bit programs with a 14 MB helper set: 484 fonts, SHA-256 correct, two at once OK, nothing left running. First start 1.0 s, next 0.2 s (64-bit) / 1.0 s (32-bit); the first numbers written here (1.5 / 0.24 s) were wrong, the phone's shell counts in 32 bits. A new Windows folder takes 6.2 s and 471 MB of copies.
- Owner at 12:39 PM EST: "build it until finished and hand me an APK to test" = no stop between phases; APK installs are still asked for.
- Earlier: task 1 (driver in a plain process), task 2 (Wine with the small helper set). Task 3 needs a test APK on the device: ask first.
