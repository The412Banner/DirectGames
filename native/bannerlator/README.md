# Parts taken from Bannerlator

Copied from [Bannerlator](https://github.com/The412Banner/Bannerlator) (GPL-3.0), commit 2f5a352f7, unchanged but for `waylandrs/framegen/src/pacing.rs` (slow games):

| Folder | What it is | From |
|---|---|---|
| `waylandrs/{common,fx,framegen}` | screen effects, upscalers, frame generation (Rust) | Bannerlator |
| `winlator/*_frag.h`, `nis_coef.h` | the effects' shaders | Bannerlator; AMD FSR and CAS (MIT), NVIDIA NIS (MIT), Qualcomm SGSR (BSD-3-Clause) |
| `winlator/wfg` | WFG frame generation shaders | qwertypower, WinNative (MIT, `LICENSE.wfg`) |
| `winlator/winfg` | Win-FG frame generation shaders | Bannerlator; optical flow after AMD FidelityFX FSR3 (MIT) |
| `winlator/lsfg` | reads LSFG's shaders from the user's own Lossless.dll | WinNative, Eden (Camille LaVey), lsfg-vk (PancakeTAS), MAKO (Eugenio Segala), LSFG4-Android (snoozeGG), GPL-3.0 |
| `thirdparty/dxbc` | DXVK's shader translation | doitsujin (zlib) |
| `thirdparty/linkernsbypass` | opens a driver inside an app | Billy Laws (BSD-2-Clause) |
| `tools/lsfg4-fp16` | builds the half precision conversion with Khronos SPIRV-Tools (Apache-2.0) | Bannerlator |

The file manager on a game's desktop (`wfm.exe`, with GNU libcdio, GPL-3.0) and the look of that desktop come from Bannerlator as well; they are packed with the other parts (`pack/pack.py`, extras).

No Lossless Scaling shaders are in here: they come from the user's own copy.


ZeroFG 1.3.0 is vendored under `waylandrs/framegen/third_party/zerofg` and used under Apache-2.0. Its upstream license texts and attribution are kept beside the sources; the host adapter lives in `waylandrs/framegen/src/zerofg.rs` and `zerofg_ffi.cc`.
