#!/usr/bin/env bash
# End-to-end test of the installed worker with kioclient, on a small FAT32 image (mkfs.fat,
# mcopy): ls, stat, cat (compared with the original), copy in, mkdir, move, delete, the errors,
# and the same inside a D81 image on the card. No MEGA65 involved.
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
check "ls: one \".\" entry" "1" "$(kioclient ls m65:/games | grep -c '^\.$')"
check "stat size" "300000" "$(kioclient stat 'm65:/GAMES/Big File.prg' | awk '$1 == "SIZE" { print $2 }')"
kioclient cat 'm65:/GAMES/Big File.prg' > "$TMP/out.prg"
check "cat = original" "same" "$(cmp -s "$TMP/big.prg" "$TMP/out.prg" && echo same || echo different)"
check "ls missing" "does not exist" "$(kioclient ls m65:/NOPE 2>&1 | grep -o 'does not exist')"
check "cat directory" "is a folder" "$(kioclient cat m65:/GAMES 2>&1 | grep -o 'is a folder')"
check "ls file" "is a file" "$(kioclient ls m65:/README.MD 2>&1 | grep -o 'is a file')"

# writing
K="kioclient --noninteractive"
head -c 200000 /dev/urandom > "$TMP/in.bin"
touch -d "2001-02-03 04:05:06" "$TMP/in.bin"
$K copy "$TMP/in.bin" m65:/GAMES/IN.BIN
check "copy in: size" "200000" "$(kioclient stat m65:/GAMES/IN.BIN | awk '$1 == "SIZE" { print $2 }')"
kioclient cat m65:/GAMES/IN.BIN > "$TMP/back.bin"
check "copy in: content" "same" "$(cmp -s "$TMP/in.bin" "$TMP/back.bin" && echo same || echo different)"
check "copy in: mtime kept" "2001" "$(kioclient stat m65:/GAMES/IN.BIN | awk '$1 == "MODIFICATION_TIME" { print $NF }')"
check "copy over existing refused" "already exists" "$($K copy "$TMP/big.prg" m65:/GAMES/IN.BIN 2>&1 | grep -o 'already exists')"
$K --overwrite copy "$TMP/big.prg" m65:/GAMES/IN.BIN
check "copy --overwrite" "300000" "$(kioclient stat m65:/GAMES/IN.BIN | awk '$1 == "SIZE" { print $2 }')"
$K mkdir m65:/NEWDIR
check "mkdir" "NEWDIR" "$(kioclient ls m65:/ | grep NEWDIR)"
$K move m65:/GAMES/IN.BIN m65:/NEWDIR/
check "move into folder" "IN.BIN" "$(kioclient ls m65:/NEWDIR | grep -v '^\.$')"
$K move m65:/NEWDIR/IN.BIN m65:/NEWDIR/renamed.bin
check "rename" "renamed.bin" "$(kioclient ls m65:/NEWDIR | grep -v '^\.$')"
$K copy "$TMP/out.prg" m65:/NEWDIR/
$K remove m65:/NEWDIR
check "remove folder with files" "" "$(kioclient ls m65:/ | grep NEWDIR)"
# disk images on the card (m65:/x.d81:/...); each kioclient call is a new worker, so this also
# checks that changes inside an image reach the card when the worker releases its session
: > "$TMP/empty"
$K copy "$TMP/empty" m65:/GAMES/DISK.D81
check "new empty .d81 is formatted" "819200" "$(kioclient stat m65:/GAMES/DISK.D81 | awk '$1 == "SIZE" { print $2 }')"
check "ls empty image" "" "$(kioclient ls m65:/GAMES/DISK.D81:/ | grep -v '^\.$')"  # __HEADER__ not listed
check "header of a new image" "new disk|00|3d" "$(kioclient cat m65:/GAMES/DISK.D81:/__HEADER__ | paste -sd'|')"
printf 'my games\nmg\n3d\n' > "$TMP/header"
$K --overwrite copy "$TMP/header" m65:/GAMES/DISK.D81:/__HEADER__
check "header written (image on the card)" "my games|mg|3d" "$(kioclient cat m65:/GAMES/DISK.D81:/__HEADER__ | paste -sd'|')"
printf '10 PRINT "HELLO"' > "$TMP/hello.prg"
$K copy "$TMP/hello.prg" m65:/GAMES/DISK.D81:/
$K copy "$TMP/big.prg" m65:/GAMES/disk.d81:/
check "copy into image: CBM names" "big hello" "$(kioclient ls m65:/GAMES/DISK.D81:/ | grep -v '^\.$' | sort | xargs)"
kioclient cat m65:/GAMES/DISK.D81:/big > "$TMP/big.back"
check "cat from image = original" "same" "$(cmp -s "$TMP/big.prg" "$TMP/big.back" && echo same || echo different)"
$K mkdir m65:/GAMES/DISK.D81:/tools
$K move m65:/GAMES/DISK.D81:/hello m65:/GAMES/DISK.D81:/tools/
check "mkdir and move inside image" "hello" "$(kioclient ls m65:/GAMES/DISK.D81:/tools | grep -v '^\.$')"
$K copy m65:/GAMES/DISK.D81:/tools/hello "$TMP/hello.back"
check "copy out of image" "same" "$(cmp -s "$TMP/hello.prg" "$TMP/hello.back" && echo same || echo different)"
$K move m65:/GAMES/DISK.D81:/big m65:/GAMES/BIG.PRG
check "move out of image (copy + delete)" "BIG.PRG|" "$(kioclient ls m65:/GAMES | grep -x BIG.PRG)|$(kioclient ls m65:/GAMES/DISK.D81:/ | grep -x big)"
$K copy m65:/GAMES/BIG.PRG m65:/GAMES/BIG2.PRG
check "copy card -> card" "300000" "$(kioclient stat m65:/GAMES/BIG2.PRG | awk '$1 == "SIZE" { print $2 }')"
$K remove m65:/GAMES/DISK.D81:/tools
check "remove folder in image" "" "$(kioclient ls m65:/GAMES/DISK.D81:/ | grep -v '^\.$')"
# disk images on this computer (d81: protocol, as Dolphin opens a clicked image)
LOCAL="$TMP/local"
mkdir -p "$LOCAL"
kioclient cat m65:/GAMES/DISK.D81 > "$LOCAL/disk.d81"
$K copy "$TMP/hello.prg" "d81:$LOCAL/disk.d81/"
$K mkdir "d81:$LOCAL/disk.d81/sub"
$K copy "$TMP/hello.prg" "d81:$LOCAL/disk.d81/sub/"
check "d81: local image" "hello sub" "$(kioclient ls "d81:$LOCAL/disk.d81" | grep -v '^\.$' | sort | xargs)"
$K --overwrite copy "$TMP/header" "d81:$LOCAL/disk.d81/__HEADER__"
check "d81: header written (local image)" "my games|mg|3d" "$(kioclient cat "d81:$LOCAL/disk.d81/__HEADER__" | paste -sd'|')"
check "d81: CBM file type shown" "PRG" "$(kioclient stat "d81:$LOCAL/disk.d81/hello" | awk '$1 == "DISPLAY_TYPE" { print $2 }')"
check "d81: directory order as creation time" "00:00:02 1970" "$(TZ=UTC kioclient stat "d81:$LOCAL/disk.d81/sub" | awk '$1 == "CREATION_TIME" { print $5, $6 }')"
printf 'sub\nhello\n' > "$TMP/order"
$K --overwrite copy "$TMP/order" "d81:$LOCAL/disk.d81/__ENTRY_SEQUENCE__"
check "d81: reordered" "sub hello" "$(kioclient ls "d81:$LOCAL/disk.d81" | grep -v '^\.$' | xargs)"
# the dialogs inside an opened image (M65KIO_DRY_RUN: print what they would edit)
DIALOGS=$(dirname "$(find "$PREFIX"/lib*/libexec "$PREFIX"/libexec -name m65kio-header -type f 2>/dev/null | head -1)")
check "disk name dialog: in a subfolder, the image's header" "d81:$LOCAL/disk.d81/__HEADER__|my games" \
  "$(M65KIO_DRY_RUN=1 "$DIALOGS/m65kio-header" "d81:$LOCAL/disk.d81/sub" | head -2 | paste -sd'|')"
check "disk name dialog: an image on the card" "m65:/GAMES/DISK.D81:/__HEADER__|my games" \
  "$(M65KIO_DRY_RUN=1 "$DIALOGS/m65kio-header" "m65:/GAMES/DISK.D81:" | head -2 | paste -sd'|')"
check "reorder dialog: the folder's order" "d81:$LOCAL/disk.d81/__ENTRY_SEQUENCE__|sub|hello" \
  "$(M65KIO_DRY_RUN=1 "$DIALOGS/m65kio-reorder" "d81:$LOCAL/disk.d81/" | paste -sd'|')"
check "d81: subfolder" "hello" "$(kioclient ls "d81:$LOCAL/disk.d81/sub" | grep -v '^\.$')"
kioclient cat "d81:$LOCAL/disk.d81/sub/hello" > "$TMP/hello.local"
check "d81: cat" "same" "$(cmp -s "$TMP/hello.prg" "$TMP/hello.local" && echo same || echo different)"
check "d81: outside an image redirects to the folder" "disk.d81" "$(kioclient ls "d81:$LOCAL" | grep -x disk.d81)"
: > "$LOCAL/new.d64"
check "d81: empty local file becomes an image" "|174848" "$(kioclient ls "d64:$LOCAL/new.d64" | grep -v "^\.$")|$(stat -c %s "$LOCAL/new.d64")"

# BASIC programs as text (PROGRAM.__BASIC__): on the card, in an image on the card, in a local image
printf '\x01\x08\x0c\x08\x0a\x00\x99\x20\x22\x48\x49\x22\x00\x00\x00' > "$TMP/basic.prg"  # 10 PRINT "HI"
printf '10 PRINT "BYE"\n20 GOTO 10\n' > "$TMP/basic.txt"
$K copy "$TMP/basic.prg" m65:/GAMES/BASIC.PRG
check "basic: listing on the card" '10 PRINT "HI"' "$(kioclient cat m65:/GAMES/BASIC.PRG.__BASIC__)"
$K --overwrite copy "$TMP/basic.txt" m65:/GAMES/BASIC.PRG.__BASIC__
check "basic: edited on the card" '10 PRINT "BYE"|20 GOTO 10' "$(kioclient cat m65:/GAMES/BASIC.PRG.__BASIC__ | paste -sd'|')"
check "basic: not listed" "" "$(kioclient ls m65:/GAMES | grep .__BASIC__)"
$K copy "$TMP/basic.prg" m65:/GAMES/DISK.D81:/
check "basic: marked in an image" "application/x-cbm-basic" "$(kioclient stat m65:/GAMES/DISK.D81:/basic | awk '$1 == "MIME_TYPE" { print $2 }')"
check "basic: listing in an image on the card" '10 PRINT "HI"' "$(kioclient cat m65:/GAMES/DISK.D81:/basic.__BASIC__)"
$K copy "$TMP/basic.prg" "d81:$LOCAL/disk.d81/"
$K --overwrite copy "$TMP/basic.txt" "d81:$LOCAL/disk.d81/basic.__BASIC__"
check "basic: edited in a local image" '10 PRINT "BYE"|20 GOTO 10' "$(kioclient cat "d81:$LOCAL/disk.d81/basic.__BASIC__" | paste -sd'|')"
check "basic: machine code refused" "not a BASIC program" "$(kioclient cat "d81:$LOCAL/disk.d81/sub/hello.__BASIC__" 2>&1 | grep -o 'not a BASIC program')"
cp "$TMP/basic.prg" "$LOCAL/local.prg"
check "basic: listing of a local file" '10 PRINT "HI"' "$(kioclient cat "d81:$LOCAL/local.prg.__BASIC__")"
$K --overwrite copy "$TMP/basic.txt" "d81:$LOCAL/local.prg.__BASIC__"
check "basic: local file edited" '10 PRINT "BYE"|20 GOTO 10' "$(kioclient cat "d81:$LOCAL/local.prg.__BASIC__" | paste -sd'|')"
EDIT=$((find "$PREFIX"/lib*/libexec "$PREFIX"/libexec -name m65kio-edit-as -type f 2>/dev/null || true) | head -1)
check "edit: URL opened" "d64:/home/u/x.d64/hello.__BASIC__" "$(M65KIO_OPEN=echo "$EDIT" .__BASIC__ d64:/home/u/x.d64/hello)"
check "edit: local path" "d81:/home/u/x.prg.__BASIC__" "$(M65KIO_OPEN=echo "$EDIT" .__BASIC__ /home/u/x.prg)"
check "edit: local URL" "d81:/home/u/x.prg.__BASIC__" "$(M65KIO_OPEN=echo "$EDIT" .__BASIC__ file:///home/u/x.prg)"
# PETSCII text: {clr}Hello, CR
printf '\x93\xc8\x45\x4c\x4c\x4f\x0d' > "$TMP/notes.seq"
$K copy "$TMP/notes.seq" m65:/GAMES/NOTES.SEQ
check "text: on the card" "{clr}Hello" "$(kioclient cat m65:/GAMES/NOTES.SEQ.__TEXT__)"
$K copy "$TMP/notes.seq" m65:/GAMES/DISK.D81:/
check "text: SEQ marked in an image" "application/x-cbm-seq" "$(kioclient stat m65:/GAMES/DISK.D81:/notes | awk '$1 == "MIME_TYPE" { print $2 }')"
printf 'Bye\n' > "$TMP/notes.txt"
$K --overwrite copy "$TMP/notes.txt" m65:/GAMES/DISK.D81:/notes.__TEXT__
check "text: edited in an image on the card" "c259450d" "$(kioclient cat m65:/GAMES/DISK.D81:/notes | od -An -tx1 | tr -d ' \n')"
check "text: upper case set" "ye" "$(kioclient cat m65:/GAMES/DISK.D81:/notes.__TEXT_UPPER__ | grep -o 'YE' | tr 'A-Z' 'a-z')"
cp "$TMP/notes.seq" "$LOCAL/notes.seq"
check "text: local file" "{clr}Hello" "$(kioclient cat "d81:$LOCAL/notes.seq.__TEXT__")"

# the menu entry's helper: which URL Dolphin is started with
OPEN=$((find "$PREFIX"/lib*/libexec "$PREFIX"/libexec -name m65kio-open-image -type f 2>/dev/null || true) | head -1)
open() { M65KIO_DOLPHIN=echo "$OPEN" "$1"; }
check "open: image on the card" "m65:/GAMES/x.d81:" "$(open m65:/GAMES/x.d81)"
check "open: local path" "d81:/home/u/My Disk.d81" "$(open "/home/u/My Disk.d81")"
check "open: file URL, upper case" "d64:/home/u/My Disk.D64" "$(open "file:///home/u/My%20Disk.D64")"
check "image on the card without a slash" "inode/x-cbm-directory" "$(kioclient stat m65:/GAMES/DISK.D81: | awk '$1 == "MIME_TYPE" { print $2 }')"
check "order: folders in images are CBM folders" "inode/x-cbm-directory|inode/x-cbm-directory" "$(kioclient stat m65:/GAMES/DISK.D81:/ | awk '$1 == "MIME_TYPE" { print $2 }')|$(kioclient stat "d81:$LOCAL/disk.d81/sub" | awk '$1 == "MIME_TYPE" { print $2 }')"
check "order: card folders are not" "" "$(kioclient stat m65:/GAMES | awk '$1 == "MIME_TYPE" && $2 ~ /cbm/ { print $2 }')"
check "header: MIME type (text)" "text/plain" "$(kioclient stat m65:/GAMES/DISK.D81:/__HEADER__ | awk '$1 == "MIME_TYPE" { print $2 }')"
check "image still clean (fsck)" "ok" "$(fsck.fat -n "$IMG" >/dev/null 2>&1 && echo ok || fsck.fat -n "$IMG" 2>&1 | tail -3)"

[[ $fails == 0 ]] && echo "== all passed" || { echo "== $fails failed"; exit 1; }
