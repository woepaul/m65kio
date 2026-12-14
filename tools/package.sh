#!/usr/bin/env bash
# The release archive: m65kio-VERSION-PLATFORM.tar.gz with the built worker plugin and
# libm65fs.so, the helpers, right-click entries, MIME types, install.sh / uninstall.sh
# (dist/) and INSTALL.md (what install.sh puts where). Run after tools/build-native.sh and
# the CMake build (CI's worker job does).
#
#   tools/package.sh VERSION PLATFORM [BUILD_DIR]     e.g. tools/package.sh 0.1.0 linux-amd64
set -euo pipefail

HERE=$(cd "$(dirname "$0")/.." && pwd)
VERSION=$1
PLATFORM=$2
BUILD=${3:-$HERE/build}
NAME=m65kio-$VERSION-$PLATFORM
OUT=$HERE/target/dist
STAGE=$OUT/$NAME

PLUGIN=$(find "$BUILD" -name kio_m65.so -path '*kf6/kio*' | head -1)
[[ -n "$PLUGIN" ]] || { echo "kio_m65.so not found in $BUILD (cmake --build first)" >&2; exit 1; }
HEADER=$(find "$BUILD" -name m65kio-header -type f -perm -u+x | head -1)
REORDER=$(find "$BUILD" -name m65kio-reorder -type f -perm -u+x | head -1)
[[ -n "$HEADER" && -n "$REORDER" ]] || { echo "m65kio-header/-reorder not found in $BUILD (cmake --build first)" >&2; exit 1; }
EXTRACTOR=$(find "$BUILD" -name kfilemetadata_m65kio_cbmdisk.so | head -1)
[[ -n "$EXTRACTOR" ]] || { echo "kfilemetadata_m65kio_cbmdisk.so not found in $BUILD (cmake --build first)" >&2; exit 1; }
LIB=$HERE/target/native/libm65fs.so
[[ -f "$LIB" ]] || { echo "$LIB not found (tools/build-native.sh first)" >&2; exit 1; }

rm -rf "$STAGE"
mkdir -p "$STAGE/lib/m65kio" "$STAGE/libexec" "$STAGE/share"
install -m 755 "$PLUGIN" "$STAGE/lib/kio_m65.so"
install -m 755 "$LIB" "$STAGE/lib/m65kio/libm65fs.so"
install -m 755 "$EXTRACTOR" "$STAGE/lib/kfilemetadata_m65kio_cbmdisk.so"
install -m 755 "$HEADER" "$STAGE/libexec/m65kio-header"
install -m 755 "$REORDER" "$STAGE/libexec/m65kio-reorder"
strip --strip-unneeded "$STAGE/lib/kio_m65.so" "$STAGE/lib/kfilemetadata_m65kio_cbmdisk.so" "$STAGE/libexec/m65kio-header" "$STAGE/libexec/m65kio-reorder" 2>/dev/null || true
install -m 755 "$HERE/src/worker/m65kio-open-image" "$HERE/src/worker/m65kio-edit-as" "$STAGE/libexec/"
install -m 644 "$HERE"/src/worker/*.desktop.in "$HERE/src/worker/m65kio-mime.xml" "$STAGE/share/"
install -m 644 "$HERE"/src/worker/icons/*.svg "$STAGE/share/"
install -m 755 "$HERE/tools/install-templates.sh" "$STAGE/share/"
install -m 755 "$HERE/dist/install.sh" "$HERE/dist/uninstall.sh" "$STAGE/"
install -m 644 "$HERE/README.md" "$HERE/INSTALL.md" "$HERE/LICENSE" "$STAGE/"

tar -C "$OUT" -czf "$OUT/$NAME.tar.gz" --owner=0 --group=0 "$NAME"
echo "$OUT/$NAME.tar.gz"
