# m65kio

<p align="center"><img src="docs/logo.png" alt="m65kio logo" width="600"></p>

[![Build](https://github.com/woepaul/m65kio/actions/workflows/build.yml/badge.svg)](https://github.com/woepaul/m65kio/actions/workflows/build.yml)

The SD card of your [MEGA65](https://mega65.org) in Dolphin: a KIO worker for `m65:/` URLs.
Browse the card like a local folder, open files with any KDE program, drag files onto it, create
folders, rename, delete. It works over Ethernet, with no card reader, and nothing has to be
installed on the MEGA65. Through [kio-fuse](https://invent.kde.org/system/kio-fuse), non-KDE
programs can use the card too.

![The root folder of a MEGA65's SD card in Dolphin, at m65:/](docs/dolphin-card.png)

The file system logic is [m65fs](https://github.com/woepaul/m65fs) (Java), the same code as the
`m65.*` command line tools. m65kio is the bridge between it and KDE's KIO.

- **Read and write:** listing, opening and copying files in both directions, new folders,
  rename and move, delete (also folders with contents), modification times kept.
- **Inside disk images on the card:** `m65:/GAMES/game.d81:/` shows the files of a D64, D71,
  D81 (with its subdirectories), D80 or D82 image like a folder: open, copy in and out, rename,
  delete, create folders in D81s. Names are shown as Unicode (PETSCII, lower/upper case set as
  in VICE's c1541); files copied in get a CBM name (`game.prg` becomes the PRG file `game`,
  `notes.seq` the SEQ file `notes`). A new empty file named `x.d81` becomes an empty disk.
- **Disk images on this computer too:** the same menu entry opens a local `.d64`, `.d71`,
  `.d81`, `.d80` or `.d82` as a folder (`d81:/home/you/game.d81`), with the same reading and
  writing, no MEGA65 needed.
- **PC hard disk and floppy images:** right-click a `.img` or `.hdd` file (FAT16 or FAT32, such as the z486
  core's `m65:/z486/hdd.img`), "m65: Open hard disk image as folder": browse, open, copy in and
  out, new folders, rename, delete, on the card and on this computer (`hdd:/home/you/hdd.img`).
  The image is read and written in place, never copied as a whole, so a 2 GB image opens in a
  fraction of a second. A D81 inside opens too. Only real hard disk images get the hard disk
  icon and the entry (by content: FAT16 or FAT32 in the first sector). PC floppy images (FAT12,
  `dos-622-disk1.img`) get the floppy icon and "m65: Open floppy image as folder".
- **Disk name and blocks free:** a disk image's name, ID and DOS type and its blocks free, as
  `DIR` shows them. On this computer in Dolphin's tooltip and Information panel when you hover
  an image (`Title: my games | mg | 3d`, `Description: 3160 blocks free`; KDE's file metadata,
  which also lets a search find the image by its disk name). Inside an opened image, on the card
  too, in the Information panel (F11) with nothing selected (`Disk: …`, `Blocks free: …`). Not
  for the images in a card folder: that would read every image while listing (~11 ms each).
- **Disk name and ID:** in an opened disk image, right-click the background (or a folder),
  "m65: Edit disk name and ID": a dialog with the disk name (up to 16 characters), the disk ID and the DOS type (2
  characters each), as `DIR` shows them (`new disk`, `00`, `3d`). OK renames the disk, on the
  card and locally. Scripts can do the same with the image's hidden file `__HEADER__` (three
  lines: `kioclient cat m65:/x.d81:/__HEADER__`, and copy a file over it).
- **Directory order:** in a disk image, View → Sort By → Created lists the files as `DIR` does,
  in the order of the disk's directory. (CBM DOS has no times; the "creation time" of a file in
  an image is its position, 1, 2, …, shown as seconds after 1 Jan 1970.)
- **Reorder a disk's directory:** in an opened disk image, right-click the background (or a D81
  subfolder), "m65: Reorder entries". Drag the entries to their place, or move
  the selected ones with Ctrl+Up / Ctrl+Down (Ctrl+Home / Ctrl+End: to the top / bottom). OK
  writes the new order to the disk, as a directory editor does; the files stay where they are,
  and Dolphin shows the new order (Sort By → Created). Scripts: the hidden file
  `__ENTRY_SEQUENCE__` in every folder of an image, the names one per line.
- **BASIC programs as text:** right-click a BASIC program, "m65: Edit as BASIC text", and it
  opens in your text editor as a listing (`10 PRINT "HELLO"`, keywords in capitals, `{clr}`-style
  names for control codes, as `m65.cat -b`). Save, and the text is tokenized back into the
  program (same load address and BASIC dialect: C64, C128, MEGA65, PET, Plus/4). Inside disk
  images the entry is offered only on BASIC programs; on the card on every `.prg` (a machine
  code program says "not a BASIC program"). A line without a number, or numbers that don't
  increase, aren't saved; the error says which line.
- **PETSCII text:** right-click a SEQ file (in a disk image) or a `.seq` file (on the card), "m65:
  Edit as PETSCII text" (lower/upper case set, mixed-case text) or "… (upper case set)"
  (capitals and graphics). Line ends become normal lines, control codes `{clr}`, `{red}` …;
  saving converts back, and an unchanged text saves byte for byte the same.
- **Short type names:** disk images show as "C1581 floppy image" (D64: C1541, D71: C1571,
  D80: C8050, D82: C8250) instead of "Commodore 1581 floppy disk image".
- **New disk images:** `tools/install-templates.sh` puts "Create New" templates into your
  templates folder (`~/Templates`): "D64 floppy image…", "D71…", "D81…", "D80…",
  "D82…" (or only some: `tools/install-templates.sh d81`). Delete the
  ones you don't need; the script never overwrites or restores them. On the card a new image is
  formatted right away; on this computer the menu entry formats it when it is first opened (any
  empty file with such a name works the same).
- **Files stay contiguous:** like the m65 tools, m65kio never fragments a file (some cores and
  the hypervisor can't use fragmented files).
- **Real progress:** files are written to the card as the data arrives, so Dolphin's progress
  bar shows the actual transfer, at m65fs's full speed (about 450 KiB/s writing). A cancelled
  copy leaves the card as it was.
- **Plays well with the m65 tools:** it finds the MEGA65 the way they do and shares the
  remembered address, and it gives the MEGA65 back a second after the last operation, so
  `m65.ls` and friends work alongside Dolphin.

<img src="docs/dolphin-menu-edit-basic.png" width="49%" alt="Dolphin's context menu on a BASIC program in a D64 image, with the entry m65: Edit as BASIC text"> <img src="docs/dolphin-kate-basic.png" width="49%" alt="The BASIC program opened as a text listing in Kate">

*A BASIC program in a D64 image on the card, edited as text: the menu entry, and the listing in Kate.*

Status: early; tested with an R6 board. Linux and KDE Plasma 6 only. No packages yet: build it
from source (below).

## What you need

- KDE Plasma 6 / KDE Frameworks 6 (Dolphin, KIO).
- A MEGA65 on the local network, wired, with remote mode on: DIP switch 2 on, and
  SHIFT+£ (or `m65.listen`) after every reset; the DIP switch alone doesn't do it. As for the m65
  tools. m65kio doesn't switch it on itself:
  SHIFT+£ over the network would reach every MEGA65 there and switch the others off. See the
  [m65fs README](https://github.com/woepaul/m65fs#what-you-need).

## Install a release

Download `m65kio-VERSION-linux-amd64.tar.gz` (or `-linux-aarch64`) from the
[releases](https://github.com/woepaul/m65kio/releases), then:

```sh
tar xzf m65kio-*-linux-amd64.tar.gz
cd m65kio-*-linux-amd64
./install.sh                # or ./install.sh --templates: also "Create New" disk images
```

It installs into `~/.local` (no root needed) and sets `QT_PLUGIN_PATH` for your session in
`~/.config/environment.d/m65kio.conf`: log out and in again, and every KDE program knows `m65:`
and `d64:` … `d82:`. Running `./install.sh` from a newer archive replaces the installed version;
`~/.local/share/m65kio/uninstall.sh` removes everything it installed (templates in `~/Templates`
stay). [INSTALL.md](INSTALL.md) (also in the archive) lists every file it installs and where.
Java is not needed: the library is a self-contained native image. The worker is built on
Fedora (current KF6 and Qt 6); a distribution with older KDE Frameworks may need a build from
source (below).

## Build and install from source

Build requirements: CMake, a C++ compiler, extra-cmake-modules and the KF6 KIO development
files (Fedora: `cmake gcc-c++ extra-cmake-modules kf6-kio-devel kf6-kfilemetadata-devel qt6-qtbase-devel`), plus
`dosfstools` and `mtools` for the tests. GraalVM for JDK 25 is downloaded by the build script
if `$GRAALVM_HOME` isn't set.

m65kio builds against the m65fs release named in `pom.xml` (0.4.0), whose jar
`tools/fetch-m65fs.sh` downloads and checks:

```sh
tools/fetch-m65fs.sh        # m65fs-0.4.0.jar into ~/.m2 (SHA-256 checked)
tools/build-native.sh       # target/native/libm65fs.so, about 10 s
cmake -B build -DCMAKE_INSTALL_PREFIX=$HOME/.local
cmake --build build && cmake --install build
tools/test-worker.sh        # end-to-end test with kioclient on a small card image
```

This installs the worker plugin into `~/.local/lib64/plugins/kf6/kio`, the library next to it
(`m65kio/libm65fs.so`, where the plugin looks for it) and the menu entries into `~/.local/share/kio/servicemenus` (with their helper in
`~/.local/lib64/libexec`) and the shorter disk image type names into `~/.local/share/mime`. "Create New" templates for disk images, if you want them:
`tools/install-templates.sh`. KDE programs find the plugin if that directory is on
`QT_PLUGIN_PATH`:

```sh
QT_PLUGIN_PATH=~/.local/lib64/plugins dolphin --new-window m65:/
```

To make that permanent, set it for the whole session, including KDE's background services
(kiod6 uploads files edited in non-KDE programs such as gvim, kio-fuse serves them as files):
`~/.config/environment.d/m65kio.conf` with

```
QT_PLUGIN_PATH=${HOME}/.local/lib64/plugins:/usr/lib64/qt6/plugins
```

then log out and in again. Or install with `-DCMAKE_INSTALL_PREFIX=/usr`.

## Using it

Open `m65:/` in Dolphin (or any KDE file dialog). Paths are those of the card: `m65:/GAMES`,
`m65:/LABS/KIOTESTS/file.prg`. Names are case-insensitive, as on the card. Inside a disk image,
right-click the image → **m65: Open d81 disk image as folder** (d64, d71, … likewise), or add `:/` after the image's name:
`m65:/GAMES/game.d81:/` (names there are case-sensitive, as on the drive). The same menu entry
opens local disk images, as `d81:/path/to/game.d81`.

![Dolphin's context menu on a D81 image on the card, with the entry m65: Open d81 disk image as folder](docs/dolphin-menu-open-d81.png)

From a terminal:

```sh
kioclient ls m65:/
kioclient cat m65:/TYPEME
kioclient copy game.prg m65:/GAMES/
```

**Which MEGA65:** `m65:/` is the one found on the network (or `M65_TARGET`). Once it is found,
browsing goes on at a URL with its MAC address as host: Dolphin shows
`m65://e2-7a-02-ff-86-e4/GAMES`. Bookmark that (Places, under a name of your choice): it always
means this one MEGA65. With several MEGA65s on one network, switch all but one off, open
`m65:/`, bookmark, and do the same for the next. Each MEGA65 gets its own worker, so both can be
busy at once. (`m65.discover` prints the MAC address too.) Only browsing is redirected: a copy
or `kioclient cat` to an `m65:/` path works on the MEGA65 found, as before.

Environment variables (as for the m65 tools):

| Variable | Meaning |
|---|---|
| `M65_TARGET=fe80::…%if` | The MEGA65's address for `m65:/` (not for `m65://MAC/`). Default: the address the m65 tools remember (`~/.cache/m65fs/target`), else discovery. |
| `M65_IMAGE=card.img` | An SD card image file instead of a MEGA65 (for testing). |
| `QT_LOGGING_RULES=kf.kio.workers.m65.debug=true` | Log each operation with its time (in the journal: `journalctl --user`). |

Things to know:

- While Dolphin works on `m65:/`, the program running on the MEGA65 is paused (grey border);
  a second after the last operation it continues where it was. The MEGA65 serves one session
  at a time: Dolphin's jobs run one after the other, and the worker and the `m65.*` commands
  wait up to 10 s for each other.
- A file is written to the card in one contiguous run. If no free run is large enough, Dolphin
  reports "disk full", even if the free space in total would suffice (`m65.defrag` and
  `m65.df --contiguous` help).
- It needs a MEGA65 core with the Ethernet run-and-continue trap, as the m65 tools do (see
  m65fs's README).

## How it works

```
Dolphin ── KIO ── kioworker ── kio_m65.so (C++, thin shim)
                                 │ JNI: JNI_CreateJavaVM, then static calls into the bridge
                                 ▼
                               libm65fs.so (GraalVM native image, --shared: SVM)
                                 bridge (Java) ── m65fs ── Ethernet ── MEGA65
                                 │ callbacks: JNI native methods bound with RegisterNatives
                                 ▼
                               kio_m65.so: listEntry, data, readData, …
```

Listing a folder, step by step: the worker calls into the SVM, and the SVM calls back into the
worker for each entry (those callbacks are the `listEntry`, `data`, … above).

```mermaid
sequenceDiagram
  participant D as Dolphin (KIO)
  participant S as kio_m65.so (C++)
  participant B as libm65fs.so (SVM: bridge + m65fs)
  participant M as MEGA65
  D->>S: listDir m65:/GAMES
  S->>B: listDir (JNI call)
  B->>M: read directory (Ethernet)
  M-->>B: entries
  loop for each file
    B-->>S: listEntry (callback)
    S-->>D: entry appears in Dolphin
  end
  B-->>S: returns
  S-->>D: finished
```

The worker plugin starts the SVM (Substrate VM, the Java runtime of a GraalVM native image)
inside the worker process through the JNI Invocation API. libm65fs.so is a GraalVM native image
built as a shared library (about 20 MB, m65fs included): its SVM starts in about 1 ms and needs
no installed Java. All file system logic is Java code running in the SVM;
the C++ side only translates between KIO and the bridge. The same plugin also runs against a
normal HotSpot JVM (`M65KIO_LIB=…/libjvm.so`, `M65KIO_CLASSPATH=…`) for debugging the Java side.

The worker keeps its session with the MEGA65 (and the session's directory cache) for a second
after each operation, so the bursts Dolphin sends (it looks up every folder of the path on each
drag event) cost one session. Measured on an R6 board, wired: listing a folder 45 ms in the
worker (like `m65.ls`), lookups within a burst under 1 ms, writing about 470 KB/s.

## Development

- `PLAN.md`: plan and status. `NOTES.md`: what has been worked out (m65fs API, the MEGA65's
  session model, timings, native-image and KIO details).
- m65kio builds against m65fs `${m65fs.version}` in `pom.xml`: a release (fetched by
  `tools/fetch-m65fs.sh`, checksum in `tools/m65fs.sha256`) or `0.1.0-SNAPSHOT`, built from
  the m65fs sources (`cd ../m65fs && ./mvnw -q -DskipTests install`). The scripts take
  `M65FS_VERSION=…`.
- Tests: `./mvnw verify` (the bridge's operations on FAT32 images made by `mkfs.fat`),
  `tools/build-native.sh` (a C program calling the native library and HotSpot through JNI),
  `tools/test-worker.sh` (the installed worker through `kioclient`). CI runs all three on
  Linux x86-64 and aarch64.
- Releasing: in `CHANGELOG.md`, rename `## Unreleased` to `## X.Y.Z (date)` (keep an empty
  `## Unreleased` above it) and commit, then `git tag vX.Y.Z && git push origin vX.Y.Z`. CI
  builds and tests the archives (`tools/package.sh`) and publishes them with that section as the
  release notes (`tools/release-notes.sh`); without a section for the version it refuses.

## Licence

GPL-3.0, like m65fs.
