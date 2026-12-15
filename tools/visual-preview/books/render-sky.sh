#!/usr/bin/env bash
# Run ./tools/visual-preview/books/render-sky.sh from the repository root.
# Optional first argument selects a different destination for verification.
# Requires a C++17 compiler and ImageMagick with WebP support.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
out="${1:-$here/../../../app/src/main/res/drawable-nodpi}"
mkdir -p "$out"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

if command -v magick >/dev/null 2>&1; then
    encoder=magick
else
    encoder=convert
fi

(
    cd "$work"
    "${CXX:-g++}" -std=c++17 -O3 "$here/cloud.cpp" -o cloud
    ./cloud
    "$encoder" -size 864x1472 -depth 8 rgba:sky.raw -quality 74 shelf_nebula.webp
    "$encoder" -size 624x624 -depth 8 rgba:luna.raw -quality 80 shelf_luna.webp
)
cp "$work"/shelf_{nebula,luna}.webp "$out/"
