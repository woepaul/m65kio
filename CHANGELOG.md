# Changelog

Changes to m65kio, newest first. A release turns "Unreleased" into "VERSION (date)"; the GitHub
release takes its notes from that section (`tools/release-notes.sh`), and the release job refuses
to run without one.

## Unreleased

- **Icons for CBM files:** BASIC programs get m65kio's own icon, a listing (`10 FOR` / `20 PRINT` / `30 NEXT`) on a C64-blue page; other
  `*.prg` files the program icon (`application-x-executable`), SEQ files the text icon
  (`text-plain`). MEGA65 cores (`*.cor`) get the gears (`application-x-m4`), as the new type
  "MEGA65 core". The system programs in the card's root (`FREEZER.M65`, ...) get the shared
  library icon (`application-x-sharedlib`), as "MEGA65 system program". ROM images (`*.rom`,
  such as `MEGA65.ROM`) get m65kio's own icon, a chip (installed into the hicolor icon theme),
  as "ROM image".
- **BASIC programs outside disk images:** a `*.prg` on the card or on this computer that is a
  BASIC program now gets the BASIC icon too (it had the menu entry, but the program icon). On
  the card the worker reads each `*.prg`'s first sector (30 programs: 0.12 s to list); on this
  computer the MIME database looks at the load address and the first line link.
- **PETSCII texts without an extension on the card** (such as a `TYPEME` for the MEGA65's
  `TYPE`) are SEQ files now: the text icon and "m65: Edit as PETSCII text". The worker reads
  the first sector of each file without an extension: CR line ends, no LF and no $00, nearly
  all bytes printable.
- **Several MEGA65s on one network:** `m65://e2-7a-02-ff-86-e4/` is the MEGA65 with that MAC
  address (as a Places bookmark under a name of your choice); `m65:/` stays the one the m65 tools
  use. Each one gets its own worker. Copies between two MEGA65s go through this computer.
  Browsing `m65:/PATH` goes on at `m65://MAC/PATH` once the MEGA65 is found, so what Dolphin
  shows and bookmarks names that one MEGA65 (copies to `m65:/` paths are not redirected).
  Needs m65fs with `Mega65Finder.findMachine` (hyppo-loop).
- **Writing into a disk image on the card is much faster:** D64/D71/D81 images there are written
  in place through m65fs, only the blocks a change touches: copying a 2 KB file into a D81 takes
  0.13 s, 100 KB 0.27 s (before, each burst of changes wrote the whole 800 KB image back:
  1.6 s). `M65_IN_PLACE=0` in the worker's environment brings back the old way.
- **PC hard disk images** (`*.img`, `*.hdd`, FAT16 or FAT32, such as the z486 core's 2 GB
  `hdd.img`): right-click, "m65: Open hard disk image as folder", on the card
  (`m65:/z486/hdd.img:/`) and on this computer (the new protocol `hdd:`, `hdd:/home/you/hdd.img`).
  Read and written in place through m65fs, never copied as a whole; images nest (a D81 inside).
  Only real ones, by content (the first sector: FAT16 or FAT32, with or without a partition
  table), get the type "PC hard disk image", KDE's hard disk icon and the menu entry; other
  `*.img` files stay as they were. PC floppy images (FAT12, such as the z486 core's
  `dos-622-disk1.img`) likewise: the type "PC floppy image", the floppy icon, "m65: Open floppy
  image as folder". Needs m65fs with FAT16 and in-place
  images (hyppo-loop).
- **Remote mode is switched on automatically:** if the MEGA65 sends no beacon, m65kio types SHIFT+£
  on it over Ethernet, as `m65.listen` does. Needs DIP switch 2 on, and a MEGA65 that was found
  before. It takes about 10 s; a running program sees the key.
- **A core without the run-and-continue trap no longer crashes** when `m65:/` is opened (m65fs);
  the running program is still interrupted.
- **A busy MEGA65** (an m65 tool is copying) is reported after 10 s, without searching for it first.
- **Cancelling a copy from or within the card ends it properly:** the session with the MEGA65 is closed at
  once, also when the application quits or crashes; before, the MEGA65's program waited seconds
  for its watchdog, and the status line stayed on its screen. A cancelled copy within the card leaves the target as it was.

## 0.2.3 (2026-12-02)

The MEGA65's SD card as a folder in **Dolphin** and every KDE program: `m65:/`, over Ethernet, no card reader and nothing to install on the MEGA65.

v0.2.3 changes nothing in the worker: the archive now says exactly what installing it does.

### What's new

- **INSTALL.md in the release archive:** every file `install.sh` puts into your home folder, as a tree, what it needs (KDE Plasma 6, no Java, no m65fs), and what updating and uninstalling do.
- **README:** new screenshots, and a step-by-step diagram of how the worker and libm65fs.so call each other.
- Built on [m65fs](https://github.com/woepaul/m65fs) 0.5.4, as 0.2.2.

### Tested

- On every build: a fresh install of the release archive as a normal user is checked against INSTALL.md (every installed file must be listed), then tested end to end with `kioclient` and uninstalled.

### Getting started

Download `m65kio-0.2.3-linux-amd64.tar.gz` (or `-linux-aarch64`), unpack it, read INSTALL.md if you like, and run `./install.sh`; it replaces 0.2.x. Then quit Dolphin completely and start it again. More in [0.2.0](https://github.com/woepaul/m65kio/releases/tag/v0.2.0).

### Known limits

As for [0.2.0](https://github.com/woepaul/m65kio/releases/tag/v0.2.0).

## 0.2.2 (2026-12-01)

The MEGA65's SD card as a folder in **Dolphin** and every KDE program: `m65:/`, over Ethernet, no card reader and nothing to install on the MEGA65.

v0.2.2 makes text editing work on more files: PETSCII text converted from ASCII, and programs and texts on your computer.

### What's new

- **"Edit as PETSCII text" reads ASCII-converted files as text:** capitals at $61-$7A (as in the card's `TYPEME`) show as capitals instead of `{$71}uick`. Saving keeps the file's own byte forms, so an unchanged text saves exactly as it was.
- **"Edit as BASIC text" and "Edit as PETSCII text" for files on your computer:** `*.prg` and `*.seq` files outside disk images get the same right-click entries.
- Built on [m65fs](https://github.com/woepaul/m65fs) 0.5.4.

### Tested

- In Dolphin and Kate with a MEGA65 R6: the card's `TYPEME` edited as PETSCII text.
- On every build: tests for converted and usual texts, local files' text views, and the end-to-end checks with `kioclient`; the release archives installed and checked as a normal user.

### Getting started

Download `m65kio-0.2.2-linux-amd64.tar.gz` (or `-linux-aarch64`), unpack it and run `./install.sh`; it replaces 0.2.x. Then quit Dolphin completely and start it again. More in [0.2.0](https://github.com/woepaul/m65kio/releases/tag/v0.2.0).

### Known limits

As for [0.2.0](https://github.com/woepaul/m65kio/releases/tag/v0.2.0).

## 0.2.1 (2026-12-01)

The MEGA65's SD card as a folder in **Dolphin** and every KDE program: `m65:/`, over Ethernet, no card reader and nothing to install on the MEGA65.

v0.2.1 tidies the right-click menus: outside a disk image you open it, inside you work on it.

### What's new

- **On a disk image file there is only "m65: Open … disk image as folder".**
- **Inside the opened image** (right-click the background, or a folder in it) are "m65: Reorder entries" and "m65: Edit disk name and ID", on the card and on your computer. From a D81 subfolder the dialog edits the disk's header.

### Tested

- In Dolphin with a MEGA65 R6: the entries outside and inside images, on the card and locally.
- KDE's own menu code, as Dolphin calls it, offers the two entries inside images and only "Open" on image files, none on card folders; on every build the dialogs are checked to find the disk's header from the top folder, a D81 subfolder and an image on the card.

### Getting started

Download `m65kio-0.2.1-linux-amd64.tar.gz` (or `-linux-aarch64`), unpack it and run `./install.sh`; it replaces 0.2.0. Then quit Dolphin completely and start it again. More in [0.2.0](https://github.com/woepaul/m65kio/releases/tag/v0.2.0).

### Known limits

As for [0.2.0](https://github.com/woepaul/m65kio/releases/tag/v0.2.0).

## 0.2.0 (2026-12-01)

The MEGA65's SD card as a folder in **Dolphin** and every KDE program: `m65:/`, over Ethernet, no card reader and nothing to install on the MEGA65.

v0.2.0 is about disk images: put a disk's directory in any order with drag and drop, see it in that order, rename a disk in a small dialog, and see disk names and blocks free in Dolphin. Copying from one image into another on the card is 40 times faster, and the MEGA65 now shows what the worker is doing. Built on [m65fs](https://github.com/woepaul/m65fs) 0.5.0.

### What's new

**Disk images**
- **Reorder a disk's directory:** in an opened image, right-click the background (or a D81 subfolder) → "m65: Reorder entries". Drag the entries to their place, or move the selected ones with Ctrl+Up/Down, Ctrl+Home/End. OK writes the new order to the disk, as a directory editor does (the files stay where they are), and Dolphin reloads the folder.
- **See the directory order:** View → Sort By → **Created** lists the files of an image as `DIR` does. CBM DOS has no times, so the "creation time" of a file in an image is its position (shown as seconds after 1 Jan 1970). On the card the times stay real.
- **Rename a disk in a dialog:** right-click a disk image → "m65: Edit D81 disk name and ID": disk name, ID and DOS type, checked as you type. `__HEADER__` is no longer listed inside images, so select-all and copy take only the files (scripts can still read and write it).
- **Disk name and blocks free:** hover a disk image on your computer and Dolphin's tooltip shows "Title: my games | mg | 3d" and "Description: 3160 blocks free" (also in the Information panel, and Baloo's search finds images by disk name). Inside an opened image, on the card too, the Information panel (F11) with nothing selected shows "Disk: …" and "Blocks free: …".
- **Copying from one image into another on the card is fast:** both stay open instead of being swapped for every file. 20 small files from a D64 into a D81: 48.6 s before, 1.2 s now.
- **C128 CP/M disks** get a clear error ("Not a regular CBM DOS disk (CP/M, another format, or damaged) …") instead of a broken directory chain.

**The MEGA65**
- **The transfer helper shows what the worker does,** a line per operation as for the m65 tools: `kio: listDir /GAMES`, `kio: copy /a.prg /x.d81:/a`, in red with "failed" when it fails. Not for `stat` (Dolphin sends dozens a second).
- **Error messages start with a capital letter.**

### Tested

- **On a MEGA65 R6** over Ethernet, in Dolphin: reordering images on the card and locally, with Sort By → Created showing the new order right away; the disk name tooltips of local images; the lines on the transfer helper's screen, also for failures.
- **On the R6 with `kioclient`:** copying 20 files between images on the card (the timing above, the files read back unchanged); a folder of 68 images still lists in 0.13 s.
- **With KDE's own code** (small test programs using Dolphin's lister, its context menu logic and its metadata extraction): the reorder entry inside images on the card and locally, also for view URLs ending in a slash, never on card folders; the folder refresh after a reorder; the F11 disk info of an image's top folder; the extractor's blocks free equal to m65fs's on all five formats and on real disks.
- **Automated, on every build** (GitHub Actions, Linux amd64 and aarch64): the bridge's tests, the native library through JNI, and the end-to-end checks with `kioclient` (now also reordering, the directory order, the CBM folder type). The release archives are installed as a normal user and checked the same way.

### Getting started

1. Download `m65kio-0.2.0-linux-amd64.tar.gz` (or `-linux-aarch64`), then:
   ```sh
   tar xzf m65kio-0.2.0-linux-amd64.tar.gz
   cd m65kio-0.2.0-linux-amd64
   ./install.sh               # or: ./install.sh --templates
   ```
   It installs into `~/.local`, no root needed, and replaces 0.1.0.
2. **Quit Dolphin completely and start it again** (it loads the new right-click entries and tooltips). A first install also needs a log out and in, see [0.1.0](https://github.com/woepaul/m65kio/releases/tag/v0.1.0).
3. In an image, choose View → Sort By → Created to see its directory order.

Uninstall: `~/.local/share/m65kio/uninstall.sh`. Building from source now also needs `kf6-kfilemetadata-devel`.

### Known limits

- **KDE Plasma 6 on Linux**, amd64 or aarch64, as for 0.1.0; one MEGA65 operation at a time.
- **Two entries with the same name** (separator lines on scene disks) show once in Dolphin, which addresses files by name; the reorder dialog shows both.
- **No disk info for the images listed in a card folder:** reading each while listing costs about 11 ms per image. `m65.df m65:/DIR/*.d81` (m65fs 0.5.0) shows them all at once.
- **The tooltip labels for local images are "Title" and "Description":** KDE's file metadata has no labels of its own.
- **"m65: Reorder entries" is missing at an image's top level on the card when its address ends in a slash** (typed, or Up from a D81 subfolder): Dolphin then doesn't pass the folder's type. "Open disk image as folder" opens images without the slash.
- REL files, GEOS VLIR files and the headers of D81 subfolders are not shown; Kate's "Add newline at end of file on save" adds a CR to PETSCII text.

## 0.1.0 (2026-11-30)

The MEGA65's SD card as a folder in **Dolphin** and every KDE program: `m65:/`, over Ethernet, no card reader and nothing to install on the MEGA65.

v0.1.0 is the first release. Browse the card, copy files both ways with real progress, open D64, D71, D81, D80 and D82 disk images as folders (on the card and on your computer), rename a disk, and edit BASIC programs and PETSCII text in Kate. The file system work is done by [m65fs](https://github.com/woepaul/m65fs) 0.4.0, the library behind the `m65.*` tools.

![The c64 folder of a MEGA65's SD card in Dolphin](https://raw.githubusercontent.com/woepaul/m65kio/v0.1.0/docs/dolphin-c64.png)

### What's in it

**The SD card**
- **`m65:/` in Dolphin**, file dialogs and every KDE program: list, open, copy in and out, drag and drop, create folders, rename, move, delete. Through kio-fuse, non-KDE programs (gvim, …) can open the files too.
- **Real progress when copying to the card.** Files are written as the data arrives, at m65fs's full speed (about 450 KiB/s writing), so the progress bar shows the actual transfer. A cancelled copy leaves the card as it was.
- **No fragmented files.** Like the m65 tools, every file is written contiguously (some cores and the hypervisor can't use fragmented files).
- **Finds the MEGA65 like the m65 tools:** the remembered address, else its beacon; `M65_TARGET` sets it.
- **Doesn't block the m65 tools.** The session is kept for one second after the last operation and then released, so `m65.ls` in a terminal works right after browsing.

**Disk images**
- **Right-click a `.d64`, `.d71`, `.d81`, `.d80` or `.d82` → "m65: Open d81 disk image as folder"**, on the card (`m65:/GAMES/game.d81:/`) or on your computer (`d81:/home/you/game.d81`). Same experience in both places.
- **Read and write inside:** copy files in and out, rename, delete, create folders in D81s. Files copied in get a CBM name (`game.prg` becomes the PRG file `game`, `notes.seq` the SEQ file `notes`).
- **CBM file types** (PRG, SEQ, USR, DEL; `<` locked, `*` not closed) in Dolphin's Type column.
- **New disks:** an empty file named `x.d81` becomes an empty, formatted disk, so Dolphin's "Create New" works. `./install.sh --templates` adds "D64 floppy image…" … "D82 floppy image…" to "Create New" (delete the ones you don't need).
- **`__HEADER__`** in every image: the disk name, ID and DOS type as three lines of text. Edit and save it to rename the disk.
- **Short type names:** "C1581 floppy image" instead of "Commodore 1581 floppy disk image".

**BASIC programs and PETSCII text**
- **Right-click a BASIC program → "m65: Edit as BASIC text".** It opens in your text editor as a listing (`10 PRINT "HELLO"`, control codes as `{clr}`), and saving tokenizes it back, with the program's own dialect and load address: C64, C128, MEGA65, PET, C16/Plus/4. Inside disk images the entry shows only on BASIC programs; on the card on every `.prg`.
- **Right-click a SEQ file → "m65: Edit as PETSCII text"** or "… (upper case set)" for capitals and graphics. Saving an unchanged text gives back the same bytes.
- Text that can't be converted isn't saved, and the error says which line and why.

### Tested

- **On a MEGA65 R6** over Ethernet, in Dolphin and Kate:
  - browsing deep folders, opening files in Kate, copying in and out (with the overwrite dialog), deleting folders, drag and drop;
  - the progress bar following a large copy to the card;
  - D81 images on the card opened as folders, copied into and out of, file types shown;
  - local images opened from the right-click menu, empty files becoming disks;
  - `__HEADER__`, BASIC programs and PETSCII text (`m65:/PARTY.seq`) edited in Kate and saved back.
- **Timing:** listing a folder 45 ms (the same as `m65.ls`), stats within a burst 0 ms, the first data of a copy after 4 ms, the worker's VM starts in 1 ms.
- **Automated, on every build** (GitHub Actions, Linux amd64 and aarch64): the bridge's tests on FAT32 images, the native library from C through JNI, and about 50 end-to-end checks with `kioclient` on a card image and on local images. The release archives are installed as a normal user, checked the same way and uninstalled again.
- m65fs 0.4.0 passed its 308 offline tests and the full hardware round on the R6.

### Getting started

1. Download `m65kio-0.1.0-linux-amd64.tar.gz` (or `-linux-aarch64`), then:
   ```sh
   tar xzf m65kio-0.1.0-linux-amd64.tar.gz
   cd m65kio-0.1.0-linux-amd64
   ./install.sh               # or: ./install.sh --templates
   ```
   It installs into `~/.local`, no root needed. Java isn't needed either: the library is a self-contained native image.
2. **Log out and in again**, so KDE's background services find the worker too (it sets `QT_PLUGIN_PATH` in `~/.config/environment.d/m65kio.conf`). Before that, `QT_PLUGIN_PATH=~/.local/lib64/plugins dolphin m65:/` works at once.
3. Turn on the MEGA65's remote mode (DIP switch 2, or SHIFT+£ after every reset), and open `m65:/` in Dolphin.

Uninstall: `~/.local/share/m65kio/uninstall.sh`. A newer archive's `./install.sh` replaces this version.

### Known limits

- **KDE Plasma 6 on Linux**, amd64 or aarch64. The plugin is built on current Fedora; a distribution with older KDE Frameworks or Qt may need a [build from source](https://github.com/woepaul/m65kio#build-and-install-from-source).
- **One MEGA65 operation at a time.** The MEGA65's transfer helper serves one session, so Dolphin's operations on `m65:` queue up instead of running in parallel.
- **Dolphin sorts every folder**, so a disk image's own directory order isn't shown.
- Not shown in disk images: REL files, GEOS VLIR files, and the headers of D81 subfolders. GEOS files can be read, renamed and deleted, not overwritten.
- Kate adds a newline at the end of a file by default ("Add newline at end of file on save"); for PETSCII text that is one more CR.
