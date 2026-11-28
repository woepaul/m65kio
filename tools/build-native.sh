#!/usr/bin/env bash
# Builds the shared library target/native/libm65fs.so (with libm65fs.h and graal_isolate.h) with
# GraalVM native-image, from the bridge jar and m65fs (its jar from ~/.m2, see pom.xml), then
# compiles and runs the C smoke test (src/test/c/smoke.c: the bridge's operations on a small FAT32 image) against it
# and against HotSpot's libjvm.so.
#
#   tools/build-native.sh [native-image options]
#   M65FS_VERSION=0.1.0-SNAPSHOT tools/build-native.sh     against the local m65fs checkout
#
# GraalVM: $GRAALVM_HOME, else the copy m65fs's tools/build-native.sh caches in ~/.cache/m65fs
# (downloaded and checksum-verified here too if missing; GraalVM Community for JDK 25).
set -euo pipefail

HERE=$(cd "$(dirname "$0")/.." && pwd)
VERSION=25.0.2
CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/m65fs"

case "$(uname -s)-$(uname -m)" in
  Linux-x86_64)  PLATFORM=linux-x64 ;;
  Linux-aarch64) PLATFORM=linux-aarch64 ;;
  *) echo "unsupported platform $(uname -s)-$(uname -m) (Linux only)" >&2; exit 1 ;;
esac

if [[ -z "${GRAALVM_HOME:-}" ]]; then
  GRAALVM_HOME=$(ls -d "$CACHE"/graalvm-community-openjdk-"$VERSION"*/ 2>/dev/null | head -1 || true)
  GRAALVM_HOME=${GRAALVM_HOME%/}
  if [[ -z "$GRAALVM_HOME" ]]; then
    F="graalvm-community-jdk-${VERSION}_${PLATFORM}_bin.tar.gz"
    U="https://github.com/graalvm/graalvm-ce-builds/releases/download/jdk-$VERSION"
    echo "== downloading GraalVM CE $VERSION into $CACHE"
    mkdir -p "$CACHE"
    curl -sSfL -o "$CACHE/$F" "$U/$F"
    curl -sSfL -o "$CACHE/$F.sha256" "$U/$F.sha256"
    (cd "$CACHE" && echo "$(cat "$F.sha256")  $F" | sha256sum -c - >/dev/null)
    tar xzf "$CACHE/$F" -C "$CACHE"
    exec "$0" "$@"
  fi
fi
NI="$GRAALVM_HOME/bin/native-image"
[[ -x "$NI" ]] || { echo "native-image not found in $GRAALVM_HOME/bin" >&2; exit 1; }

MVN_ARGS=(-q -DskipTests)
[[ -n "${M65FS_VERSION:-}" ]] && MVN_ARGS+=(-Dm65fs.version="$M65FS_VERSION")

echo "== jar"
rm -rf "$HERE/target/lib"
(cd "$HERE" && JAVA_HOME="$GRAALVM_HOME" ./mvnw "${MVN_ARGS[@]}" package)
JAR=$(ls "$HERE"/target/m65kio-bridge-*.jar | grep -v -e sources -e javadoc | head -1)
LIBS=$(ls "$HERE"/target/lib/*.jar | paste -sd:)
echo "== m65fs: $(cd "$HERE/target/lib" && ls m65fs-*.jar)"

OUT="$HERE/target/native"
rm -rf "$OUT"
mkdir -p "$OUT"

# Class path, not module path: with --module-path native-image leaves out m65fs's NIO provider
# (registered by "provides" in its module-info; the smoke test catches that). On the class path
# META-INF/services finds it, as in m65fs's own native build.
echo "== native-image ($("$NI" --version | head -1))"
"$NI" --shared -march=compatibility -cp "$JAR:$LIBS" -o "$OUT/libm65fs" "$@"

# The same test program against the native library and against HotSpot (libjvm.so), on a small
# FAT32 image (mkfs.fat, mcopy) holding the test's own source as a file.
IMG="$OUT/smoke.img"
rm -f "$IMG"
mkfs.fat -F 32 -s 1 -n M65KIO -C "$IMG" 40960 >/dev/null
mcopy -i "$IMG" "$HERE/src/test/c/smoke.c" ::SMOKE.C
SIZE=$(stat -c %s "$HERE/src/test/c/smoke.c")
CFLAGS=(-O1 -Wall -I"$GRAALVM_HOME/include" -I"$GRAALVM_HOME/include/linux")
echo "== smoke test: libm65fs.so"
cc "${CFLAGS[@]}" -o "$OUT/smoke" "$HERE/src/test/c/smoke.c" -L"$OUT" -lm65fs -Wl,-rpath,'$ORIGIN'
M65_IMAGE="$IMG" "$OUT/smoke" SMOKE.C "$SIZE"
JVM="$GRAALVM_HOME/lib/server"
echo "== smoke test: HotSpot ($JVM/libjvm.so)"
cc "${CFLAGS[@]}" -o "$OUT/smoke-hotspot" "$HERE/src/test/c/smoke.c" -L"$JVM" -ljvm -Wl,-rpath,"$JVM"
M65_IMAGE="$IMG" M65KIO_CLASSPATH="$JAR:$LIBS" "$OUT/smoke-hotspot" SMOKE.C "$SIZE"
rm -f "$OUT/smoke" "$OUT/smoke-hotspot" "$IMG"

echo "== done: $OUT/libm65fs.so ($(du -h "$OUT/libm65fs.so" | cut -f1))"
