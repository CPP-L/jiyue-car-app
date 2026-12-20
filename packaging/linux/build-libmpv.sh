#!/usr/bin/env bash
set -euo pipefail

# 在 Ubuntu 22.04 基线上构建仅音频的精简 FFmpeg 与 libmpv.so.2，FFmpeg 共享库与 libmpv 一并输出
MPV_VERSION="${MPV_VERSION:-v0.36.0}"
FFMPEG_VERSION="${FFMPEG_VERSION:-n6.0.1}"
OUT_DIR="${1:-}"
WORK_DIR="${2:-$(mktemp -d)}"

if [ -z "$OUT_DIR" ]; then
  echo "用法: $0 <输出目录> [工作目录]" >&2
  exit 1
fi

mkdir -p "$OUT_DIR" "$WORK_DIR"
OUT_DIR="$(cd "$OUT_DIR" && pwd)"
WORK_DIR="$(cd "$WORK_DIR" && pwd)"
PREFIX="${WORK_DIR}/prefix"
FFMPEG_SRC="${WORK_DIR}/ffmpeg-${FFMPEG_VERSION}"
MPV_SRC="${WORK_DIR}/mpv-${MPV_VERSION}"
MPV_BUILD="${WORK_DIR}/build-mpv-${MPV_VERSION}"
JOBS="$(nproc)"

if [ ! -d "$FFMPEG_SRC/.git" ]; then
  git -c advice.detachedHead=false clone --depth 1 --branch "$FFMPEG_VERSION" https://github.com/FFmpeg/FFmpeg.git "$FFMPEG_SRC"
fi
if [ ! -d "$MPV_SRC/.git" ]; then
  git -c advice.detachedHead=false clone --depth 1 --branch "$MPV_VERSION" https://github.com/mpv-player/mpv.git "$MPV_SRC"
fi

# 只保留在线与本地音乐用到的解封装、解码、协议；滤镜对应 MpvGainFilter 的 volume 与 alimiter；
# 封装器供 stream-record 写 mka 缓存；OpenSSL 3 与 LGPLv3 兼容，需 version3
(
  cd "$FFMPEG_SRC"
  ./configure \
    --prefix="$PREFIX" \
    --enable-shared --disable-static --enable-pic \
    --disable-programs --disable-doc --disable-avdevice --disable-postproc \
    --disable-everything \
    --enable-version3 --enable-openssl \
    --enable-protocol=file,pipe,data,crypto,tcp,tls,http,https,httpproxy,hls \
    --enable-demuxer=aac,ac3,aiff,ape,asf,caf,dsf,dts,eac3,flac,hls,iff,loas,matroska,mov,mp3,mpegts,ogg,tak,truehd,w64,wav,wv \
    --enable-decoder=aac,aac_latm,ac3,alac,ape,dca,dsd_lsbf,dsd_lsbf_planar,dsd_msbf,dsd_msbf_planar,eac3,flac,mlp,mp1,mp2,mp3,mp3float,opus,pcm_alaw,pcm_f32be,pcm_f32le,pcm_f64be,pcm_f64le,pcm_mulaw,pcm_s16be,pcm_s16le,pcm_s24be,pcm_s24le,pcm_s32be,pcm_s32le,pcm_s8,pcm_u8,tak,truehd,vorbis,wavpack,wmalossless,wmapro,wmav1,wmav2 \
    --enable-parser=aac,aac_latm,ac3,dca,flac,mlp,mpegaudio,opus,vorbis \
    --enable-muxer=matroska \
    --enable-filter=abuffer,abuffersink,aformat,anull,aresample,alimiter,volume \
    --extra-ldflags='-Wl,-rpath,$$ORIGIN'
  make -j"$JOBS"
  make install
)

# 视频输出与脚本全部关闭；libass 为 mpv 必需依赖
PKG_CONFIG_PATH="${PREFIX}/lib/pkgconfig" LDFLAGS='-Wl,-rpath,$ORIGIN' meson setup "$MPV_BUILD" "$MPV_SRC" \
  --buildtype=release \
  -Dlibmpv=true \
  -Dcplayer=false \
  -Dtests=false \
  -Dmanpage-build=disabled \
  -Dhtml-build=disabled \
  -Dpdf-build=disabled \
  -Dlua=disabled \
  -Djavascript=disabled \
  -Dlibarchive=disabled \
  -Dlibbluray=disabled \
  -Ddvdnav=disabled \
  -Dcdda=disabled \
  -Dvapoursynth=disabled \
  -Duchardet=disabled \
  -Dlcms2=disabled \
  -Drubberband=disabled \
  -Dzimg=disabled \
  -Djpeg=disabled \
  -Dplain-gl=disabled \
  -Dgl=disabled \
  -Dvulkan=disabled \
  -Dx11=disabled \
  -Dwayland=disabled \
  -Ddrm=disabled \
  -Dvaapi=disabled \
  -Dvdpau=disabled \
  -Dlibplacebo=disabled \
  -Dcaca=disabled \
  -Dsixel=disabled \
  -Dpulse=enabled \
  -Dalsa=enabled \
  -Dpipewire=enabled \
  -Djack=disabled \
  -Dsdl2=disabled \
  -Dopenal=disabled \
  -Doss-audio=disabled
meson compile -C "$MPV_BUILD"

# 构建目录下同名前缀还有 .p 中间目录，只取库文件与软链
find "$MPV_BUILD" -maxdepth 1 -name 'libmpv.so.2*' ! -type d -exec cp -a {} "$OUT_DIR/" \;
for lib in avcodec avformat avutil avfilter swresample swscale; do
  cp -a "${PREFIX}/lib/lib${lib}.so."* "$OUT_DIR/"
done
ls -lh "$OUT_DIR"
