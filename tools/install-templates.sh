#!/usr/bin/env bash
# Puts "Create New" templates for empty disk images into your templates folder (~/Templates,
# xdg-user-dir TEMPLATES), which Dolphin's "Create New" menu reads. Run once; delete the ones you
# don't need (e.g. keep only the D81 one): this script never overwrites or restores existing files.
# INSTALL.md describes what this creates: keep it up to date.
#
#   tools/install-templates.sh              all five: d64 d71 d81 d80 d82
#   tools/install-templates.sh d81          only some
#
# Each template is a .desktop file (label, icon, the prompt for the name) plus an empty
# "new disk.dNN" in .source/. The new file is empty: on the MEGA65's card m65fs formats it right
# away; on this computer "m65: Open dNN disk image as folder" formats it when it is first opened.
set -euo pipefail

DIR=$(xdg-user-dir TEMPLATES 2>/dev/null || true)
if [[ -z "$DIR" || "$DIR" == "$HOME" ]]; then
  DIR="$HOME/Templates"   # (KDE ignores a templates folder set to the home folder itself)
fi
mkdir -p "$DIR/.source"

formats=("$@")
[[ ${#formats[@]} -gt 0 ]] || formats=(d64 d71 d81 d80 d82)
for f in "${formats[@]}"; do
  case $f in
    d64|d71|d81|d80|d82) ;;
    *) echo "unknown format: $f (d64 d71 d81 d80 d82)" >&2; exit 1 ;;
  esac
  up=${f^^}
  desktop="$DIR/$up disk image.desktop"
  source="$DIR/.source/new disk.$f"
  if [[ -e "$desktop" ]]; then
    echo "exists, kept: $desktop"
    continue
  fi
  [[ -e "$source" ]] || : > "$source"
  cat > "$desktop" <<EOF
[Desktop Entry]
Type=Link
Name=$up floppy image…
Comment=Name of the new $up floppy image:
URL=.source/new disk.$f
Icon=media-floppy
EOF
  echo "created: $desktop"
done
