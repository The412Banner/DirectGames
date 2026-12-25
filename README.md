![DirectGames](docs/logo/logo.png)

DirectGames is an Android app that plays Windows games. It brings everything they need, connects to your game stores, and shows each game's picture directly on the display, without the Linux desktop system that apps of this kind usually put in between.

It needs Android 11 or newer on a 64-bit ARM phone or handheld. It is an early test version: most testing has been on Snapdragon devices, and the first game has run on a Mali phone.

## What makes it different

- **No X11 and no Wayland.** Similar apps run a display server between Wine and the screen. DirectGames has its own display driver for Wine, WineDirect, which talks to the app directly. The app hands each finished frame to Android without copying it.
- **No containers to manage.** Pick a game and play. Every game gets its own small Windows folder by itself.
- **Easy on storage.** Wine and the other large files are stored once and shared by all games.
- **Mostly Rust.** The screen engine, the Vulkan layer and the store connections are written in Rust. The interface is Kotlin.

## What it can do

**Games and stores**
- One library for Steam, Epic Games, GOG, Amazon Games, Xbox and games you add yourself, with cover art and previews
- GOG games go online with the store's sign-in: multiplayer, stats and achievements, without installing GOG Galaxy
- Steam and GOG beside the game: friends, chat and achievements in the in-game menu, and cards over the game when one unlocks or a message comes
- Steam games start with SteamLite (a small Steam that runs beside the game) or offline; achievements, guides, friends and chat are in the game's menu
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
- Settings for all games, and for each game where it needs something else
- 33 languages, chosen at the first start or under Settings > Device
- A menu inside the game; most of what it changes counts at once
- Leaving the app pauses the game completely, so it uses no power in the background. Coming back shows a Resume button

**Under the hood, for those who want it**
- ARM or x86-64 Wine for each game, and FEX, Box64EC, Cross86 or Box64 with ready presets
- Own choice of graphics driver, DXVK and VKD3D-Proton, from community lists or from a file
- Logs for a bug report in one tap, with everything about the device, and with account names, Steam numbers and addresses taken out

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
| Games run on an AYN Odin 3 Portal (Snapdragon) | Horizon Zero Dawn, Grand Theft Auto IV, DiRT Showdown, The Crew 2, Titanfall 2, Brawlhalla, Balatro, Ninja Gaiden Sigma and others |
| Mali | Assassin's Creed Brotherhood played on a Mali-G68 phone; the newest Mali help is with testers now |
| Stores | signing in and the game lists work for all five; Steam is the most used, installing and starting from the others is still being tested |
| x86-64 Wine | works with test programs; few games tried |
| Not possible | games that need kernel anti-cheat |

## Storage

| Part | Size | How often |
|---|---|---|
| Download | 103 MB | once |
| Installed app with everything it needs | about 780 MB, of which Wine is 480 MB | once |
| x86-64 Wine, if you want it | about 330 MB | once |
| A game's Windows folder | about 5 MB; 10 to 40 MB for Steam games | per game |
| Shader and code caches | 10 to 300 MB, growing with play | per game |

A full copy of Windows files for every game would take 500 to 700 MB each. In DirectGames a game's folder links to the shared files and holds only what is its own: settings, saves and whatever an installer adds. Removing a game takes its folder and caches with it; its saves are kept as a backup unless you say otherwise.

Measured on an AYN Odin 3 Portal; the games themselves are not included.

## What it has in common with others

Like Winlator, Bannerlator, GameNative and other apps of its kind, DirectGames builds on the same open projects: Wine runs the Windows programs, FEX or Box64 translates PC code for ARM, DXVK and VKD3D-Proton turn DirectX into Vulkan. Game compatibility therefore comes largely from their work.

## Credits

[Wine](https://www.winehq.org) and [Proton](https://github.com/ValveSoftware/Proton) · [FEX](https://github.com/FEX-Emu/FEX) · [Box64](https://github.com/ptitSeb/box64) · [cross86](https://github.com/asLody/cross86) · [DXVK](https://github.com/doitsujin/dxvk) · [VKD3D-Proton](https://github.com/HansKristian-Work/vkd3d-proton) · [Mesa](https://gitlab.freedesktop.org/mesa/mesa) · [Bannerlator](https://github.com/The412Banner/Bannerlator) · [WinNative](https://github.com/WinNative-Emu/WinNative) · [GameNative](https://github.com/utkarshdalal/GameNative) · [Winlator](https://github.com/brunodev85/winlator) · [MaliBridge](https://github.com/ASEbrahim/MaliBridge) · [comet](https://github.com/imLinguin/comet) · [DroidDeck](https://github.com/Droid-Deck/DroidDeck)

The idea of giving frames straight to Android's display was first shown by Pipetto's [DisplayX](https://github.com/Pipetto-crypto/DisplayX); none of its code is used. The full list with licences is in [docs/CREDITS.md](docs/CREDITS.md).

## Licence

[GPL-3.0](LICENSE)
