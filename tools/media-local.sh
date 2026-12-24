#!/bin/sh
# Compiles our video part on the device: media-local.sh HEADERS LAYER FFMPEG_SOURCE FFMPEG_LIBS OUT.so [x86_64]
# (FFMPEG_SOURCE/libavutil/avconfig.h must exist: ./configure makes it.)
A=${6:-aarch64}
# This NDK copy has nothing to start and end x86-64 libraries with; this one needs neither.
[ $A = x86_64 ] && MORE="-nostdlib -lc -ldl -Wl,--pack-dyn-relocs=none"
S=$(cd "$(dirname "$0")/../wine/winegstreamer" && pwd); L=$4
exec env -u TERMUX_EXEC__PROC_SELF_EXE /root/tools/bin/aarch64-android-clang --target=$A-linux-android28 -Wno-unused-command-line-argument \
  -fPIC -O2 -fshort-wchar -fvisibility=hidden -Wall -Wno-pragma-pack -Wno-deprecated-declarations -Wno-multichar -D__WINESRC__ -DWINE_UNIX_LIB -D_REENTRANT \
  -I"$S" -I"$1/include" -I"$3" -shared -Wl,-Bsymbolic -Wl,-soname,winegstreamer.so -Wl,-z,defs -Wl,-z,max-page-size=16384 -s -o "$5" "$S/media.c" \
  "$L/libavformat.so.62" "$L/libavcodec.so.62" "$L/libavutil.so.60" "$L/libswscale.so.9" "$L/libswresample.so.6" -lm $MORE
