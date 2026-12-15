#!/usr/bin/env bash
# Dependencies: g++ with OpenMP, ImageMagick with WebP.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out=${1:-"$here/../../app/src/main/res/drawable-nodpi"}
mkdir -p "$out"
out=$(cd "$out" && pwd)
temp=$(mktemp -d)
trap 'rm -rf -- "$temp"' EXIT
cd "$temp"
g++ -std=c++17 -O3 -ffast-math -fopenmp "$here/pearl.cpp" -o planet
OMP_NUM_THREADS=${OMP_NUM_THREADS:-4} ./planet 60
for page in {0..4}; do
    panes=()
    for index in {0..11}; do
        printf -v file 'pearl_%02d.rgba' "$((page*12+index))"
        convert -depth 8 -size 304x304 "rgba:$file" "$file.png"
        panes+=("$file.png")
    done
    montage "${panes[@]}" -background transparent -tile 4x3 -geometry +0+0 -quality 86 "$out/pearl_$page.webp"
done
