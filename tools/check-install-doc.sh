#!/usr/bin/env bash
# Checks that INSTALL.md names every file install.sh put down: each path in the install's
# installed-files list must have its file name in INSTALL.md's tree. CI runs it after
# installing the release archive; on failure, update INSTALL.md.
#
#   tools/check-install-doc.sh [INSTALLED_FILES] [INSTALL_MD]
set -euo pipefail

HERE=$(cd "$(dirname "$0")/.." && pwd)
MANIFEST=${1:-${XDG_DATA_HOME:-$HOME/.local/share}/m65kio/installed-files}
DOC=${2:-$HERE/INSTALL.md}
[[ -f "$MANIFEST" ]] || { echo "$MANIFEST not found (install first)" >&2; exit 1; }

missing=0
while IFS= read -r f; do
  [[ -n "$f" ]] || continue
  name=$(basename "$f")
  if ! grep -qF -- "$name" "$DOC"; then
    echo "not in $(basename "$DOC"): $f" >&2
    missing=1
  fi
done < "$MANIFEST"
for name in installed-files uninstall.sh m65kio.conf; do
  grep -qF -- "$name" "$DOC" || { echo "not in $(basename "$DOC"): $name" >&2; missing=1; }
done
[[ $missing = 0 ]] && echo "$(basename "$DOC") lists all $(grep -c . "$MANIFEST") installed files"
exit $missing
