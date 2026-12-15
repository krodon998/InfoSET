#!/usr/bin/env bash
# Run ./rebuild.sh to regenerate the checked-in WebPs. Use ./rebuild.sh --check
# for a byte comparison without writing to the resource directory.
# Offline tooling only. Requires a C++17 compiler and ImageMagick with WebP support.
set -euo pipefail

cd "$(dirname "$0")"
resources=../../../app/src/main/res/drawable-nodpi
if (( $# > 1 )) || [[ $# == 1 && $1 != --check ]]; then
    echo "Usage: $0 [--check]" >&2
    exit 2
fi
temp=$(mktemp -d)
trap 'rm -rf -- "$temp"' EXIT
encoder=convert
if command -v magick >/dev/null; then encoder=magick; fi
"${CXX:-g++}" -std=c++17 -Ofast -o "$temp/art" art.cpp

names=(field crown light peak umbra wind)
sizes=(1220x1220 624x624 1080x754 960x320 512x512 512x512)
for i in "${!names[@]}"; do
    format=rgb
    if [[ ${names[i]} == peak ]]; then format=rgba; fi
    file=observatory_${names[i]}.webp
    "$temp/art" "$i" | "$encoder" -size "${sizes[i]}" -depth 8 "$format:-" -quality 91 "$temp/$file"
done

for name in "${names[@]}"; do
    file=observatory_$name.webp
    if [[ ${1:-} == --check ]]; then
        cmp "$temp/$file" "$resources/$file"
    else
        cp "$temp/$file" "$resources/$file"
    fi
    echo "$file"
done
