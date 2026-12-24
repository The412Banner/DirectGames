# Shaders for PC textures

`bc_decode.comp` and the `.glsl` files are from [MaliBridge](https://github.com/ASEbrahim/MaliBridge) by ASEbrahim and contributors (GPL-3.0-or-later), commit 0bd1182, unchanged. Its ASTC, EAC and ETC2 parts go back to [etc2_encode](https://github.com/leegao/etc2_encode) by Lee Gao (MIT, licence in the files), its decoder to [bcdec](https://github.com/iOrange/bcdec) by Sergii Kudlai (MIT/Unlicense).

`build.sh` turns them into `../spv`.
