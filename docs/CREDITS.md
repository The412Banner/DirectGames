# Credits and licences

DirectGames is under the [GPL-3.0](../LICENSE). It uses the following work of others.

## Programs and libraries

[Wine](https://www.winehq.org) and Valve's [Proton](https://github.com/ValveSoftware/Proton) (LGPL-2.1) · [DXVK](https://github.com/doitsujin/dxvk) with the gplasync patch, and [DXVK-Sarek](https://github.com/pythonlover02/DXVK-Sarek) (zlib) · for .NET and XNA games [Wine Mono](https://github.com/wine-mono/wine-mono) (MIT and others), downloaded when a game needs it · for DirectDraw [D7VK](https://github.com/WinterSnowfall/d7vk) (zlib), [cnc-ddraw](https://github.com/FunkyFr3sh/cnc-ddraw) (MIT) and [dxwrapper](https://github.com/elishacloud/dxwrapper) by Elisha Riedlinger · [VKD3D-Proton](https://github.com/HansKristian-Work/vkd3d-proton) (LGPL-2.1) · [FEX](https://github.com/FEX-Emu/FEX) (MIT) · [Box64](https://github.com/ptitSeb/box64) and Box64EC by ptitSeb (MIT) · [cross86](https://github.com/asLody/cross86) by Lody (MIT or Apache-2.0) · [Mesa](https://gitlab.freedesktop.org/mesa/mesa) (Turnip, Zink) (MIT) · [OpenAL Soft](https://github.com/kcat/openal-soft) (LGPL-2.0) · FreeType, Fontconfig, GnuTLS and their helper libraries · ntsync-android by Joshua Tam (LGPL-3.0) · the small pictures for on-screen buttons from [Bannerlator](https://github.com/The412Banner/Bannerlator) (GPL-3.0), part of them first in [Winlator](https://github.com/brunodev85/winlator) (MIT)

The idea of handing a game's buffers straight to Android's display was first shown for Winlator by Pipetto's [DisplayX](https://github.com/Pipetto-crypto/DisplayX). None of its code is used here.

What single games need ([fixes.txt](../app/src/main/text/fixes.txt)) is from the start script of Valve's [Proton](https://github.com/ValveSoftware/Proton/blob/HEAD/proton), Copyright (c) 2018-2022, Valve Corporation, BSD-3-Clause.
PhysX is NVIDIA's and comes from NVIDIA's server when a game needs it; it is unpacked with [sevenz-rust2](https://github.com/hasenbanck/sevenz-rust2) (Apache-2.0).
What a game's own files tell about it ([FileFixes.kt](../app/src/main/java/com/directgames/core/FileFixes.kt)) is from [DroidDeck](https://github.com/Droid-Deck/DroidDeck)'s game rules (droiddeck-game-env), GPL-3.0, by its team.

## Stores

| Part | Based on |
|---|---|
| Steam | the Steam client of [WinNative](https://github.com/WinNative-Emu/WinNative) (GPL-3.0), see [NOTICE](../native/stores/NOTICE.md) |
| Epic Games | [Legendary](https://github.com/legendary-gl/legendary) (GPL-3.0), by way of [GameNative](https://github.com/utkarshdalal/GameNative) and Bannerlator |
| GOG | [heroic-gogdl](https://github.com/Heroic-Games-Launcher/heroic-gogdl) (GPL-3.0) |
| Amazon | [nile](https://github.com/imLinguin/nile) (GPL-3.0) and the work of the [GameNative](https://github.com/utkarshdalal/GameNative) team |
| Xbox | [Xodus](https://github.com/xodus-gaming/xodus) (GPL-3.0) with the changes of [Nexus](https://github.com/domsvoboda/nexus-backend), loaded on first use |
| Xbox Cloud Gaming | [Even Better Xcloud](https://github.com/The412Banner/BannerCloud) (GPL-3.0); how it is spoken to is known from [Greenlight and xbox-xcloud-player](https://github.com/unknownskl/greenlight) by unknownskl (MIT) and [Better xCloud](https://github.com/redphx/better-xcloud) by redphx (MIT). The connection itself is Google's [WebRTC](https://webrtc.org) (BSD-3-Clause) in the build of [webrtc-sdk](https://github.com/webrtc-sdk/android), its larger part loaded on first use |
| Playing Steam games off line | [gbe_fork](https://github.com/Detanup01/gbe_fork) (LGPL-3.0), loaded when it is chosen |

## Parts taken from Bannerlator

Frame generation, screen effects and their sources: [native/bannerlator](../native/bannerlator/README.md).

For Mali chips: the shaders that convert PC textures are from [MaliBridge](https://github.com/ASEbrahim/MaliBridge) by ASEbrahim (GPL-3.0), with parts by Lee Gao (MIT) and Sergii Kudlai (MIT), see [native/dgvk/shaders](../native/dgvk/shaders/README.md). Its idea to keep them packed on the chip goes back to Lee Gao's [bcn_layer](https://github.com/leegao/bcn_layer). Offered for download, not part of the app: PanVK drivers by zenithblue, FristOneRR, GunaCharanTeja, faux123, HonoVK and DanishSalute, and GunaCharanTeja's DXML.
- [comet](https://github.com/imLinguin/comet) by Paweł Lidwin (imLinguin) and contributors, Apache-2.0: answers GOG games in GOG Galaxy's place (native/comet); its message formats are from [gog_protocols](https://github.com/Yepoleb/gog_protocols) by Yepoleb, CC0
- [DroidDeck](https://github.com/Droid-Deck/DroidDeck)'s EA store by Kurt Himebauch, GPL-3.0, which rests on [Maxima](https://github.com/ArmchairDevelopers/Maxima) by ArmchairDevelopers, GPL-3.0: how EA's games are answered without EA's program (native/stores/src/shop/ea)
- [DroidDeck](https://github.com/Droid-Deck/DroidDeck)'s Ubisoft store and launcher, GPL-3.0, whose notes rest on [Ubisoft-Connect-RE](https://github.com/Foxtrot47/Ubisoft-Connect-RE) by Foxtrot47: how Ubisoft's games are answered without Ubisoft Connect (native/stores/src/shop/ubisoft, native/ubi). Ubisoft's own files come from Ubisoft's server when the first such game starts

The HUD's own way to the GPU's load and clock ([native/gpu](../native/gpu)): Adreno first made for DroidDeck, Mali by [WinlatorMali](https://github.com/GunaCharanTeja/WinlatorMali) (GunaCharanTeja, MIT). The device details: Bannerlator's, first made for DroidDeck (GPL-3.0) by The412Banner, Kurt Himebauch, Danbro007, ASEbrahim, openMali and MaxsTechReview. The logo is set in [Outfit](https://github.com/Outfitio/Outfit-Fonts) (SIL OFL 1.1). Speed hints for Android: made for DroidDeck (GPL-3.0) by kmnkv1, Tapuuk and xlulx. Presets for FEX and Box64: Bannerlator's, some of them by WinNative, GameNative and WinlatorMali.
