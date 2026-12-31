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

names=(field crown umbra)
sizes=(1240x1240 1240x1240 512x512)
for i in "${!names[@]}"; do
    format=rgba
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
