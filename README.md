# DirectGames

A small Android app that runs Windows games with as few parts as possible between the game and the screen. There is no X11 and no Wayland: Wine talks straight to the app, and a game's frames go to the display without being copied.

Private test version. Android 11 or newer, 64-bit ARM.

| Folder | What it is |
|---|---|
| `app/` | The app: library, components, settings, controllers |
| `native/dgscreen` | Screen engine inside the app |
| `native/dgvk` | The Vulkan library games load; hands the screen buffers to the app |
| `native/dglink`, `dgdriver`, `dgprobe` | Messages, driver loading, driver check |
| `wine/winedirect.drv` | Our display part for Wine |
| `wine/winegstreamer` | Our video and sound decoding for Wine, on FFmpeg |
| `wine/ffmpeg.sh` | Builds the few FFmpeg parts it needs |
| `wine/opengl` | OpenGL: Mesa's Zink with our own display part, so OpenGL games also run on Vulkan |
| `app/prebuilt` | The app side of our Direct controller (from Bannerlator, GPL-3.0) |
| `pack/` | Puts Wine, drivers and translators into the app |

Design: [docs/superpowers/specs](docs/superpowers/specs/2026-12-23-directgames-design.md) · Work log: [PROGRESS_LOG.md](PROGRESS_LOG.md)

## Made by others, used here

[Wine](https://www.winehq.org) and Valve's [Proton](https://github.com/ValveSoftware/Proton) (LGPL-2.1) · [DXVK](https://github.com/doitsujin/dxvk) with the gplasync patch, and [DXVK-Sarek](https://github.com/pythonlover02/DXVK-Sarek) (zlib) · [VKD3D-Proton](https://github.com/HansKristian-Work/vkd3d-proton) (LGPL-2.1) · [FEX](https://github.com/FEX-Emu/FEX) (MIT) · [Mesa](https://gitlab.freedesktop.org/mesa/mesa) (Turnip, Zink) (MIT) · [OpenAL Soft](https://github.com/kcat/openal-soft) (LGPL-2.0) · FreeType, Fontconfig, GnuTLS and their helper libraries · ntsync-android by Joshua Tam (LGPL-3.0) · the small pictures for on-screen buttons from [Bannerlator](https://github.com/The412Banner/Bannerlator) (GPL-3.0), part of them first in [Winlator](https://github.com/brunodev85/winlator) (MIT)

The idea of handing a game's buffers straight to Android's display was first shown for Winlator by Pipetto's [DisplayX](https://github.com/Pipetto-crypto/DisplayX). None of its code is used here.
