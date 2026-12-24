# DirectGames

DirectGames is an Android app that plays Windows games. It brings its own Windows environment, connects to your game stores, and sends each game's picture straight to Android's display, without the desktop system that apps of this kind usually put in between.

It needs Android 11 or newer on a 64-bit ARM phone or handheld. The app is an early test version, and most testing so far has been on Snapdragon devices.

## What makes it different

- **No X11 and no Wayland.** Similar apps run a Linux display server between Wine and the screen. DirectGames has its own display driver for Wine, WineDirect, which talks to the app directly. The app hands each finished frame to Android without copying it.
- **One app, set up by itself.** There are no containers to create or manage. Every game gets its own small Windows folder, while the large files behind it are shared.
- **Mostly Rust.** The screen engine, the Vulkan layer and the store connections are written in Rust. The interface is Kotlin.

## What it can do

- One library for Steam and for games you add yourself; Epic Games, GOG, Amazon and Xbox are built in and still being tested
- Cloud saves, automatic backups, and saves brought over from other apps
- DirectX 7 to 12, OpenGL and Vulkan games
- HDR10, upscaling, screen effects and frame generation
- Controllers, touch layouts you can edit and share, mouse and keyboard

## What it has in common with others

Like Winlator, Bannerlator, GameNative and other apps of its kind, DirectGames builds on the same open projects: Wine runs the Windows programs, FEX translates PC code for ARM, DXVK and VKD3D-Proton turn DirectX into Vulkan. Game compatibility therefore comes largely from their work. Games that need kernel anti-cheat do not run.

## Credits

[Wine](https://www.winehq.org) and [Proton](https://github.com/ValveSoftware/Proton) · [FEX](https://github.com/FEX-Emu/FEX) · [DXVK](https://github.com/doitsujin/dxvk) · [VKD3D-Proton](https://github.com/HansKristian-Work/vkd3d-proton) · [Mesa](https://gitlab.freedesktop.org/mesa/mesa) · [Bannerlator](https://github.com/The412Banner/Bannerlator) · [WinNative](https://github.com/WinNative-Emu/WinNative) · [GameNative](https://github.com/utkarshdalal/GameNative) · [Winlator](https://github.com/brunodev85/winlator)

The idea of giving frames straight to Android's display was first shown by Pipetto's [DisplayX](https://github.com/Pipetto-crypto/DisplayX); none of its code is used. The full list with licences is in [docs/CREDITS.md](docs/CREDITS.md).

## Licence

[GPL-3.0](LICENSE)
