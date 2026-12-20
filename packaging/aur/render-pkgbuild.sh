#!/usr/bin/env bash
set -euo pipefail

# 根据版本号与两架构 deb 产物生成填入校验和的 AUR PKGBUILD
RELVER="${1:-}"
DEB_X64="${2:-}"
DEB_ARM64="${3:-}"
OUT_PATH="${4:-}"

if [ -z "$RELVER" ] || [ -z "$DEB_X64" ] || [ -z "$DEB_ARM64" ] || [ -z "$OUT_PATH" ]; then
  echo "用法: $0 <版本号> <x64-deb路径> <arm64-deb路径> <输出PKGBUILD路径>" >&2
  exit 1
fi

for f in "$DEB_X64" "$DEB_ARM64"; do
  if [ ! -f "$f" ]; then
    echo "deb 文件不存在: $f" >&2
    exit 1
  fi
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TEMPLATE="${SCRIPT_DIR}/PKGBUILD.in"

# AUR pkgver 不允许连字符，将 1.2.3-beta.1 转为 1.2.3_beta.1
PKGVER="${RELVER//-/_}"
SHA_X64="$(sha256sum "$DEB_X64" | awk '{print $1}')"
SHA_ARM64="$(sha256sum "$DEB_ARM64" | awk '{print $1}')"

mkdir -p "$(dirname "$OUT_PATH")"
sed \
  -e "s/@PKGVER@/${PKGVER}/g" \
  -e "s/@RELVER@/${RELVER}/g" \
  -e "s/@SHA256_X86_64@/${SHA_X64}/g" \
  -e "s/@SHA256_AARCH64@/${SHA_ARM64}/g" \
  "$TEMPLATE" > "$OUT_PATH"
