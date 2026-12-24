# DirectGames

DirectGames is an Android app that plays Windows games. It brings its own Windows environment, connects to your game stores, and sends each game's picture straight to Android's display, without the desktop system that apps of this kind usually put in between.

It needs Android 11 or newer on a 64-bit ARM phone or handheld. The app is an early test version, and most testing so far has been on Snapdragon devices.

## What makes it different

- **No X11 and no Wayland.** Similar apps run a Linux display server between Wine and the screen. DirectGames has its own display driver for Wine, WineDirect, which talks to the app directly. The app hands each finished frame to Android without copying it.
- **One app, set up by itself.** There are no containers to create or manage. Every game gets its own small Windows folder.
- **Easy on storage.** Wine and the other large files are stored once and shared by all games. See the sizes below.
- **Mostly Rust.** The screen engine, the Vulkan layer and the store connections are written in Rust. The interface is Kotlin.

## What it can do

- One library for Steam and for games you add yourself; Epic Games, GOG, Amazon and Xbox are built in and still being tested
- Cloud saves, automatic backups, and saves brought over from other apps
- DirectX 7 to 12, OpenGL and Vulkan games
- HDR10, upscaling, screen effects and frame generation
- A choice of translators with ready presets (FEX, Box64EC, Cross86, Box64), and either ARM or x86-64 Wine for each game
- Microsoft's DirectX and Visual C++ files fetched by themselves when a game asks for them
- Controllers, touch layouts you can edit and share, mouse and keyboard, set for all games or for one

## Storage

| Part | Size | How often |
|---|---|---|
| Download | about 105 MB | once |
| Installed app with everything it needs | about 830 MB, of which Wine is 470 MB | once |
| x86-64 Wine, if you want it | about 355 MB | once |
| A game's Windows folder | about 5 MB; 10 to 40 MB for Steam games | per game |
| Shader and code caches | 10 to 300 MB, growing with play | per game |

A full copy of Windows files for every game would take 500 to 700 MB each. In DirectGames a game's folder links to the shared files and holds only what is its own: settings, saves and whatever an installer adds. Extra parts, such as Microsoft's older DirectX files or the Steam client files, are downloaded only when a game needs them.

Removing a game takes its folder and caches with it; its saves are kept as a backup unless you say otherwise.

Measured on an AYN Odin 3 Portal with eight games; the games themselves are not included.

## What it has in common with others

Like Winlator, Bannerlator, GameNative and other apps of its kind, DirectGames builds on the same open projects: Wine runs the Windows programs, FEX or Box64 translates PC code for ARM, DXVK and VKD3D-Proton turn DirectX into Vulkan. Game compatibility therefore comes largely from their work. Games that need kernel anti-cheat do not run.

## Credits

[Wine](https://www.winehq.org) and [Proton](https://github.com/ValveSoftware/Proton) · [FEX](https://github.com/FEX-Emu/FEX) · [Box64](https://github.com/ptitSeb/box64) · [cross86](https://github.com/asLody/cross86) · [DXVK](https://github.com/doitsujin/dxvk) · [VKD3D-Proton](https://github.com/HansKristian-Work/vkd3d-proton) · [Mesa](https://gitlab.freedesktop.org/mesa/mesa) · [Bannerlator](https://github.com/The412Banner/Bannerlator) · [WinNative](https://github.com/WinNative-Emu/WinNative) · [GameNative](https://github.com/utkarshdalal/GameNative) · [Winlator](https://github.com/brunodev85/winlator)

The idea of giving frames straight to Android's display was first shown by Pipetto's [DisplayX](https://github.com/Pipetto-crypto/DisplayX); none of its code is used. The full list with licences is in [docs/CREDITS.md](docs/CREDITS.md).

## Licence

[GPL-3.0](LICENSE)
