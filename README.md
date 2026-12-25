![DirectGames](docs/logo/logo.png)

DirectGames is an Android app that plays Windows games. It brings everything they need, connects to your game stores, and shows each game's picture directly on the display, without the Linux desktop system that apps of this kind usually put in between.

It needs Android 11 or newer on a 64-bit ARM phone or handheld. It is an early version: most testing has been on Snapdragon devices, and one game is known to have run on a Mali phone.

**Download:** the newest version is under [Releases](../../releases/latest), 105 MB. It goes over an earlier version; games and settings stay. After that the app finds new versions by itself.

Some phones give full speed only to games and test programs they know by name. The files with PuBG, AnTuTu, CrossFire, Ludashi or Genshin at the end are the same app under such a name; take one of them if games are held back. A phone can hold each name only once.

## Highlights

- **No X11 and no Wayland.** Similar apps run a display server between Wine and the screen. DirectGames has its own display driver for Wine, WineDirect, which talks to the app directly. The app hands each finished frame to Android without copying it.
- **GOG games online without GOG Galaxy.** A small helper answers the game in Galaxy's place, with the sign-in you already have in the app. In DOOM + DOOM II it took 26 MB of memory, against about 2.8 GB for the Galaxy client.
- **No containers to manage.** Pick a game and play. Every game gets its own small Windows folder by itself, about 5 MB, because Wine and the other large files are stored once and shared.
- **Five stores in one library:** Steam, Epic Games, GOG, Amazon Games and Xbox, next to games you add yourself.
- **33 languages**, chosen at the first start.
- **Updates inside the app**, with a few lines about what is new, read from this page's releases.
- **Checked by VirusTotal** before every release; the result is linked there.
- **Mostly Rust.** The screen engine, the Vulkan layer and the store connections are written in Rust. The interface is Kotlin.

## What it can do

**Games and stores**
- One library with cover art and previews, for store games and your own
- GOG multiplayer, stats and achievements with the store's sign-in
- Steam and GOG beside the game: friends, chat and achievements in the in-game menu, and a card over the game when an achievement unlocks or a message comes
- Steam games start with SteamLite (a small Steam that runs beside the game) or offline with Goldberg; guides are in the game's menu
- Cloud saves, automatic backups, and save backups brought over from Bannerlator
- Installers, mod loaders beside a game, and a Windows desktop for when you need one
- Microsoft's DirectX and Visual C++ files fetched by themselves when a game asks for them

**Picture**
- DirectX 7 to 12, OpenGL and Vulkan games, with HDR10 on displays that have it
- Upscaling (SGSR, FSR, NIS), screen effects and colours
- Frame generation: LSFG with your own Lossless.dll, or the built-in WFG
- Frame limit and refresh rate made to fit each other, and a HUD in several styles

**Playing**
- Controllers with vibration, mouse and keyboard, and touch layouts you can edit and share
- The app itself works with touch and with a controller, upright and sideways
- Settings for all games, and for each game where it needs something else
- A menu inside the game; most of what it changes counts at once
- A task manager in that menu: end and start Windows programs, use of each processor core, the graphics chip and the memory, and what the game runs with
- Leaving the app pauses the game completely, so it uses no power in the background. Coming back shows a Resume button
- Closing a game gives it time to finish writing its settings and saves

**Under the hood, for those who want it**
- ARM or x86-64 Wine for each game, and FEX, Box64EC, Cross86 or Box64 with ready presets
- Own choice of graphics driver, DXVK and VKD3D-Proton, from community lists or from a file
- Settings > Device shows chip, graphics, processor, memory, screen, battery, driver and installed parts on one page, ready to copy

## Snapdragon and Mali

The app looks at the graphics chip and picks the parts that suit it.

| | Snapdragon (Adreno) | Mali |
|---|---|---|
| Driver | Turnip, built in | the phone's own; PanVK drivers by six makers to download |
| DirectX 8 to 11 | DXVK | DXVK-Sarek; DXVK MaliBridge and DXML to download |
| PC textures | read by the chip | converted by the chip into formats it knows, most at the size they have on a PC or twice that |
| Extra settings | none needed | a Mali page: textures, graphics memory, the card games see, driver features to hide |

What is only for Mali is not shown on other phones.

## Where it stands

| | State |
|---|---|
| Played on an AYN Odin 3 Portal (Snapdragon) | Cyberpunk 2077, Horizon Zero Dawn, Grand Theft Auto IV, DiRT Showdown, The Crew 2, Titanfall 2, DOOM + DOOM II, Saints Row: The Third Remastered, Noita, Brawlhalla, Balatro, Ninja Gaiden Sigma, Streets of Rage Remake |
| Mali | Assassin's Creed Brotherhood ran on a Mali-G68 phone, before the newest Mali help was added |
| Stores | signing in and the game lists work for all five. Installing and playing is confirmed for Steam and GOG; for Epic, Amazon and Xbox it is still to be confirmed |
| GOG online | DOOM + DOOM II: co-op and deathmatch played. Saints Row: The Third Remastered: reaches GOG's matchmaking |
| x86-64 Wine | works with test programs; few games tried |
| Not possible | games that need kernel anti-cheat |

## Logs

Logs are on by default and stay on the device, under Documents > DirectGames, until you share them. Settings > Logs switches them off or moves them. The last five starts of each game are kept.

One tap packs them for a bug report: the device's details, the game's choices, and what Wine, the graphics parts and the game were doing. Sign-ins, account names, Steam numbers, mail addresses and network addresses are taken out first.

## Storage

| Part | Size | How often |
|---|---|---|
| Download | 105 MB | once |
| Installed app with everything it needs | about 810 MB, of which Wine is 460 MB | once |
| x86-64 Wine, if you want it | about 360 MB | once |
| GOG's own files for online games | about 100 MB | once, with the first GOG game |
| A game's Windows folder | about 5 MB; 10 to 40 MB for store games | per game |
| Shader and code caches | 10 to 400 MB, growing with play | per game |

A full copy of Windows files for every game would take 500 to 700 MB each. In DirectGames a game's folder links to the shared files and holds only what is its own: settings, saves and whatever an installer adds. Removing a game takes its folder and caches with it; its saves are kept as a backup unless you say otherwise.

Measured on an AYN Odin 3 Portal; the games themselves are not included.

## What it has in common with others

Like Winlator, Bannerlator, GameNative and other apps of its kind, DirectGames builds on the same open projects: Wine runs the Windows programs, FEX or Box64 translates PC code for ARM, DXVK and VKD3D-Proton turn DirectX into Vulkan. Game compatibility therefore comes largely from their work.

## Credits

[Wine](https://www.winehq.org) and [Proton](https://github.com/ValveSoftware/Proton) · [FEX](https://github.com/FEX-Emu/FEX) · [Box64](https://github.com/ptitSeb/box64) · [cross86](https://github.com/asLody/cross86) · [DXVK](https://github.com/doitsujin/dxvk) · [VKD3D-Proton](https://github.com/HansKristian-Work/vkd3d-proton) · [Mesa](https://gitlab.freedesktop.org/mesa/mesa) · [Bannerlator](https://github.com/The412Banner/Bannerlator) · [WinNative](https://github.com/WinNative-Emu/WinNative) · [GameNative](https://github.com/utkarshdalal/GameNative) · [Winlator](https://github.com/brunodev85/winlator) · [MaliBridge](https://github.com/ASEbrahim/MaliBridge) · [comet](https://github.com/imLinguin/comet) · [DroidDeck](https://github.com/Droid-Deck/DroidDeck)

The idea of giving frames straight to Android's display was first shown by Pipetto's [DisplayX](https://github.com/Pipetto-crypto/DisplayX); none of its code is used. The full list with licences is in [docs/CREDITS.md](docs/CREDITS.md).

## Licence

[GPL-3.0](LICENSE)
