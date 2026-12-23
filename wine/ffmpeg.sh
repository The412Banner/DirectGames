#!/bin/sh
# Builds the few FFmpeg parts game videos need, for Android arm64: ffmpeg.sh SOURCE NDK_BIN OUT
set -e
S=$1 N=$2 O=$3
VIDEO=wmv1,wmv2,wmv3,vc1,h264,hevc,mpeg1video,mpeg2video,mpeg4,msmpeg4v1,msmpeg4v2,msmpeg4v3,cinepak,indeo3,indeo5,vp6,vp6f,vp8,vp9,theora,mjpeg,msvideo1,msrle,rawvideo
SOUND=wmav1,wmav2,wmapro,wmalossless,wmavoice,aac,aac_latm,mp1,mp2,mp3,ac3,vorbis,opus,flac,adpcm_ms,adpcm_ima_wav,xma1,xma2,pcm_s16le,pcm_s24le,pcm_s32le,pcm_u8,pcm_f32le,pcm_alaw,pcm_mulaw
cd "$S"
./configure --target-os=android --arch=aarch64 --enable-cross-compile --cc="$N/aarch64-linux-android30-clang" --cxx="$N/aarch64-linux-android30-clang++" \
  --ar="$N/llvm-ar" --nm="$N/llvm-nm" --ranlib="$N/llvm-ranlib" --strip="$N/llvm-strip" --pkg-config=false \
  --prefix="$O" --enable-shared --disable-static --disable-everything --disable-autodetect --disable-programs --disable-doc --disable-network --disable-avdevice --disable-avfilter \
  --disable-debug --enable-small --enable-pic --extra-ldflags="-Wl,-z,max-page-size=16384" \
  --enable-decoder=$VIDEO,$SOUND --enable-parser=h264,hevc,mpegvideo,mpeg4video,vc1,aac,aac_latm,mpegaudio,ac3,vorbis,opus,vp8,vp9,flac \
  --enable-demuxer=asf,mov,avi,mpegps,mpegts,mpegvideo,m4v,mp3,aac,wav,matroska,ogg,flv,h264,flac,w64,xwma \
  --enable-bsf=h264_mp4toannexb,hevc_mp4toannexb,aac_adtstoasc,extract_extradata,vp9_superframe_split,null
make -j"$(nproc)"
make install
# Wine asks for the names with a version, which Android's build leaves out.
cd "$O/lib"
for l in avcodec avformat avutil swresample swscale; do
  v=$(sed -n "s/^#define LIB$(echo $l | tr a-z A-Z)_VERSION_MAJOR *//p" "$O/include/lib$l/version_major.h" "$O/include/lib$l/version.h" 2>/dev/null | head -1)
  echo "lib$l.so.$v"
  "$N/llvm-readelf" -d "lib$l.so" | grep -E 'SONAME|NEEDED'
done
