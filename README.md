![DirectGames](docs/logo/logo.png)

DirectGames is an Android app that plays Windows games. It brings everything they need, connects to your game stores, and shows each game's picture directly on the display, without the Linux desktop system that apps of this kind usually put in between.

> **A side project and an experiment.** DirectGames is an attempt at a lightweight emulator that is simple for everyone: new users can pick a game and play, advanced users can still change what they like, and it stays easy on the device's storage. It is developed next to other projects, so expect rough edges and changes.

It needs Android 11 or newer on a 64-bit ARM phone or handheld. It is an early version. Most testing has been on Snapdragon devices; on Mali phones a handful of games is known to run.

**Download:** the newest version is under [Releases](../../releases/latest), 107 MB. It goes over an earlier version; games and settings stay. After that the app finds new versions by itself.

Some phones give full speed only to games and test programs they know by name. The files with PuBG, AnTuTu, AnTuTu-Full, CrossFire, Ludashi or Genshin at the end are the same app under such a name; take one of them if games are held back. A phone can hold each name only once.

## Screenshots

| | |
|---|---|
| ![The library](docs/screenshots/library.jpg)<br>Library with games of all stores | ![A game's page](docs/screenshots/page.jpg)<br>A game's own page: Stream, Install or Play |
| ![The Xbox list](docs/screenshots/xbox.jpg)<br>The whole Xbox library, also what is only streamed | ![Stores](docs/screenshots/stores.jpg)<br>The stores (Steam stands above), with the sign-ins of EA and Ubisoft; account names covered |
| ![System options](docs/screenshots/options.jpg)<br>Every game's own options | ![A preset of your own](docs/screenshots/presets.jpg)<br>A translator preset of your own |
| ![Starting a Steam game](docs/screenshots/offline.jpg)<br>Ways to start a Steam game, also offline | ![Presets](docs/screenshots/import.jpg)<br>Presets: make a new one or bring one in |
| ![Windows components](docs/screenshots/windows.jpg)<br>Windows components, fetched when a game needs them | ![Picture options](docs/screenshots/picture.jpg)<br>Upscaling, effects and colours |
| ![Processor cores](docs/screenshots/cores.jpg)<br>Processor cores, also while playing | ![Task manager](docs/screenshots/tasks.jpg)<br>Task manager in the in-game menu |
| ![Environment variables](docs/screenshots/variables.jpg)<br>Variables to choose from | ![An explanation](docs/screenshots/explained.jpg)<br>The ? says what each one does |
| ![A program running, with the HUD](docs/screenshots/in-game.jpg)<br>A test program with the HUD on top | ![Components](docs/screenshots/components.jpg)<br>Drivers, DirectX parts and translators |

## Highlights

- **No X11 and no Wayland.** Similar apps run a display server between Wine and the screen. DirectGames has its own display driver for Wine, [WineDirect](docs/WINEDIRECT.md), which talks to the app directly. The app hands each finished frame to Android without copying it.
- **Little lost on the way to the display.** The display chip of Snapdragon phones can show a game's pictures by itself, and the graphics chip is left to the game, see [Speed](#speed).
- **GOG games online without GOG Galaxy.** A small helper answers the game in Galaxy's place, with the sign-in you already have in the app. In DOOM + DOOM II it took 26 MB of memory, against about 2.8 GB for the Galaxy client.
- **No containers to manage.** Pick a game and play. Every game gets its own small Windows folder by itself, about 5 MB, because Wine and the other large files are stored once and shared.
- **Five stores in one library:** Steam, Epic Games, GOG, Amazon Games and Xbox, next to games you add yourself.
- **Xbox Cloud Gaming.** Games that Microsoft streams to your account have a Stream button, some of them console games that cannot be installed. No browser and no other app are needed.
- **EA and Ubisoft games without their apps.** DirectGames answers a game in the place of the EA app or Ubisoft Connect, with your own account there. For Ubisoft games it needs 9 MB of files instead of the whole program.
- **Steam games offline.** After one start online a game also starts without Steam's servers, even with no internet.
- **33 languages**, chosen at the first start.
- **Updates inside the app**, with a few lines about what is new, read from this page's releases.
- **Set up by itself.** The app picks driver, DirectX parts and cores to suit the phone, looks at a game's own files and applies what it is known to need. Everything can be changed, nothing has to be, and what you set yourself counts more.
- **Logs without private data.** Before a log leaves the phone, sign-ins, account names and addresses are taken out; see [Logs](#logs).
- **Mostly Rust.** The screen engine, the Vulkan layer and the store connections are written in Rust. The interface is Kotlin.

## What it can do

**Games and stores**
- One library with cover art and previews, for store games and your own
- A page for every game with description, screenshots, size and free space; Install, Stream or Play from there
- The whole Xbox library, with what is only streamed and what you bought on a console, sorted by Owned, Game Pass, Installed and Cloud
- Games see the same computer at every start, on any network, so that copy protections do not count your phone as a new one
- GOG multiplayer, stats and achievements with the store's sign-in
- Steam and GOG beside the game: friends, chat and achievements in the in-game menu, and a card over the game when an achievement unlocks or a message comes
- Steam games start with SteamLite (a small Steam that runs beside the game), online or in Steam's own offline mode, or with Goldberg; guides are in the game's menu
- Steam Input for games that ask Steam for the controller, such as Left 4 Dead 2; it switches on by itself
- A cog beside Steam: pick a server, see how fast each of 27 places answers, and test whether your network lets online games through
- Cloud saves, automatic backups, and save backups brought over from Bannerlator
- Installers, mod loaders beside a game, which see the same folder path as on a PC, and a Windows desktop for when you need one
- What a game expects to find in Windows is fetched by itself at its first start, once for all games: Microsoft's DirectX and Visual C++ files, .NET and XNA, and NVIDIA PhysX for older games. A game's options > Windows components shows them and switches them on or off

**Picture**
- DirectX 7 to 12, OpenGL and Vulkan games, with HDR10 on displays that have it
- Upscaling (SGSR, FSR, NIS), screen effects and colours
- Frame generation: LSFG with your own Lossless.dll, or the built-in WFG
- Frame limit, the usual ones or any number, and refresh rate made to fit each other, and a HUD in several styles

**Playing**
- Controllers with vibration, mouse and keyboard, and touch layouts you can edit and share. L2 and R2 also count on controllers that only send presses for them, a setting Retroid handhelds have. The Home button opens the menu
- The app itself works with touch and with a controller, upright and sideways
- Settings for all games, and for each game where it needs something else
- A menu inside the game; most of what it changes counts at once
- Processor cores for each game: automatic, all, or your own choice, also while it runs, with name and speed of every core
- A task manager in that menu: end and start Windows programs, use of each processor core, the graphics chip and the memory, and what the game runs with
- Leaving the app pauses the game completely, so it uses no power in the background. Coming back shows a Resume button
- Closing a game gives it time to finish writing its settings and saves

**Your files**
- DirectGames shows up in file managers that support Android's document access, like a storage of its own: each game's Windows files and saves by name, art, button layouts and components
- Sign-ins, settings and the links from a game to the phone's storage are not shown there, and deleting never follows a link out of the app

**Under the hood, for those who want it**
- ARM or x86-64 Wine for each game, and FEX, Box64EC, Cross86 or Box64 with ready presets
- **Presets of your own:** a copy of a ready one with a name you give it, for all games. Each setting is explained in plain words behind a ?. Share one as a file, or bring one in: the files are those of Winlator, Bannerlator and similar apps, and MiceWine's are read too
- Own choice of graphics driver, DXVK and VKD3D-Proton, from community lists or from a file. An Add button below these lists in a game's options does it on the spot: the new part is there for every game, and only that game changes to it
- Fixes apply by themselves: for 125 games by Steam number or name, from the list of Valve's Proton, and for more by what their files show, with rules from DroidDeck, such as Final Fantasy VII Rebirth, Kingdom Come: Deliverance II, Batman: Arkham City and Dragon's Dogma 2. The game's log names what was set
- Environment variables for each game or for all: 19 to choose from with a ? that explains each in plain words, or write your own
- Settings > Device shows chip, graphics, processor, memory, screen, battery, driver and installed parts on one page, ready to copy

## Speed

AIO Graphics Test's cube at 1280x720 on an AYN Odin 3 Portal, frames a second, the same driver and DirectX parts in both versions. The way to the display is the same from 0.7 to 0.7.4:

| | 0.6 | 0.7 and later |
|---|---|---|
| Vulkan | 3144 | 4306 |
| OpenGL | 4297 | 10208 |
| DirectX 12 | 4640 | 9531 |
| DirectX 11 | 3629 | 7937 |
| DirectX 10 | 3664 | 7857 |
| DirectX 9 | 3775 | 8453 |
| DirectX 8 | 3765 | 8448 |
| DirectX 7 | 2511 | 8390 |

A cube is drawn in no time, so this shows what the way to the display costs. Games that keep the graphics chip busy gain less.

## Snapdragon and Mali

The app looks at the graphics chip and picks the parts that suit it.

| | Snapdragon (Adreno) | Mali |
|---|---|---|
| Driver | Turnip, built in | the phone's own; PanVK drivers by six makers to download |
| DirectX 8 to 11 | DXVK | DXVK-Sarek with the phone's own driver, DXVK with a PanVK driver; DXVK MaliBridge and DXML to download |
| PC textures | read by the chip | converted by the chip into formats it knows, most at the size they have on a PC or twice that |
| Extra settings | none needed | a Mali page: textures, graphics memory, the card games see, driver features to hide |

What is only for Mali is not shown on other phones.

## Where it stands

| | State |
|---|---|
| Played on an AYN Odin 3 Portal (Snapdragon) | Cyberpunk 2077, Horizon Zero Dawn, Grand Theft Auto IV, DiRT Showdown, The Crew 2, Titanfall 2, DOOM + DOOM II, Saints Row: The Third Remastered, Noita, Brawlhalla, Balatro, Ninja Gaiden Sigma, Streets of Rage Remake, Trackmania (Ubisoft); Left 4 Dead 2 started offline |
| Seen running on a REDMAGIC 12 Pro (Snapdragon) | Brawlhalla, Left 4 Dead 2 and Counter-Strike: Source, all three online; Need for Speed Most Wanted (EA), Timespinner (.NET), Crypt of the NecroDancer; a game streamed from Xbox |
| OnePlus 13 (Snapdragon), from a tester | Shadow of the Tomb Raider ran |
| Retroid Pocket Duo (Snapdragon), from a tester | Brutal Legend ran; Castle Crashers started offline |
| Mali, from testers' logs | Mali-G720: Bleak Sword DX at 71 to 96 pictures a second, FlatOut: Ultimate Carnage at 54 to 57. Mali-G57: Black (PC recompilation) at 30 to 45, Tomb Raider in DirectX 11 at 44 to 56, Crysis 2 ran. Mali-G68: Assassin's Creed Brotherhood ran |
| Stores | signing in and the game lists work for all five. Installing and playing is confirmed for Steam and GOG, streaming for Xbox; installing from Epic, Amazon and Xbox is still to be confirmed |
| Steam online | Brawlhalla signed in; Left 4 Dead 2 on a server with VAC on; Counter-Strike: Source for half an hour on a server |
| GOG online | DOOM + DOOM II: co-op and deathmatch played. Saints Row: The Third Remastered: reaches GOG's matchmaking |
| x86-64 Wine | works with test programs; few games tried |
| Not possible | games that need kernel anti-cheat, such as Battlefield 1 with EA's own, and some with strong copy protection, such as Forza Horizon 5 (it can be streamed where Microsoft offers it) |

## Logs

Logs are on by default and stay on the device, under Documents > DirectGames, until you share them yourself. The app sends nothing on its own. Settings > Logs switches them off or moves them. The last five starts of each game are kept.

One tap packs them for a bug report: the device's details, the game's choices, and what Wine, the graphics parts and the game were doing. If the very first setup fails, its own screen has a Share log button.

**They are cleaned before you can share them.** Every file goes through a scrubber first, with the same rules as in Bannerlator. It puts a mark such as `<redacted:token>` in place of:

- sign-in tokens, tickets, session and API keys, passwords and Steam Guard codes
- account and display names of your stores
- Steam numbers and account numbers (the middle is hidden)
- mail addresses
- the phone's own network addresses, at home and on the internet

File paths, times, game numbers and error codes stay, because they are what a log is read for. A path can contain a name you gave a folder, so have a look if that matters to you.

## Storage

| Part | Size | How often |
|---|---|---|
| Download | 107 MB | once |
| Installed app with everything it needs | about 810 MB, of which Wine is 460 MB | once |
| x86-64 Wine, if you want it | about 360 MB | once |
| .NET, for games that need it | 38 MB to download, about 234 MB unpacked | once, with the first such game |
| Microsoft's DirectX files, for games that need them | 30 MB to download, about 220 MB unpacked | once, with the first such game |
| PhysX, for older games that need it | 27 MB to download, 54 MB unpacked | once, with the first such game |
| GOG's own files for online games | about 100 MB | once, with the first GOG game |
| Ubisoft's own files, for its games | 9 MB to download, 23 MB unpacked | once, with the first such game |
| A game's Windows folder | about 5 MB; 10 to 40 MB for store games | per game |
| Shader and code caches | 10 to 400 MB, growing with play | per game |

A full copy of Windows files for every game would take 500 to 700 MB each. In DirectGames a game's folder links to the shared files and holds only what is its own: settings, saves and whatever an installer adds. Removing a game takes its folder and caches with it; its saves are kept as a backup unless you say otherwise.

Measured on an AYN Odin 3 Portal; the games themselves are not included.

## What it has in common with others

Like Winlator, Bannerlator, GameNative and other apps of its kind, DirectGames builds on the same open projects: Wine runs the Windows programs, FEX or Box64 translates PC code for ARM, DXVK and VKD3D-Proton turn DirectX into Vulkan. Game compatibility therefore comes largely from their work.

## Credits

[Wine](https://www.winehq.org) and [Proton](https://github.com/ValveSoftware/Proton) · [FEX](https://github.com/FEX-Emu/FEX) · [Box64](https://github.com/ptitSeb/box64) · [cross86](https://github.com/asLody/cross86) · [DXVK](https://github.com/doitsujin/dxvk) · [VKD3D-Proton](https://github.com/HansKristian-Work/vkd3d-proton) · [Mesa](https://gitlab.freedesktop.org/mesa/mesa) · [Bannerlator](https://github.com/The412Banner/Bannerlator) · [WinNative](https://github.com/WinNative-Emu/WinNative) · [GameNative](https://github.com/utkarshdalal/GameNative) · [Winlator](https://github.com/brunodev85/winlator) · [MaliBridge](https://github.com/ASEbrahim/MaliBridge) · [comet](https://github.com/imLinguin/comet) · [DroidDeck](https://github.com/Droid-Deck/DroidDeck) · [Wine Mono](https://github.com/wine-mono/wine-mono)

Thanks to everyone who sends logs and tries test versions, for 0.7 to 0.7.4 above all IIIap, Babizi Games, chryss, Dante, REF4IK and Rithy-T.

The idea of giving frames straight to Android's display was first shown by Pipetto's [DisplayX](https://github.com/Pipetto-crypto/DisplayX); none of its code is used. The full list with licences is in [docs/CREDITS.md](docs/CREDITS.md).

## Licence

[GPL-3.0](LICENSE)
