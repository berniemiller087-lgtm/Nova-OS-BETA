#!/bin/bash
# Builds the NOVA engine pack on a Linux ARM64 host. Needs root for debootstrap.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
source "$here/versions.env"
out="$here/out"
pack="$out/pack"
rootfs="$pack/rootfs"
cache="$out/cache"

[ "$(uname -m)" = aarch64 ] || { echo "ARM64 host required" >&2; exit 1; }
[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }

fetch() {
  local url=$1 sha=$2 dest=$3
  [ -f "$dest" ] || curl -fsSL --retry 4 -o "$dest" "$url"
  echo "$sha  $dest" | sha256sum -c -
}

rm -rf "$pack"
mkdir -p "$pack/host/lib" "$pack/licenses" "$cache"

fetch "$WINE_URL" "$WINE_SHA256" "$cache/wine.tar.xz"
fetch "$TERMUX_POOL/$PROOT_DEB" "$PROOT_SHA256" "$cache/proot.deb"
fetch "$TERMUX_POOL/$TALLOC_DEB" "$TALLOC_SHA256" "$cache/talloc.deb"
fetch "$TERMUX_POOL/$SHMEM_DEB" "$SHMEM_SHA256" "$cache/shmem.deb"

echo "== host tools"
termux="$cache/termux"
rm -rf "$termux"
for deb in proot talloc shmem; do dpkg-deb -x "$cache/$deb.deb" "$termux"; done
prefix="$termux/data/data/com.termux/files/usr"
cp "$prefix/bin/proot" "$prefix/libexec/proot/loader" "$prefix/libexec/proot/loader32" "$pack/host/"
cp -L "$prefix/lib/libtalloc.so.2" "$prefix/lib/libandroid-shmem.so" "$pack/host/lib/"

echo "== root filesystem"
debootstrap --variant=minbase \
  --include=ca-certificates,tigervnc-standalone-server,x11-xkb-utils,xkb-data,fonts-liberation,fontconfig,libfreetype6,libfontconfig1,libgnutls30t64,libx11-6,libxext6,libxrandr2,libxrender1,libxcursor1,libxi6,libxinerama1,libxcomposite1,libxfixes3,libxxf86vm1,libgl1,libglx-mesa0,libgl1-mesa-dri,libasound2t64,libdbus-1-3 \
  "$DEBIAN_SUITE" "$rootfs" "$DEBIAN_MIRROR"

echo "== box64"
if [ ! -d "$cache/box64/.git" ]; then git clone -q https://github.com/ptitSeb/box64 "$cache/box64"; fi
git -C "$cache/box64" checkout -q "$BOX64_COMMIT"
cmake -S "$cache/box64" -B "$cache/box64-build" -G Ninja \
  -DARM_DYNAREC=ON -DBAD_SIGNAL=ON -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX=/usr/local -DNO_LIB_INSTALL=ON
cmake --build "$cache/box64-build" -j"$(nproc)"
install -Dm755 "$cache/box64-build/box64" "$rootfs/usr/local/bin/box64"
strip "$rootfs/usr/local/bin/box64"
# Wine's ntdll.so needs the x86-64 libgcc_s, which the ARM64 root filesystem cannot provide.
for lib in libgcc_s.so.1 libstdc++.so.6 libunwind.so.8; do
  install -Dm644 "$cache/box64/x64lib/$lib" "$rootfs/usr/lib/box64-x86_64-linux-gnu/$lib"
done
for rc in "$cache/box64/system/"box64.box64rc; do [ -f "$rc" ] && install -Dm644 "$rc" "$rootfs/etc/box64.box64rc"; done

echo "== wine"
mkdir -p "$rootfs/opt/wine"
tar -xJf "$cache/wine.tar.xz" -C "$rootfs/opt/wine" --strip-components=1
rm -rf "$rootfs/opt/wine/include" "$rootfs/opt/wine/share/man"
find "$rootfs/opt/wine" -name '*.a' -delete

install -Dm755 "$here/guest/nova-session" "$rootfs/opt/nova/nova-session"
mkdir -p "$rootfs/prefix" "$rootfs/sdcard" "$rootfs/nova"
printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\n' > "$rootfs/etc/resolv.conf"
echo "127.0.0.1 localhost" > "$rootfs/etc/hosts"

echo "== licences"
cp "$cache/box64/LICENSE" "$pack/licenses/box64-MIT.txt"
curl -fsSL "https://raw.githubusercontent.com/wine-mirror/wine/wine-$WINE_VERSION/COPYING.LIB" -o "$pack/licenses/wine-LGPL-2.1.txt"
curl -fsSL "https://raw.githubusercontent.com/termux/proot/master/COPYING" -o "$pack/licenses/proot-GPL-2.0.txt"
mkdir -p "$pack/licenses/debian"
for d in "$rootfs"/usr/share/doc/*/; do
  [ -f "$d/copyright" ] && cp -L "$d/copyright" "$pack/licenses/debian/$(basename "$d").txt"
done
cat > "$pack/licenses/SOURCES.txt" <<EOF
Wine $WINE_VERSION            https://gitlab.winehq.org/wine/wine/-/tree/wine-$WINE_VERSION
Wine binary build      https://github.com/Kron4ek/Wine-Builds/releases/tag/$WINE_VERSION
Box64 $BOX64_VERSION           https://github.com/ptitSeb/box64/tree/$BOX64_COMMIT
x86-64 libgcc, libstdc++, libunwind  https://github.com/ptitSeb/box64/tree/$BOX64_COMMIT/x64lib (GCC: https://gcc.gnu.org, libunwind: https://github.com/libunwind/libunwind)
PRoot $PROOT_VERSION   https://github.com/termux/proot (recipe: https://github.com/termux/termux-packages/tree/master/packages/proot)
libtalloc              https://talloc.samba.org
libandroid-shmem       https://github.com/termux/libandroid-shmem
Debian $DEBIAN_SUITE packages  https://sources.debian.org (exact versions in rootfs/var/lib/dpkg/status)
EOF

echo "== prefix template"
template="$pack/prefix-template"
mkdir -p "$template"
install -Dm755 "$here/guest/nova-make-template" "$rootfs/opt/nova/nova-make-template"
mounted=()
unmount_all() { for m in "${mounted[@]}"; do umount -l "$m" 2>/dev/null || true; done; mounted=(); }
trap unmount_all EXIT
bind() { mount --bind "$1" "$2"; mounted=("$2" "${mounted[@]}"); }
mount -t proc proc "$rootfs/proc"; mounted=("$rootfs/proc")
bind /dev "$rootfs/dev"
mkdir -p "$rootfs/dev/shm"
bind "$template" "$rootfs/prefix"
chroot "$rootfs" /opt/nova/nova-make-template
unmount_all
trap - EXIT
rm -f "$rootfs/opt/nova/nova-make-template"
find "$rootfs/opt/wine" -type f -exec chmod a-w {} +

echo "== trim"
rm -rf "$rootfs"/var/cache/apt/* "$rootfs"/var/lib/apt/lists/* "$rootfs"/usr/share/{doc,man,info,locale,lintian} "$rootfs"/tmp/* "$rootfs"/tmp/.[!.]* "$rootfs"/root/.cache
find "$rootfs/dev" -mindepth 1 -delete 2>/dev/null || true
find "$pack" \( -type b -o -type c -o -type p -o -type s \) -delete

cat > "$pack/engine.json" <<EOF
{"version": $ENGINE_VERSION, "wine": "$WINE_VERSION", "box64": "$BOX64_VERSION", "proot": "$PROOT_VERSION", "base": "debian-$DEBIAN_SUITE-arm64"}
EOF
du -sh "$pack"/*
