#!/usr/bin/env bash
set -euo pipefail

# 由 createReleaseDistributable 产物与内置 libmpv.so.2 组装 AppDir 并生成静态 runtime AppImage
DIST_DIR="${1:-}"
LIBMPV_DIR="${2:-}"
APPIMAGE_ARCH="${3:-}"
OUTPUT_PATH="${4:-}"

if [ -z "$DIST_DIR" ] || [ -z "$LIBMPV_DIR" ] || [ -z "$APPIMAGE_ARCH" ] || [ -z "$OUTPUT_PATH" ]; then
  echo "用法: $0 <dist目录> <libmpv目录> <x86_64|aarch64> <输出AppImage路径>" >&2
  exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
EXCLUDE_FILE="${SCRIPT_DIR}/excludelist"
APPIMAGETOOL="${APPIMAGETOOL:-appimagetool}"

if [ ! -d "$DIST_DIR" ]; then
  echo "分发目录不存在: $DIST_DIR" >&2
  exit 1
fi
if ! ls "${LIBMPV_DIR}"/libmpv.so.2* >/dev/null 2>&1; then
  echo "未在 ${LIBMPV_DIR} 找到 libmpv.so.2*" >&2
  exit 1
fi

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT
APPDIR="${WORK_DIR}/Melodia.AppDir"

mkdir -p \
  "${APPDIR}/usr/bin" \
  "${APPDIR}/usr/lib/melodia" \
  "${APPDIR}/usr/share/applications" \
  "${APPDIR}/usr/share/icons/hicolor/256x256/apps" \
  "${APPDIR}/usr/share/icons/hicolor/512x512/apps"

# 保持 jpackage 生成的 bin/ 与 lib/ 相对布局不变
cp -a "${DIST_DIR}/." "${APPDIR}/usr/lib/melodia/"

LAUNCHER="${APPDIR}/usr/lib/melodia/bin/Melodia"
if [ ! -x "$LAUNCHER" ]; then
  echo "未找到可执行启动器: $LAUNCHER" >&2
  exit 1
fi
ln -s ../lib/melodia/bin/Melodia "${APPDIR}/usr/bin/melodia"

# 拷贝 libmpv.so.2 与同目录的精简 FFmpeg 共享库
cp -a "${LIBMPV_DIR}"/*.so* "${APPDIR}/usr/lib/"

# 读取排除清单并按 basename 匹配
mapfile -t EXCLUDE_PATTERNS < <(grep -vE '^\s*(#|$)' "$EXCLUDE_FILE" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')

is_excluded() {
  local name="$1"
  local pat
  for pat in "${EXCLUDE_PATTERNS[@]}"; do
    # shellcheck disable=SC2053
    if [[ "$name" == $pat ]]; then
      return 0
    fi
  done
  return 1
}

# 递归收集 libmpv 与 FFmpeg 依赖的非系统共享库
declare -A SEEN=()
QUEUE=()
for f in "${APPDIR}/usr/lib"/*.so*; do
  [ -f "$f" ] && [ ! -L "$f" ] && QUEUE+=("$f")
done

while [ "${#QUEUE[@]}" -gt 0 ]; do
  current="${QUEUE[0]}"
  QUEUE=("${QUEUE[@]:1}")
  while IFS= read -r lib_path; do
    [ -z "$lib_path" ] && continue
    [ ! -e "$lib_path" ] && continue
    real_path="$(readlink -f "$lib_path")"
    # 经 $ORIGIN rpath 解析到的已打包库
    case "$real_path" in "${APPDIR}"/*) continue ;; esac
    lib_name="$(basename "$lib_path")"
    real_name="$(basename "$real_path")"
    if is_excluded "$lib_name" || is_excluded "$real_name"; then
      continue
    fi
    if [ -n "${SEEN[$real_path]:-}" ]; then
      continue
    fi
    SEEN["$real_path"]=1
    cp -L "$real_path" "${APPDIR}/usr/lib/${lib_name}"
    QUEUE+=("${APPDIR}/usr/lib/${lib_name}")
  done < <(ldd "$current" 2>/dev/null | awk '$3 ~ /^\// { print $3 }')
done

# 写入 AppRun、desktop 文件与图标
install -m 0755 "${SCRIPT_DIR}/AppRun" "${APPDIR}/AppRun"
install -m 0644 "${SCRIPT_DIR}/melodia.desktop" "${APPDIR}/melodia.desktop"
install -m 0644 "${SCRIPT_DIR}/melodia.desktop" "${APPDIR}/usr/share/applications/melodia.desktop"
install -m 0644 "${REPO_ROOT}/desktopApp/icons/melodia-256.png" "${APPDIR}/usr/share/icons/hicolor/256x256/apps/melodia.png"
install -m 0644 "${REPO_ROOT}/desktopApp/icons/melodia-512.png" "${APPDIR}/usr/share/icons/hicolor/512x512/apps/melodia.png"
ln -s usr/share/icons/hicolor/256x256/apps/melodia.png "${APPDIR}/melodia.png"

mkdir -p "$(dirname "$OUTPUT_PATH")"

RUNTIME_ARGS=()
if [ -n "${APPIMAGE_RUNTIME_FILE:-}" ] && [ -f "${APPIMAGE_RUNTIME_FILE}" ]; then
  RUNTIME_ARGS=(--runtime-file "$APPIMAGE_RUNTIME_FILE")
fi

ARCH="$APPIMAGE_ARCH" "$APPIMAGETOOL" --appimage-extract-and-run "${RUNTIME_ARGS[@]}" "$APPDIR" "$OUTPUT_PATH"
chmod +x "$OUTPUT_PATH"
ls -lh "$OUTPUT_PATH"
