#!/usr/bin/env bash
# Installs an m65fs release jar into the local Maven repository (~/.m2), so the build finds
# io.github.paw:m65fs:VERSION without the m65fs sources.
#
#   tools/fetch-m65fs.sh            the version in pom.xml (m65fs.version)
#   tools/fetch-m65fs.sh 0.3.0      a given version
#
# The jar comes from the m65fs release on GitHub and must match its SHA-256 in tools/m65fs.sha256
# (add a line there when moving to a new release). Against the local checkout instead:
# (cd ../m65fs && ./mvnw -q -DskipTests install) and M65FS_VERSION=0.1.0-SNAPSHOT.
set -euo pipefail

HERE=$(cd "$(dirname "$0")/.." && pwd)
cd "$HERE"

V=${1:-$(./mvnw -q help:evaluate -Dexpression=m65fs.version -DforceStdout)}
JAR="m65fs-$V.jar"
URL="https://github.com/woepaul/m65fs/releases/download/v$V/$JAR"
SUMS="$HERE/tools/m65fs.sha256"

SUM=$(awk -v f="$JAR" '$2 == f { print $1 }' "$SUMS")
[[ -n "$SUM" ]] || { echo "no checksum for $JAR in tools/m65fs.sha256" >&2; exit 1; }

REPO=$(./mvnw -q help:evaluate -Dexpression=settings.localRepository -DforceStdout)
INSTALLED="$REPO/io/github/paw/m65fs/$V/$JAR"
if [[ -f "$INSTALLED" ]] && echo "$SUM  $INSTALLED" | sha256sum -c - >/dev/null 2>&1; then
  echo "== m65fs $V already installed ($INSTALLED)"
  exit 0
fi

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
echo "== downloading $URL"
curl -sSfL -o "$TMP/$JAR" "$URL"
echo "$SUM  $TMP/$JAR" | sha256sum -c - >/dev/null \
  || { echo "checksum mismatch for $JAR (expected $SUM)" >&2; exit 1; }

./mvnw -q install:install-file -Dfile="$TMP/$JAR" \
  -DgroupId=io.github.paw -DartifactId=m65fs -Dversion="$V" -Dpackaging=jar -DgeneratePom=true
echo "== m65fs $V installed ($INSTALLED)"
