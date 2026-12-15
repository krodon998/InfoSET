#!/usr/bin/env bash
# Run from any working directory with g++, OpenMP and ImageMagick WebP support.
# Without a directory argument rebuild into drawable-nodpi. A separate destination
# can be used to compare a new render against the committed Android resources.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out=${1:-"$here/../../app/src/main/res/drawable-nodpi"}
mkdir -p "$out"
out=$(cd "$out" && pwd)
temp=$(mktemp -d)
trap 'rm -rf -- "$temp"' EXIT
cd "$temp"
mkdir prism
g++ -std=c++17 -O3 -ffast-math -fopenmp -march=native "$here/trace.cpp" -o trace
for field in cloud ink;do
    g++ -std=c++17 -Ofast "$here/$field.cpp" -o "$field"
    "./$field"
done
convert -size 896x992 -depth 8 rgb:prism/cloud.rgb -quality 87 prism/prism_cloud.webp
convert -size 768x768 -depth 8 rgb:prism/ink.rgb -quality 82 prism/prism_ink.webp
OMP_NUM_THREADS=${OMP_NUM_THREADS:-4} ./trace 96 288 2
for page in {0..7}; do
    panes=()
    for index in {0..11}; do
        printf -v file 'prism/gem%03d.rgba' "$((page*12+index))"
        convert -depth 8 -size 288x288 "rgba:$file" "$file.png"
        panes+=("$file.png")
    done
    montage "${panes[@]}" -background transparent -tile 4x3 -geometry +0+0 -quality 85 "prism/prism_crystal_$page.webp"
done
cp prism/prism_*.webp "$out/"
