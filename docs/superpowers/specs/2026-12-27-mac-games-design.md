# Mac games in DirectGames (design, waiting for the owner's yes)

## Why
Owner, 2026-12-27: Mac games "like recomps", with Machlator inside the app and our own UI: "our launch system, saves, steam or store systems if possible, cloud, in game menu, hud, controller etc"; also to be added by hand like other games. Mac games for Apple silicon are arm64 programs, so nothing translates their code.

## Goals
- Mac games stand in the library like any other, with a "Mac" sign, and start with Play.
- No Machlator page is ever seen. The engine comes by itself with the first Mac game.
- One small step at a time, each with something to try; Windows games stay as they are.

## Not wanted
- A second app to install; a bigger download for people without Mac games; Intel-only games that end at once without a word; a different computer ID at each start.

## Ways looked at
1. **Machlator's engine inside, our screens (picked, as the owner asked for it).** Its runtime (C++, MIT) is one library with a plain interface (MachlatorJni.kt, 700 lines): surface, controller, mouse, keys, frame limit, upscaling, frame generation, figures for the HUD, start progress, end. We build it from a fixed version and write the screen ourselves.
2. Hand over to the installed Machlator app: small, but its pages, its settings, its saves.
3. As in DroidDeck: Machlator's Linux build as a tool of the Steam client. Needs a Linux system and gamescope, which DirectGames does not have. What can be taken from there (GPL-3.0): the choice "Windows / Mac" for GOG, finding out if a program has an arm64 part, links as copies, places of saves.

## Shape
- **Engine:** pinned to v0.6.19, built by a workflow of its own (`mac.yml`) into a part of about 7 MB, 12 MB with OpenGL; loaded from the app's own folder like Wine. Not in the normal download. Own process, so that its end never takes the app along. Android 12 or newer.
- **Adding:** "Add game" takes a folder with a .app, or a .dmg, which is unpacked with progress. Name, icon and program come from Info.plist. The program's first bytes say if it has an arm64 part; if not, the app says so before anything is unpacked.
- **Playing:** our start screen, our menu, HUD, pads, gyro and touch layouts; their calls go to the engine's interface instead of Wine's.
- **Options of a Mac game:** driver, picture size, frame limit, upscaling, frame generation, controls. Wine, DXVK, translator and Windows components are not shown.
- **Saves:** a home folder for each game, in our backups. One Mac address for good, as for Windows games.
- **Stores (second step):** Steam already hands out Mac builds (info.rs, "os"); GOG after DroidDeck's way.

## Steps
1. Engine as a part, a Mac game from a folder, start, menu, HUD, controller, end. Tries: DEFCON (Steam, 153 MB, marked for Apple silicon), then the owner's Cyberpunk 2077 for Mac on his memory card. Then .dmg.
2. "Windows / Mac" when installing from Steam, then GOG.
3. Saves in the cloud, upscaling, frame generation.
4. Steam's online play and achievements. Unsure.

## Risks
- Machlator changes every few days: we stay on a fixed version and move on purpose.
- It was made on one phone; the Adreno 830 is only known from players.
- Unpacking big images onto exFAT cards is slow when files are written from the back; write from the front.
- Licence: MIT, its LSFG part GPL-3.0; both fit. Notices go into CREDITS.md.
