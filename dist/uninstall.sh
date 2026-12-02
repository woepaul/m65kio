#!/bin/sh
# Removes m65kio as install.sh put it: every file it lists in ~/.local/share/m65kio/installed-files,
# the MIME types from the database and the QT_PLUGIN_PATH file it wrote. "Create New" templates in
# ~/Templates stay (yours to keep or delete). Described in INSTALL.md: keep it up to date.
set -eu

keep_env=false
for a in "$@"; do
  case $a in
    --keep-environment) keep_env=true ;;  # (install.sh, replacing an installed version)
    -h|--help) sed -n '2,4p' "$0"; exit 0 ;;
    *) echo "unknown option: $a" >&2; exit 1 ;;
  esac
done

DATA=${XDG_DATA_HOME:-$HOME/.local/share}
STATE=$DATA/m65kio
MANIFEST=$STATE/installed-files
[ -f "$MANIFEST" ] || { echo "m65kio is not installed ($MANIFEST missing)" >&2; exit 1; }

while IFS= read -r f; do
  [ -n "$f" ] || continue
  rm -f "$f"
  rmdir -p "$(dirname "$f")" 2>/dev/null || true  # directories left empty
done < "$MANIFEST"
if command -v update-mime-database >/dev/null 2>&1 && [ -d "$DATA/mime" ]; then
  mkdir -p "$DATA/mime/packages"  # (left empty if ours was the only package)
  update-mime-database "$DATA/mime"
fi

envfile=$HOME/.config/environment.d/m65kio.conf
if ! $keep_env && [ -f "$envfile" ] && grep -q "written by m65kio's install.sh" "$envfile"; then
  rm -f "$envfile"
  echo "removed $envfile (QT_PLUGIN_PATH is gone after logging out and in again)"
fi

rm -f "$MANIFEST" "$STATE/uninstall.sh"
rmdir "$STATE" 2>/dev/null || true
echo "m65kio removed"
