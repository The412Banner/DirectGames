#!/bin/sh
# Compiles the Android side of winedirect on the device, for quick tests.
# winedirect-local.sh HEADERS (from the wine-headers artifact) LAYER OUT.so
set -e
S=$(cd "$(dirname "$0")/../wine/winedirect.drv" && pwd); H=$1; U=$2/lib/wine/aarch64-unix; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
CC="/root/tools/bin/aarch64-android-clang --target=aarch64-linux-android28"
for f in link main opengl pointer window; do
  $CC -Wno-unused-command-line-argument -c -fPIC -O2 -fshort-wchar -fvisibility=hidden -Wall -Wno-pragma-pack -D__WINESRC__ -DWINE_UNIX_LIB -D_REENTRANT -I"$S" -I"$H/include" -o "$T/$f.o" "$S/$f.c"
done
$CC -shared -Wl,-Bsymbolic -Wl,-soname,winedirect.so -Wl,-z,defs -Wl,-z,max-page-size=16384 -s -o "$3" "$T"/*.o "$U/win32u.so" "$U/ntdll.so"
ls -l "$3"
