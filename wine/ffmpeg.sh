#!/bin/sh
# Builds the few FFmpeg parts game videos need, for Android: ffmpeg.sh SOURCE NDK_BIN OUT [aarch64|x86_64]
set -e
S=$1 N=$2 O=$3 A=${4:-aarch64}
# The other one runs inside Box64, which has no use for hand-written machine code of its age, and cannot read packed relocations.
[ $A = x86_64 ] && MORE=--disable-x86asm LINK=" -Wl,--pack-dyn-relocs=none"
VIDEO=wmv1,wmv2,wmv3,vc1,h264,hevc,mpeg1video,mpeg2video,mpeg4,msmpeg4v1,msmpeg4v2,msmpeg4v3,cinepak,indeo3,indeo5,vp6,vp6f,vp8,vp9,theora,mjpeg,msvideo1,msrle,rawvideo
SOUND=wmav1,wmav2,wmapro,wmalossless,wmavoice,aac,aac_latm,mp1,mp2,mp3,ac3,vorbis,opus,flac,adpcm_ms,adpcm_ima_wav,xma1,xma2,pcm_s16le,pcm_s24le,pcm_s32le,pcm_u8,pcm_f32le,pcm_alaw,pcm_mulaw
cd "$S"
# "linux", because for "android" FFmpeg drops the version from its libraries' names, and Android's
# loader refuses Wine's file reader, which asks for the versioned ones.
./configure --target-os=linux --arch=$A --enable-cross-compile --cc="$N/$A-linux-android30-clang" --cxx="$N/$A-linux-android30-clang++" \
  --ar="$N/llvm-ar" --nm="$N/llvm-nm" --ranlib="$N/llvm-ranlib" --strip="$N/llvm-strip" --pkg-config=false \
  --prefix="$O" --enable-shared --disable-static --disable-everything --disable-autodetect --disable-programs --disable-doc --disable-network --disable-avdevice --disable-avfilter \
  $MORE --disable-debug --enable-small --enable-pic --extra-ldflags="-Wl,-z,max-page-size=16384$LINK" \
  --enable-decoder=$VIDEO,$SOUND --enable-parser=h264,hevc,mpegvideo,mpeg4video,vc1,aac,aac_latm,mpegaudio,ac3,vorbis,opus,vp8,vp9,flac \
  --enable-demuxer=asf,mov,avi,mpegps,mpegts,mpegvideo,m4v,mp3,aac,wav,matroska,ogg,flv,h264,flac,w64,xwma \
  --enable-bsf=h264_mp4toannexb,hevc_mp4toannexb,aac_adtstoasc,extract_extradata,vp9_superframe_split,null
make -j"$(nproc)"
make install
cd "$O/lib"
for l in avcodec:62 avformat:62 avutil:60 swresample:6 swscale:9; do
  "$N/llvm-readelf" -d "lib${l%:*}.so.${l#*:}" | grep -E "SONAME.*lib${l%:*}.so.${l#*:}"
done
