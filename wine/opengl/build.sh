#!/bin/sh
# Builds OpenGL for Android arm64 (Mesa's EGL and Zink, OpenGL on top of Vulkan) with our own display
# part: build.sh MESA_SOURCE NDK_BIN OUT
set -e
S=$1 N=$2 O=$3 HERE=$(cd "$(dirname "$0")" && pwd)
cd "$S"
if [ ! -e .direct ]; then
  patch -p1 < "$HERE/mesa.patch"
  touch .direct
fi
cmp -s "$HERE/platform_direct.c" src/egl/drivers/dri2/platform_surfaceless.c || cp "$HERE/platform_direct.c" src/egl/drivers/dri2/platform_surfaceless.c
C=$(command -v ccache || true)
cat > direct.txt <<END
[binaries]
c = [${C:+'$C', }'$N/aarch64-linux-android30-clang']
cpp = [${C:+'$C', }'$N/aarch64-linux-android30-clang++', '--start-no-unused-arguments', '-static-libstdc++', '--end-no-unused-arguments']
ar = '$N/llvm-ar'
strip = '$N/llvm-strip'
c_ld = 'lld'
cpp_ld = 'lld'
pkg-config = 'false'
[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8'
endian = 'little'
END
# Turnip is only named, not built: together with "kgsl" it makes Mesa leave out desktop Linux's
# graphics library, which phones do not have.
[ -d build ] || meson setup build --cross-file direct.txt --prefix /usr --libdir lib -Dbuildtype=release -Db_ndebug=true \
  -Dplatforms= -Dgallium-drivers=zink -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Degl=enabled -Dopengl=true \
  -Dgles1=disabled -Dgles2=disabled -Dglx=disabled -Dgbm=disabled -Dglvnd=disabled -Dllvm=disabled -Dxmlconfig=disabled \
  -Dexpat=disabled -Dzstd=disabled -Dvalgrind=disabled -Dlibunwind=disabled -Dandroid-libbacktrace=disabled -Dvideo-codecs= -Dtools= \
  -Dc_args="-Wno-error" -Dcpp_args="-Wno-error" -Dc_link_args="-Wl,-z,max-page-size=16384" -Dcpp_link_args="-Wl,-z,max-page-size=16384"
E=$(ninja -C build -t targets all | grep -oE '^src/egl/libEGL\.so[0-9.]*:' | tr -d : | sort | tail -1)
ninja -C build "$E"
mkdir -p "$O/lib"
cp -L "build/$E" "$O/lib/libEGL.so.1"
for f in build/src/gallium/targets/dri/libgallium*.so; do cp -L "$f" "$O/lib/"; done
"$N/llvm-strip" "$O"/lib/*
"$N/llvm-readelf" -d "$O"/lib/* | grep -E 'NEEDED|SONAME'
