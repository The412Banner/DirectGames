DirectGames is an Android app that plays Windows games, games for Macs with Apple's own chips, and your own games of old consoles. It brings everything they need, connects to your game stores, and shows each game's picture directly on the display, without the Linux desktop system that apps of this kind usually put in between.

<p align="center"><img src="docs/logo/logo.png" alt="DirectGames" width="720" /></p>

<h1 align="center">DirectGames</h1>
<p align="center"><b>Windows, Mac and console games on Android, shown directly on the display.</b></p>

<p align="center">
  <a href="https://github.com/The412Banner/DirectGames/releases/latest"><img src="https://img.shields.io/github/v/release/The412Banner/DirectGames?style=for-the-badge&label=Release&color=ff3d8b" alt="Newest release" /></a>
  <img src="https://img.shields.io/github/downloads/The412Banner/DirectGames/total?style=for-the-badge&label=Downloads&color=8b5cf6" alt="Downloads" />
  <img src="https://img.shields.io/badge/Android-11%20and%20newer-2dd4bf?style=for-the-badge" alt="Android 11 and newer" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/Licence-GPL--3.0-2d9bff?style=for-the-badge" alt="GPL-3.0" /></a>
</p>

<p align="center">
  <a href="https://github.com/The412Banner/DirectGames/releases/latest"><img src="https://img.shields.io/badge/⬇%20Download-Latest%20release-ff3d8b?style=for-the-badge&logo=android&logoColor=white" alt="Download the latest release" /></a>
</p>

<p align="center">
  <a href="#-contents">Contents</a> •
  <a href="https://github.com/The412Banner/DirectGames/releases/latest">Download</a> •
  <a href="https://github.com/The412Banner/DirectGames/issues">Issues</a> •
  <a href="#-what-it-can-do">Features</a> •
  <a href="#-where-it-stands">Tested games</a> •
  <a href="#-credits">Credits</a>
</p>

> 🤖 **AI tools are used in the development of this project.**

---

## 📌 About

> **A side project and an experiment.** DirectGames is an attempt at a lightweight emulator that is simple for everyone: new users can pick a game and play, advanced users can still change what they like, and it stays easy on the device's storage. It is developed next to other projects, so expect rough edges and changes. [Where it comes from](docs/ORIGINS.md) is told on a page of its own.

It needs Android 11 or newer on a 64-bit ARM phone or handheld. It is an early version. Most testing has been on Snapdragon devices; on Mali phones a handful of games is known to run.

**Download:** the newest version is under [Releases](../../releases/latest), 114 MB. It goes over an earlier version; games and settings stay. After that the app finds new versions by itself.

<details>
<summary><b>The files with another name at the end</b> (tap to expand)</summary>

Some phones give full speed only to games and test programs they know by name. The files with PuBG, AnTuTu, AnTuTu-Full, CrossFire, Ludashi or Genshin at the end are the same app under such a name; take one of them if games are held back. A phone can hold each name only once.

</details>

---

## 📖 Contents

- [📌 About](#-about)
- [🆕 What's new in 0.9.2](#-whats-new-in-092)
- [📸 Screenshots](#-screenshots)
- [✨ Highlights](#-highlights)
- [📋 What it can do](#-what-it-can-do)
- [⚡ Speed](#-speed)
- [📱 Snapdragon and Mali](#-snapdragon-and-mali)
- [✅ Where it stands](#-where-it-stands)
- [📝 Logs](#-logs)
- [💾 Storage](#-storage)
- [🤝 What it has in common with others](#-what-it-has-in-common-with-others)
- [🙏 Credits](#-credits)
- [📄 Licence](#-licence)

---

## 🆕 What's new in 0.9.2

- Find mods in the app: the list of Nexus Mods for your game, with pictures and search
- Download a mod in your browser, come back, and the app installs it by itself
- The app says when a mod from Nexus Mods has a newer version
- Grand Theft Auto V Enhanced from Steam gets past "Verifying game ownership failed"

All of it: [release 0.9.2](https://github.com/The412Banner/DirectGames/releases/tag/v0.9.2). Earlier versions are under [Releases](https://github.com/The412Banner/DirectGames/releases).

---

## 📸 Screenshots

| | |
|---|---|
| ![The library](docs/screenshots/library.jpg)<br>Library in the Rows layout: games of all stores, your own and an Android port | ![A game's page](docs/screenshots/page.jpg)<br>A game's own page: Stream, Install or Play |
| ![Retro](docs/screenshots/retro-shelf.jpg)<br>Retro: your own games of old consoles, on a shelf | ![A PlayStation 2 game](docs/screenshots/retro-game.jpg)<br>San Andreas for the PlayStation 2, with frame generation |
| ![Two screens](docs/screenshots/two-screens.jpg)<br>A second screen beside the game: the numbers, or the menu | ![Held upright](docs/screenshots/upright.jpg)<br>Held upright: a Sega game, and a Windows program with a controller or a touchpad |
| ![Halo Infinite](docs/screenshots/halo.jpg)<br>Halo Infinite, the start of an online match | ![Storage](docs/screenshots/storage.jpg)<br>Storage: every game with its size and place |
| ![Servers](docs/screenshots/servers.jpg)<br>Servers that players run, for Counter-Strike: Global Offensive | ![Counter-Strike: Global Offensive](docs/screenshots/csgo.jpg)<br>Counter-Strike: Global Offensive, a match joined from that list |
| ![Nexus Mods](docs/screenshots/nexus.jpg)<br>Mods for a game from Nexus Mods, inside the app | ![Grand Theft Auto IV with a mod](docs/screenshots/gta4-mod.jpg)<br>Grand Theft Auto IV with the mod Fusion Fix |
| ![An Xbox game](docs/screenshots/xbox-game.jpg)<br>A Game About Digging A Hole Together, installed from the Xbox list | ![F1 2020](docs/screenshots/f1.jpg)<br>F1 2020, its opening film |
| ![GTA Online](docs/screenshots/gta-online.jpg)<br>GTA Online with the HUD on top | [![Rocket League, video](docs/screenshots/rocket-league-video.jpg)](https://youtu.be/oOa3WpRc6QQ)<br>Rocket League, online with Easy Anti-Cheat ([video](https://youtu.be/oOa3WpRc6QQ)) |

<details>
<summary><b>📸 35 more pictures</b> (tap to expand)</summary>

| | |
|---|---|
| ![Knights of the Old Republic](docs/screenshots/kotor.jpg)<br>Star Wars: Knights of the Old Republic | ![A game without controller support](docs/screenshots/no-controller.jpg)<br>A game without controller support: the app offers the buttons as keys |
| ![An Intel Mac game](docs/screenshots/mac-intel.jpg)<br>The Intel Mac version of Hades | ![Versions and releases](docs/screenshots/versions.jpg)<br>Windows or Mac on a game's page, and the releases of a Steam game |
| ![Playing from the second screen](docs/screenshots/play-pages.jpg)<br>The second screen: own big buttons, touchpad with keyboard, a controller | ![Nintendo DS](docs/screenshots/ds-two.jpg)<br>A Nintendo DS game with one screen on each display |
| ![Steam on the second screen](docs/screenshots/steam-beside.jpg)<br>Steam on the second screen, with a guide that keeps its place | ![Settings](docs/screenshots/settings.jpg)<br>Settings in five tabs |
| ![The menu in a Retro game](docs/screenshots/retro-menu.jpg)<br>The menu inside a game, with saved places | ![Saves of old consoles](docs/screenshots/retro-saves.jpg)<br>Saves of old consoles, with backups |
| ![Retro as tiles](docs/screenshots/retro.jpg)<br>Retro as tiles, one for each console | ![The driver of a console](docs/screenshots/retro-driver.jpg)<br>A console's engine and graphics driver |
| ![A console's own buttons](docs/screenshots/retro-buttons.jpg)<br>Each console's own buttons, here for the PlayStation 2 | ![A game's options](docs/screenshots/share-log.jpg)<br>A game's own options, with its tools |
| ![Recomps](docs/screenshots/recomps.jpg)<br>Recomps (experimental): Android ports of PC games, your own first | ![A port's page](docs/screenshots/port.jpg)<br>A port with its app and the files of your game |
| ![Layouts](docs/screenshots/layouts.jpg)<br>Five layouts, one for each way you hold it | ![Graphics cards](docs/screenshots/card.jpg)<br>The graphics card games see |
| ![The Xbox list](docs/screenshots/xbox.jpg)<br>The whole Xbox library, also what is only streamed | ![Stores](docs/screenshots/stores.jpg)<br>The stores (Steam and Epic Games stand above), with the sign-ins of EA, Ubisoft and Rockstar; account names covered |
| ![System options](docs/screenshots/options.jpg)<br>Every game's own options: System | ![A preset of your own](docs/screenshots/presets.jpg)<br>A translator preset of your own |
| ![Starting a Steam game](docs/screenshots/offline.jpg)<br>Ways to start a Steam game, also offline | ![Presets](docs/screenshots/import.jpg)<br>Presets: make a new one or bring one in |
| ![Picture options](docs/screenshots/picture.jpg)<br>Picture size, upscaling, effects and colours | ![Processor cores](docs/screenshots/cores.jpg)<br>Processor cores, also while playing |
| ![Task manager](docs/screenshots/tasks.jpg)<br>Task manager in the in-game menu | ![Environment variables](docs/screenshots/variables.jpg)<br>Variables to choose from |
| ![An explanation](docs/screenshots/explained.jpg)<br>The ? says what each one does | ![A program running, with the HUD](docs/screenshots/in-game.jpg)<br>A test program with the HUD on top |
| ![Components](docs/screenshots/components.jpg)<br>Drivers, DirectX parts and translators | ![Windows components](docs/screenshots/windows.jpg)<br>Windows components, fetched when a game needs them |
| ![Switch to](docs/screenshots/switch-to.jpg)<br>Switch to: another open program comes to the front | ![WowBox64](docs/screenshots/wowbox64.jpg)<br>WowBox64, a second translator for 32-bit games |
| ![Mods](docs/screenshots/mods.jpg)<br>Every mod with its switch | |

</details>

---

## ✨ Highlights

- **No X11 and no Wayland.** Similar apps run a display server between Wine and the screen. DirectGames has its own display driver for Wine, [WineDirect](docs/WINEDIRECT.md), which talks to the app directly. The app hands each finished frame to Android without copying it.
- **Little lost on the way to the display.** The display chip of Snapdragon phones can show a game's pictures by itself, and the graphics chip is left to the game, see [Speed](#-speed).
- **GOG games online without GOG Galaxy.** A small helper answers the game in Galaxy's place, with the sign-in you already have in the app. In DOOM + DOOM II it took 26 MB of memory, against about 2.8 GB for the Galaxy client.
- **No containers to manage.** Pick a game and play. Every game gets its own small Windows folder by itself, about 5 MB, because Wine and the other large files are stored once and shared.
- **Five stores in one library:** Steam, Epic Games, GOG, Amazon Games and Xbox, next to games you add yourself.
- **Mods.** A game's options have a page for them: look through Nexus Mods for the game, download a file in your browser, and the app installs it; or add a .zip, .7z or .rar of your own. Each file finds its folder, each mod has a switch, and removing one brings the game's own files back.
- **Xbox games, installed or streamed.** PC games of your account and of Game Pass install to the phone or the SD card and start signed in, with your saves. Games that Microsoft streams to your account have a Stream button, some of them console games that cannot be installed. No browser and no other app are needed, and streams have the same menu, HUD, upscaling and frame generation as installed games.
- **EA and Ubisoft games without their apps.** DirectGames answers a game in the place of the EA app or Ubisoft Connect, with your own account there. For Ubisoft games it needs 9 MB of files instead of the whole program. Games you added yourself start without asking for a login; a switch in their options brings it back.
- **Grand Theft Auto V without the Rockstar Games Launcher, also online.** Rockstar's 64-bit games from Steam get the sign-in of your own Rockstar account from DirectGames, and need internet at the start. Grand Theft Auto V asks for Story Mode or GTA Online. Story Mode of the Enhanced version runs, too.
- **Easy Anti-Cheat without root.** Games whose makers allow it outside Windows, such as Rocket League and Halo Infinite, run with Valve's *Proton EasyAntiCheat Runtime*, loaded with your Steam account and not changed. The app loads what these games need when you start the first one. The game's maker decides who may play online, and you play at your own risk.
- **BattlEye the official way.** Games that ask for BattlEye run with Valve's *Proton BattlEye Runtime*, loaded with your Steam account and not changed. BattlEye and the game's maker decide who may play online.
- **Mac games.** They run without Windows, on [Machlator](https://github.com/K1rAQu/Machlator): from Steam, GOG and Epic Games, or a .app or .dmg of your own. Games for Apple's own chips run as they are; those for Intel Macs have their code translated, which is experimental.
- **The release you want.** Where a developer offers older releases or betas on Steam, you can install one of them, stay on it, and change it later.
- **Aiming by moving the phone.** Gyro works as the right stick or the mouse, and the app fits it to each game by watching how the picture turns.
- **Recomps, an experiment.** Fans have rebuilt some PC games to run directly on Android. A page lists these ports, your own games first, and sets them up with the files of your own copy. So far it was tried with several of the developer's own games, not thoroughly beyond that.
- **Retro: old consoles, from the Atari 2600 to the PlayStation 2 and Wii.** Point the app at your folder with games and each of 34 consoles gets its place, with covers and its own settings. The engines are those of RetroArch, made by the emulators' own authors, and are loaded when you first need one. DirectGames brings no games and no BIOS files; you use those of your own consoles.
- **A second screen.** On handhelds with two screens, with a screen you plug in, or on a television: the game on one, and on the other the numbers, the menu, big buttons of your own, a touchpad with keyboard, or Steam's friends and guides. Nintendo DS games get one display for each of their screens.
- **Servers that players run.** Games such as Counter-Strike: Global Offensive have a list of servers in the app, with map, players and how fast each one answers; Join starts the game and goes straight there.
- **Sideways or upright.** Windows games and old consoles can be played with the phone held upright, the picture at the top and the buttons below it.
- **Steam games offline.** After one start online a game also starts without Steam's servers, even with no internet.
- **33 languages**, chosen at the first start.
- **Updates inside the app**, with a few lines about what is new, read from this page's releases.
- **Your storage in view.** One page shows what every game and the app take, clears what can be made again, and moves an installed game to the SD card or back.
- **Keyboard games with a controller.** If a store lists no controller support for a game, the app offers the buttons as keys and mouse before its first start. Some games, such as Star Wars: Knights of the Old Republic, have a layout made for them.
- **Shaders are kept.** They are written down while you play. When a new driver needs them again, they are prepared before the game starts and not in the middle of it.
- **Set up by itself.** The app picks driver, DirectX parts and cores to suit the phone, fetches a newly recommended driver without a new version of the app, looks at a game's own files and applies what it is known to need. Everything can be changed, nothing has to be, and what you set yourself counts more.
- **Logs without private data.** Before a log leaves the phone, sign-ins, account names and addresses are taken out; see [Logs](#-logs).
- **Mostly Rust.** The screen engine, the Vulkan layer and the store connections are written in Rust. The interface is Kotlin.

---

## 📋 What it can do

Tap a line to open it.

<details>
<summary><b>🛒 Games and stores</b></summary>

- One library with cover art and previews, for store games and your own
- Five layouts for it: Shelf, Rows, Wall, List and Showcase. Upright and sideways each keep their own, and L2 and R2 jump from letter to letter
- Any game on the phone's home screen (Options > Add to home screen); other launchers can start a game of the library too
- A page for every game with description, screenshots, size and free space; Install, Stream or Play from there
- Older releases and betas of Steam games, where their developer offers them: chosen when installing or later in a game's options (Store), with a backup of the saves first. Updates stay on the release you chose
- Before anything is installed or copied: how much is downloaded, how much it takes on the disk and what is left; for a recomp also about how big a ZIP becomes
- The whole Xbox library, with what is only streamed and what you bought on a console, sorted by Owned, Game Pass, Installed and Cloud; what exists for PC installs to the phone's storage or the SD card
- Games you have streamed, or pinned on their page, stand with the installed ones
- Games see the same computer at every start, on any network, so that copy protections do not count your phone as a new one
- GOG multiplayer, stats and achievements with the store's sign-in
- Steam and GOG beside the game: friends, chat and achievements in the in-game menu, and a card over the game when an achievement unlocks or a message comes
- Steam games start with SteamLite (a small Steam that runs beside the game and stays signed in until the game has really ended), online or in Steam's own offline mode, or with Goldberg; guides are in the game's menu, keep the place where you stopped reading and can have larger letters
- Rockstar's games from Steam ask for *Steam* or *Rockstar only* instead; both use the same saves. Grand Theft Auto V has *GTA Online* as a third choice, always with Steam
- A Servers button for 21 Steam games whose players run their own servers, such as Counter-Strike, Left 4 Dead 2, Team Fortress 2 and Garry's Mod, in the library and on the game's page: near you, with room, with people, by map, your favorites and the ones you were on before
- A BattlEye switch for games that bring it (a game's options > System); it is on by itself for Unturned
- Games with Easy Anti-Cheat ask once before the first start, then everything is set up by itself (Snapdragon with Adreno 600 and newer, signed in to Steam). Halo Infinite then shows Microsoft's sign-in page for your Xbox account
- Games added by hand never ask for an Ubisoft or EA login; those that have such files get a switch for it (Options > Game)
- Steam Input for games that ask Steam for the controller, such as Left 4 Dead 2; it switches on by itself, except for Patapon 1+2 Replay, which crashes with it
- A cog beside Steam: pick a server, see how fast each of 27 places answers, and test whether your network lets online games through
- Cloud saves, also EA's own for its games from Steam, the last two automatic backups of each game and any you make yourself, and saves brought over from Bannerlator and similar apps, which go into the game at once. Saves for Mac games come in from a Mac, from Machlator and for some games from the Windows version
- Achievements that EA's games report are shown and unlocked at Steam
- Recomps (experimental): Android ports of PC games from the catalogs of Recompa and Decomp Buddy, with what is known to work in each; the files come from a game you have installed or from your store
- Mac games stand in the same library, with the same menu, HUD, controls, upscaling and backups (Android 12 and newer, Adreno 7xx and 8xx). A game's page says whether there is a Mac version, and you choose Windows or Mac when installing; games for 32-bit Macs cannot run. A .dmg is unpacked with percentage and pause, and a game that is unpacked already is added from its folder
- Mods (Options > Mods): those on Nexus Mods with pictures, search, what each needs and word of a newer version; archives you add (.zip, .7z, .rar); and files that were there already, such as dinput8.dll, ReShade or .asi plugins, each with a switch and one for all. Mods with an installer of their own cannot be installed yet
- Installers, mod loaders beside a game, which see the same folder path as on a PC, and a Windows desktop for when you need one
- What a game expects to find in Windows is fetched by itself at its first start, once for all games: Microsoft's DirectX and Visual C++ files, .NET and XNA, ICU for launchers such as the one of Albion Online, and NVIDIA PhysX for older games. What a game's mods ask for counts as well. If a game closes because something is missing, the app fetches it, starts the game once more and remembers it. Arial, Times New Roman and Courier New are there from the start, as the free Liberation fonts. A game's options > Windows components shows them and switches them on or off

</details>

<details>
<summary><b>🎮 Retro</b></summary>

- Add one folder with all your games, or the folder of a single console; games, BIOS files and covers are found by themselves, also in .zip and .7z files
- Consoles as tiles or on a shelf with a large picture of the chosen one, and a cover and background of your own for each; their games behind them, what was played, search, upright and sideways
- Settings for each console and each game, before and while playing: a short list first, everything the engine offers one step further
- The menu, HUD, upscaling, effects and frame generation of the other games; frame generation leaves out pictures a console shows twice
- Saved states with pictures, the last place kept when you leave, fast forward (Select + R1), cheats, changing discs
- Saves and memory cards in the Saves tab, console by console, with automatic backups; they stay when the app is removed
- A choice of graphics driver for PlayStation 1 and 2, PSP, GameCube, Wii and Dreamcast: ours, the phone's own, or one you bring in
- Sideways or upright, with the buttons that console had, in its own signs and colours; upright the picture lies at the top and the buttons below it
- Nintendo DS with one screen on each display when there are two, with touch on the lower one
- Buttons to assign for each console, the controller that is plugged in (such as Wii Remote with Nunchuk), touch for the Nintendo DS
- Looks for the picture: sharp, smooth, tube TV, handheld display, old TV cable

</details>

<details>
<summary><b>🎨 Picture</b></summary>

- Picture sizes from 640x480 to 1920x1080, 4:3 among them, or any size you type yourself, for all games or just one; on nearly square displays 4:3 is the usual one
- Shape while playing: the whole picture, filling the display, 4:3 or 16:9
- DirectX 7 to 12, OpenGL and Vulkan games, with HDR10 on displays that have it
- Upscaling (SGSR, FSR, NIS), screen effects and colours
- Frame generation: LSFG with your own Lossless.dll, or the built-in WFG, evenly spaced in slow games too
- Upscaling, effects and frame generation also for games streamed from Xbox
- With frame generation on, the game prepares fewer pictures ahead, so that controls stay quick
- Frame limit, the usual ones or any number, and refresh rate made to fit each other, and a HUD in several styles, on Snapdragon and on newer Mali phones with the use of the graphics chip

</details>

<details>
<summary><b>🎯 Playing</b></summary>

- Controllers with vibration, mouse and keyboard, and touch layouts you can edit and share, with their opacity in steps of 10 %. The buttons also come for a game started from the Windows desktop. L2 and R2 also count on controllers that only send presses for them, a setting Retroid handhelds have. For games that only know a keyboard, a controller's buttons and sticks can press keys and work the mouse, set for all games or for one; the app offers it by itself where the store lists no controller support. The Home button opens the menu
- A second screen, built in, plugged in or a television (there with Game > Second screen > On, in the menu of a running game), for Windows and Mac games, old consoles and Xbox streams: numbers with quick switches, the whole menu, Steam and GOG, and swapping it with the game while you play
- A TV page and a TV tab in the menu of a running game, for DirectGames-TV, an app for televisions that is still being tested
- To play from there: up to 20 big buttons of your own for each game, a touchpad with keyboard in many languages, and a whole controller, also beside a real one, with layouts you can arrange and share, so that a phone alone is enough on a television. Whether a game uses the second screen can be set for each one
- Windows games upright: a controller or a touchpad with keys below the picture, with its own button layout
- Gyro aiming with the phone, or with a controller that has its own (Android 12 and newer): always or while a button is held, with speed, smoothing and an automatic fit for each game
- The app itself works with touch and with a controller, upright and sideways
- Settings for all games, and for each game where it needs something else
- A menu inside the game; most of what it changes counts at once
- Processor cores for each game: automatic, all, or your own choice, also while it runs, with name and speed of every core
- A task manager in that menu: end, start and switch to Windows programs, use of each processor core, the graphics chip and the memory, and what the game runs with
- Leaving the app pauses the game completely, so it uses no power in the background. The app's icon brings you back to it, with a Resume button
- A slow phone gets the time it needs to start a game; the app first waits for Windows itself
- Closing a game gives it time to finish writing its settings and saves
- Screen recorders can take the game's sound along

</details>

<details>
<summary><b>📁 Your files</b></summary>

- DirectGames shows up in file managers that support Android's document access, like a storage of its own: each game's Windows files and saves by name, art, button layouts and components
- Settings > Device > Storage: the space on each storage, every game by size, and what the app keeps; clear saved code and shaders or save backups, uninstall, or move an installed game to another storage
- A move copies first and compares, and only then deletes the old files; one that was interrupted is put right at the next start
- Sign-ins, settings and the links from a game to the phone's storage are not shown there, and deleting never follows a link out of the app

</details>

<details>
<summary><b>🔧 Under the hood, for those who want it</b></summary>

- ARM or x86-64 Wine for each game, and FEX, Box64EC, Cross86, WowBox64 (for 32-bit games) or Box64 (for the whole x86-64 Wine) with ready presets
- **Presets of your own:** a copy of a ready one with a name you give it, for all games. Each setting is explained in plain words behind a ?. Share one as a file, or bring one in: the files are those of Winlator, Bannerlator and similar apps, and MiceWine's are read too
- Own choice of graphics driver, DXVK and VKD3D-Proton, from community lists or from a file. An Add button below these lists in a game's options does it on the spot: the new part is there for every game, and only that game changes to it
- The graphics card games see: 54 NVIDIA, AMD and Intel cards to choose from, for games that look for one they know
- Fixes apply by themselves: for 125 games by Steam number or name, from the list of Valve's Proton, and for more by what their files show, with rules from DroidDeck, such as Final Fantasy VII Rebirth, Kingdom Come: Deliverance II, Batman: Arkham City and Dragon's Dogma 2. An old game that hides its own window is noticed and started once more in a way that shows it. A game that only knows a small window fills the display. The game's log names what was set
- Shaders written down while a game plays, kept in one store for each driver, and prepared before the start when a driver has to make them again, with a percentage and Skip
- Environment variables for each game or for all: 19 to choose from with a ? that explains each in plain words, or write your own
- Settings > Device shows chip, graphics, processor, memory, screen, battery, driver and installed parts on one page, ready to copy

</details>

---

## ⚡ Speed

AIO Graphics Test's cube at 1280x720 on an AYN Odin 3 Portal, frames a second, the same driver and DirectX parts in both versions. 0.9.1 is level with 0.7, within what such a test differs from run to run:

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

---

## 📱 Snapdragon and Mali

The app looks at the graphics chip and picks the parts that suit it.

| | Snapdragon (Adreno) | Mali |
|---|---|---|
| Driver | Turnip, built in | the phone's own; PanVK drivers by seven makers to download |
| DirectX 8 to 11 | DXVK | DXVK-Sarek with the phone's own driver, DXVK with a PanVK driver; DXVK MaliBridge and DXML to download |
| PC textures | read by the chip | converted by the chip into formats it knows, most at the size they have on a PC or twice that |
| Extra settings | none needed; how an Adreno 740 stores pictures is found out by itself | a Mali page: textures, graphics memory, driver features to hide |

What is only for Mali is not shown on other phones.

---

## ✅ Where it stands

| | State |
|---|---|
| Played on an AYN Odin 3 Portal (Snapdragon) | Cyberpunk 2077, Horizon Zero Dawn, Star Wars: Knights of the Old Republic, Grand Theft Auto IV (also with the mod Fusion Fix), Grand Theft Auto V (from Steam: Story Mode with and without Steam, and GTA Online), Rocket League (Epic Games, online), Counter-Strike: Global Offensive and Counter-Strike: Source (Steam, online), A Game About Digging A Hole Together (Xbox), F1 2020, DiRT Showdown, The Crew 2, Titanfall 2, DOOM + DOOM II, Saints Row: The Third Remastered, Noita, Brawlhalla, Balatro, Ninja Gaiden Sigma, Super Street Fighter IV: Arcade Edition, Streets of Rage Remake, Trackmania (Ubisoft), STAR WARS Jedi: Survivor (EA, from Steam, with its save from EA's cloud); Sekiro, Mewgenics, Hades (Steam) and BALL x PIT (Xbox) started and ran, Left 4 Dead 2 started offline; Assassin's Creed Origins streamed from Xbox; the Android port of Streets of Rage Remake played with a controller |
| Seen running on a REDMAGIC 12 Pro (Snapdragon) | Brawlhalla, Left 4 Dead 2 and Counter-Strike: Source, all three online; Need for Speed Most Wanted (EA), Timespinner (.NET), Crypt of the NecroDancer, Dead Frontier 2 up to its login; a game streamed from Xbox; as Mac games Control and DEFCON |
| Pocket FIT (Snapdragon), from a tester | Hollow Knight: Silksong from GOG |
| motorola signature 27 (Snapdragon, Adreno 850), from a tester | Patapon 1+2 Replay from Steam |
| OnePlus phones (Snapdragon), from testers | Shadow of the Tomb Raider and the Windows version of Control ran |
| Retroid Pocket Duo (Snapdragon), from a tester | Brutal Legend ran; Castle Crashers started offline |
| Phone with Adreno 725 (Snapdragon), from a tester | Crysis 3 with gyro and frame generation; Final Fantasy VII Rebirth for about 20 minutes, at 8 to 9 pictures a second in the open |
| Huawei MatePad 11.5 S (Maleoon 920A), from a tester | games start and run; no Easy Anti-Cheat, which needs a Snapdragon |
| Mali, from testers' logs | Mali-G720: Bleak Sword DX at 71 to 96 pictures a second, FlatOut: Ultimate Carnage at 54 to 57. Mali-G57: Black (PC recompilation) at 30 to 45, Tomb Raider in DirectX 11 at 44 to 56, Crysis 2 ran, Call of Duty: Modern Warfare 3 at 53 to 55 in play. Mali-G68: Assassin's Creed Brotherhood ran |
| Stores | signing in and the game lists work for all five. Installing and playing is confirmed for Steam, GOG and Xbox, playing also for Epic Games, streaming for Xbox; installing from Epic Games and Amazon is still to be confirmed |
| Easy Anti-Cheat | Rocket League without root on the Odin 3 Portal: online matches against real players, at about 60 pictures a second. Halo Infinite's multiplayer (Steam) with the Xbox sign-in: a whole Firefight match with other players at about 30 pictures a second in 1080p; its first start takes three to five minutes longer, and it can still freeze or close at random, mostly while joining a match (being looked into). Dead by Daylight (Steam) comes up to its title screen on a tester's Galaxy S25 |
| BattlEye | GTA Online for about 18 minutes in a full public session, at about 29 pictures a second. Unturned on a server with BattlEye and VAC |
| Mac games | DEFCON from Steam, signed in online, on the Odin 3 Portal and the REDMAGIC 12 Pro, and Control from a .dmg on the latter. For Intel Macs, experimental: Hades at 120 pictures a second in the House of Hades, and Blasphemous up to its menu, both on the Odin 3 Portal. From a tester's pictures on a Galaxy S25 Ultra: Sonic Dream Team at 120 pictures a second, Gear.Club Stradale, Lies of P and Sniper Elite 4. Oceanhorn 3 crashes at the start |
| Retro | 111 games of 31 consoles started on the Odin 3 Portal, each at its console's own speed; Burnout 3, Grand Theft Auto: San Andreas and Need for Speed Underground 2 (PlayStation 2) at 60 pictures a second. On the REDMAGIC 12 Pro PlayStation 2, GameCube, PSP and Dreamcast. Burnout 3 now and then stands still at its first loading bar with frame generation on |
| Second screen | the Odin 3 Portal on a television: DiRT Showdown and an Xbox stream, swapped while they ran, and Rocket League played there. Nintendo DS games on two displays at full speed |
| Steam online | Brawlhalla signed in; Left 4 Dead 2 on a server with VAC on; Counter-Strike: Source for half an hour on a server; Counter-Strike: Global Offensive in matches on servers with VAC, joined from the app's list, with a controller |
| GOG online | DOOM + DOOM II: co-op and deathmatch played. Saints Row: The Third Remastered: reaches GOG's matchmaking |
| x86-64 Wine | runs GTA Online and Unturned; few other games tried |
| Not possible | games that need anti-cheat inside the Windows kernel, such as Battlefield 1 with EA's own, and some with strong copy protection; games whose makers have not switched on Easy Anti-Cheat or BattlEye for Linux |
| Not starting yet | Forza Horizon 5 (it can be streamed where Microsoft offers it) |

---

## 📝 Logs

Logs are on by default and stay on the device, under Documents > DirectGames, until you share them yourself. The app sends nothing on its own. Settings > Device > Logs switches them off or moves them. The last five starts of each game are kept.

One tap packs them for a bug report, in a game's options (Game > Share log), in its menu for old consoles, or under Settings > Device > Logs: the device's details, the game's choices, what Wine or the Mac part, the graphics parts and the game were doing, what the controller sent, and what the game itself has written down. If a game made with Unity or Unreal crashes, the log says in which part and where, read from the crash file the game leaves; that file itself stays on the device. If the very first setup fails, its own screen has a Share log button.

<details>
<summary><b>🔒 What is taken out before you share them</b></summary>

**They are cleaned before you can share them.** Every file goes through a scrubber first, with the rules of Bannerlator and DroidDeck. It puts a mark such as `<redacted:token>` in place of:

- sign-in tokens, tickets, session and API keys, passwords and Steam Guard codes
- account and display names of your stores
- everything behind the `?` of a web link, such as the keys of downloads, and cookies
- Steam numbers and account numbers (the middle is hidden)
- mail addresses
- the phone's own network addresses, at home and on the internet, its serial number and the addresses of its network parts

File paths, times, game numbers and error codes stay, because they are what a log is read for. A path can contain a name you gave a folder, so have a look if that matters to you.

</details>

---

## 💾 Storage

| Part | Size | How often |
|---|---|---|
| Download | 114 MB | once |
| Installed app with everything it needs | about 810 MB, of which Wine is 460 MB | once |
| x86-64 Wine, if you want it or a game needs BattlEye | about 360 MB | once |
| What games with Easy Anti-Cheat need: another Wine and a small Linux | 136 MB to download, about 665 MB unpacked | once, with the first such game |
| BattlEye's runtime from Steam | about 10 MB | once, with the first such game |
| The part that runs Mac games | 11 MB to download, 45 MB unpacked | once, with the first such game |
| .NET, for games that need it | 38 MB to download, about 234 MB unpacked | once, with the first such game |
| Microsoft's DirectX files, for games that need them | 30 MB to download, about 220 MB unpacked | once, with the first such game |
| PhysX, for older games that need it | 27 MB to download, 54 MB unpacked | once, with the first such game |
| GOG's own files for online games | about 100 MB | once, with the first GOG game |
| Ubisoft's own files, for its games | 9 MB to download, 23 MB unpacked | once, with the first such game |
| Rockstar's Social Club, for its games | about 170 MB to download if the game does not bring it, 400 MB unpacked | once, with the first such game |
| An engine for an old console | most 1 to 8 MB to download, arcade boards 19 MB; 1 to 82 MB unpacked | once, with the first game that needs it |
| A place saved in an old console's game | below 1 MB for the older ones, about 13 to 17 MB for PlayStation 2 and GameCube | per place |
| A game's Windows folder | about 5 MB; 10 to 40 MB for store games, about 130 MB with Easy Anti-Cheat | per game |
| Shader and code caches | 10 to 400 MB, about 1 GB for a few games such as Halo Infinite, growing with play; cleared under Settings > Device > Storage | per game |
| Save backups | mostly a few MB; 120 MB for the developer's 31 folders, old consoles among them | per game |
| Steam's browser, for games that show pages in it | 172 MB to download, most of it from Valve, about 400 MB unpacked | once, with the first such game |

A full copy of Windows files for every game would take 500 to 700 MB each. In DirectGames a game's folder links to the shared files and holds only what is its own: settings, saves and whatever an installer adds. Removing a game takes its folder and caches with it; its saves are kept as a backup unless you say otherwise.

Measured on an AYN Odin 3 Portal; the games themselves are not included.

---

## 🤝 What it has in common with others

DirectGames is a project of its own and not a fork of another app. How it began, what was written new for it and what comes from others: **[Where DirectGames comes from](docs/ORIGINS.md)**.

Like Winlator, Bannerlator, GameNative and other apps of its kind, DirectGames builds on the same open projects: Wine runs the Windows programs, FEX, Box64EC or WowBox64 translates PC code for ARM, DXVK and VKD3D-Proton turn DirectX into Vulkan. Mac games run on Machlator, games of old consoles on the engines of libretro. Game compatibility therefore comes largely from their work.

---

## 🙏 Credits

[Wine](https://www.winehq.org) and [Proton](https://github.com/ValveSoftware/Proton) · [FEX](https://github.com/FEX-Emu/FEX) · [Box64](https://github.com/ptitSeb/box64) · [cross86](https://github.com/asLody/cross86) · [DXVK](https://github.com/doitsujin/dxvk) · [VKD3D-Proton](https://github.com/HansKristian-Work/vkd3d-proton) · [Mesa](https://gitlab.freedesktop.org/mesa/mesa) · [Bannerlator](https://github.com/The412Banner/Bannerlator) · [WinNative](https://github.com/The412Banner/WinNative) · [GameNative](https://github.com/utkarshdalal/GameNative) · [Winlator](https://github.com/brunodev85/winlator) · [Winlator Ludashi](https://github.com/StevenMXZ/Winlator-Ludashi) · [MaliBridge](https://github.com/ASEbrahim/MaliBridge) · [comet](https://github.com/imLinguin/comet) · [DroidDeck](https://gitlab.com/droiddeck/DroidDeck) · [Recompa](https://recompa.app) and [Decomp Buddy](https://decompbuddy.com) · [Wine Mono](https://github.com/wine-mono/wine-mono) · [Machlator](https://github.com/K1rAQu/Machlator)

Thanks to everyone who sends logs and tries test versions, for 0.7 to 0.9.2 above all IIIap, Alejandro Hernández, Andy Tran, Babizi Games, BigBlackClark0318, Breezyboy, Delta, chryss, Dan300087, Dante, diaodawusuowei, Dri, dx, Finnster, FYZ, GosuC4tch3r, Gyges, iamtooshaar, K2BP, KRN, lgc2935, nash333, nepnep, Odonic, Pro Rat, REF4IK, Rithy-T, RiverNet, s0j0urn3r4, Tolya, Void and Xav. Code from outside: [poyrazmuhasebe](https://github.com/poyrazmuhasebe) (buttons as keys, sound of videos, sizes before an installation, the on-screen controller from the start, fixes for copies from other stores, a list of games that survives a restart, Slay the Spire 2, games on the home screen), [BJDB331](https://github.com/BJDB331) (missing Windows components, start options with SteamLite) and [MGamer404](https://github.com/MGamer404) (controllers of games that bring their own xinput1_3).

The idea of giving frames straight to Android's display was first shown by Pipetto's [DisplayX](https://github.com/Pipetto-crypto/DisplayX); none of its code is used. The idea of telling a game which processor cores it has comes from StevenMXZ's Winlator Ludashi, first seen [here](https://github.com/StevenMXZ/Winlator-Ludashi/commit/cd656172adf893e77ce2d2c83eff9dcf7667e187). The full list with licences is in [docs/CREDITS.md](docs/CREDITS.md).

---

## 📄 Licence

[GPL-3.0](LICENSE)
