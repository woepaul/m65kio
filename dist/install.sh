#!/bin/sh
# Installs m65kio from this release archive into ~/.local: the KIO worker (m65:, d64: ... d82:, hdd:),
# its native library, the right-click entries and the MIME types. Needs KDE Plasma 6 (KF6 KIO).
#
#   ./install.sh               install (or replace an installed version)
#   ./install.sh --templates   also "Create New" templates for disk images in ~/Templates
#
# KDE programs find the worker through QT_PLUGIN_PATH, set for your session in
# ~/.config/environment.d/m65kio.conf: active after logging out and in again.
# ~/.local/share/m65kio/uninstall.sh removes it again. INSTALL.md lists every file it installs.
#
# Maintainers: keep INSTALL.md up to date when this script changes
# (CI: tools/check-install-doc.sh).
set -eu

HERE=$(cd "$(dirname "$0")" && pwd)
templates=false
for a in "$@"; do
  case $a in
    --templates) templates=true ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *) echo "unknown option: $a" >&2; exit 1 ;;
  esac
done
[ "$(id -u)" != 0 ] || { echo "run it as yourself (it installs into your ~/.local), not as root" >&2; exit 1; }

# Qt's own plugin directory, which QT_PLUGIN_PATH must keep (/usr/lib64/qt6/plugins on Fedora)
qt_plugins() {
  for q in qtpaths6 qtpaths-qt6 /usr/lib64/qt6/bin/qtpaths /usr/lib/qt6/bin/qtpaths; do
    if command -v "$q" >/dev/null 2>&1; then
      "$q" --query QT_INSTALL_PLUGINS 2>/dev/null && return
    fi
  done
  for d in /usr/lib64/qt6/plugins /usr/lib/qt6/plugins /usr/lib/*-linux-gnu/qt6/plugins; do
    [ -d "$d/kf6/kio" ] && { echo "$d"; return; }
  done
  return 1
}
SYSTEM_PLUGINS=$(qt_plugins) || { echo "Qt 6 plugin directory not found: is KDE Plasma 6 installed?" >&2; exit 1; }
[ -d "$SYSTEM_PLUGINS/kf6/kio" ] || { echo "no KIO workers in $SYSTEM_PLUGINS/kf6/kio: is KF6 KIO installed?" >&2; exit 1; }

PLUGINS=$HOME/.local/lib64/plugins
LIBEXEC=$HOME/.local/libexec/m65kio
DATA=${XDG_DATA_HOME:-$HOME/.local/share}
STATE=$DATA/m65kio
MANIFEST=$STATE/installed-files

if [ -f "$MANIFEST" ]; then
  echo "== replacing the installed version"
  sh "$STATE/uninstall.sh" --keep-environment >/dev/null
fi
mkdir -p "$STATE"
: > "$MANIFEST"

put() {  # put SOURCE TARGET MODE (listed for uninstall.sh)
  mkdir -p "$(dirname "$2")"
  cp "$1" "$2.m65kio-new" && chmod "$3" "$2.m65kio-new" && mv -f "$2.m65kio-new" "$2"
  echo "$2" >> "$MANIFEST"
}

echo "== worker: $PLUGINS/kf6/kio"
put "$HERE/lib/kio_m65.so" "$PLUGINS/kf6/kio/kio_m65.so" 755
put "$HERE/lib/m65kio/libm65fs.so" "$PLUGINS/kf6/kio/m65kio/libm65fs.so" 755
echo "== disk name and blocks free in tooltips: $PLUGINS/kf6/kfilemetadata"
put "$HERE/lib/kfilemetadata_m65kio_cbmdisk.so" "$PLUGINS/kf6/kfilemetadata/kfilemetadata_m65kio_cbmdisk.so" 755

echo "== right-click entries: $DATA/kio/servicemenus"
put "$HERE/libexec/m65kio-open-image" "$LIBEXEC/m65kio-open-image" 755
put "$HERE/libexec/m65kio-edit-as" "$LIBEXEC/m65kio-edit-as" 755
put "$HERE/libexec/m65kio-header" "$LIBEXEC/m65kio-header" 755
put "$HERE/libexec/m65kio-reorder" "$LIBEXEC/m65kio-reorder" 755
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for f in d64 d71 d81 d80 d82; do
  sed -e "s|@FORMAT@|$f|g" -e "s|@M65KIO_OPEN_IMAGE@|$LIBEXEC/m65kio-open-image|g" \
    "$HERE/share/m65kio-open-image.desktop.in" > "$tmp/m65kio-open-$f.desktop"
  put "$tmp/m65kio-open-$f.desktop" "$DATA/kio/servicemenus/m65kio-open-$f.desktop" 755
done
for f in hdd floppy; do
  sed -e "s|@M65KIO_OPEN_IMAGE@|$LIBEXEC/m65kio-open-image|g" \
    "$HERE/share/m65kio-open-$f.desktop.in" > "$tmp/m65kio-open-$f.desktop"
  put "$tmp/m65kio-open-$f.desktop" "$DATA/kio/servicemenus/m65kio-open-$f.desktop" 755
done
for m in image-folder image-folder-local; do
  sed -e "s|@M65KIO_REORDER@|$LIBEXEC/m65kio-reorder|g" -e "s|@M65KIO_HEADER@|$LIBEXEC/m65kio-header|g" \
    "$HERE/share/m65kio-$m.desktop.in" > "$tmp/m65kio-$m.desktop"
  put "$tmp/m65kio-$m.desktop" "$DATA/kio/servicemenus/m65kio-$m.desktop" 755
done
for m in basic text; do
  sed -e "s|@M65KIO_EDIT_AS@|$LIBEXEC/m65kio-edit-as|g" \
    "$HERE/share/m65kio-edit-$m.desktop.in" > "$tmp/m65kio-edit-$m.desktop"
  put "$tmp/m65kio-edit-$m.desktop" "$DATA/kio/servicemenus/m65kio-edit-$m.desktop" 755
done

echo "== MIME types: $DATA/mime"
put "$HERE/share/m65kio-mime.xml" "$DATA/mime/packages/m65kio-mime.xml" 644
if command -v update-mime-database >/dev/null 2>&1; then
  update-mime-database "$DATA/mime"
fi

echo "== icons: $DATA/icons/hicolor"
for i in application-x-mega65-rom application-x-cbm-basic; do
  put "$HERE/share/$i.svg" "$DATA/icons/hicolor/scalable/mimetypes/$i.svg" 644
done

cp "$HERE/uninstall.sh" "$STATE/uninstall.sh"
chmod 755 "$STATE/uninstall.sh"

envfile=$HOME/.config/environment.d/m65kio.conf
if [ ! -f "$envfile" ]; then
  mkdir -p "$(dirname "$envfile")"
  cat > "$envfile" <<CONF
# m65kio: KDE programs and session services (kiod6, kio-fuse) find the worker in ~/.local
# (written by m65kio's install.sh, removed by its uninstall.sh)
QT_PLUGIN_PATH=\${HOME}/.local/lib64/plugins:$SYSTEM_PLUGINS
CONF
  echo "== QT_PLUGIN_PATH for your session: $envfile (log out and in again)"
fi

if $templates; then
  sh "$HERE/share/install-templates.sh"
fi

echo "== done. Uninstall: $STATE/uninstall.sh"
echo "Until you log in again: QT_PLUGIN_PATH=$PLUGINS dolphin m65:/"
