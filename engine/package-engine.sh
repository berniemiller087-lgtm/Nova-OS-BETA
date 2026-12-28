#!/bin/bash
# Packs engine/out/pack and writes the manifest that the app pins.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
source "$here/versions.env"
out="$here/out"
name="nova-engine-arm64-v$ENGINE_VERSION.tar.xz"
repo=${GITHUB_REPOSITORY:?}

# Android denies link() in app storage, so the archive must not contain hard links.
tar --hard-dereference --sort=name --numeric-owner --owner=0 --group=0 \
  -C "$out/pack" -cf - . | xz -T0 -6 > "$out/$name"

sha=$(sha256sum "$out/$name" | cut -d' ' -f1)
size=$(stat -c %s "$out/$name")
unpacked=$(du -sb "$out/pack" | cut -f1)
entries=$(tar -tJf "$out/$name" | wc -l)

cat > "$out/engine-manifest.json" <<EOF
{
  "version": $ENGINE_VERSION,
  "url": "https://github.com/$repo/releases/download/engine-v$ENGINE_VERSION/$name",
  "sha256": "$sha",
  "size": $size,
  "unpackedSize": $unpacked,
  "entries": $entries,
  "components": {
    "Wine": "$WINE_VERSION",
    "Box64": "$BOX64_VERSION",
    "PRoot": "$PROOT_VERSION",
    "Debian": "$DEBIAN_SUITE"
  }
}
EOF
cat "$out/engine-manifest.json"
