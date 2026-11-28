#!/usr/bin/env bash
# End-to-end test of the installed worker with kioclient, on a small FAT32 image (mkfs.fat,
# mcopy): ls, stat, cat (compared with the original), and the errors. No MEGA65 involved.
#
#   tools/test-worker.sh [PREFIX]      PREFIX: where cmake --install put it (default ~/.local)
set -euo pipefail

HERE=$(cd "$(dirname "$0")/.." && pwd)
PREFIX=${1:-$HOME/.local}
PLUGINS=$( (ls -d "$PREFIX"/lib*/plugins "$PREFIX"/lib*/qt6/plugins 2>/dev/null || true) | head -1)
[[ -f "$PLUGINS/kf6/kio/kio_m65.so" ]] || { echo "kio_m65.so not found under $PREFIX" >&2; exit 1; }

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
IMG="$TMP/card.img"
mkfs.fat -F 32 -s 1 -n M65KIO -C "$IMG" 40960 >/dev/null
head -c 300000 /dev/urandom > "$TMP/big.prg"
mmd -i "$IMG" ::GAMES
mcopy -i "$IMG" "$TMP/big.prg" "::GAMES/Big File.prg"
mcopy -i "$IMG" "$HERE/PLAN.md" ::README.MD

export QT_PLUGIN_PATH="$PLUGINS" M65_IMAGE="$IMG"
export QT_QPA_PLATFORM=${QT_QPA_PLATFORM:-offscreen}
fails=0
check() {  # check NAME EXPECTED ACTUAL
  if [[ "$2" == "$3" ]]; then echo "ok    $1"; else echo "FAIL  $1: expected [$2], got [$3]"; fails=$((fails + 1)); fi
}

check "ls m65:/" "GAMES README.MD" "$(kioclient ls m65:/ | grep -v '^\.$' | sort | xargs)"
check "ls m65:/games (case-insensitive)" "Big File.prg" "$(kioclient ls m65:/games | grep -v '^\.$')"
check "stat size" "300000" "$(kioclient stat 'm65:/GAMES/Big File.prg' | awk '$1 == "SIZE" { print $2 }')"
kioclient cat 'm65:/GAMES/Big File.prg' > "$TMP/out.prg"
check "cat = original" "same" "$(cmp -s "$TMP/big.prg" "$TMP/out.prg" && echo same || echo different)"
check "ls missing" "does not exist" "$(kioclient ls m65:/NOPE 2>&1 | grep -o 'does not exist')"
check "cat directory" "is a folder" "$(kioclient cat m65:/GAMES 2>&1 | grep -o 'is a folder')"
check "ls file" "is a file" "$(kioclient ls m65:/README.MD 2>&1 | grep -o 'is a file')"

[[ $fails == 0 ]] && echo "== all passed" || { echo "== $fails failed"; exit 1; }
