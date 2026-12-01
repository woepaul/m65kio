# Changelog

Changes to m65kio, newest first. A release turns "Unreleased" into "VERSION (date)"; the GitHub
release takes its notes from that section (`tools/release-notes.sh`), and the release job refuses
to run without one.

## Unreleased

- **Built against m65fs 0.5.0.**
- **Disk name and ID** are edited from the context menu now: right-click a disk image, "m65: Edit D81 disk name and ID": a dialog with the disk name, ID and DOS type, checked as you type (name up to 16 characters, ID and DOS type 2); OK renames the disk. `__HEADER__` is no longer listed inside images, so select-all and copy take only the files.
- **Copying from one disk image into another on the card is fast:** both images stay open instead of being swapped for every file (20 small files from a D64 into a D81: 48.6 s before, 1.2 s now).
- **Error messages start with a capital letter**, and a C128 CP/M disk says "Not a regular CBM DOS disk (CP/M, another format, or damaged) …" instead of a broken directory chain (both from m65fs 0.5.0).
- **Directory order in disk images:** Sort By → Created shows the files in the order of the disk's directory, as `DIR` lists them. CBM DOS has no times, so the "creation time" of a file in an image is its position (1, 2, …, shown as seconds after 1 Jan 1970). On the card the times stay real.
- **Reorder the entries of a disk image:** in an opened image, right-click the background (or a D81 subfolder), "m65: Reorder entries": a dialog with the entries in directory order; drag them to their place or move the selected ones with Ctrl+Up/Down, Ctrl+Home/End. OK writes the new order to the disk (files stay where they are) and Dolphin reloads the folder. Uses m65fs 0.5.0 (`__ENTRY_SEQUENCE__`).
- **Disk name and blocks free in Dolphin's tooltips** for disk images on this computer (a KFileMetaData extractor, 23 KB): "Title: my games | mg | 3d", "Description: 3160 blocks free". Also in the Information panel and Baloo's search. New build dependency: `kf6-kfilemetadata-devel`.
- **Inside an opened disk image** (on the card too) the Information panel (F11) with nothing selected shows "Disk: my games | mg | 3d" and "Blocks free: 3160" (the protocols' extra fields). Not for images in card folders: reading each while listing costs ~11 ms per image.
- **The MEGA65 shows what the worker does:** a line per operation in the transfer helper's log (`kio: listDir /GAMES`, `kio: copy /a.prg /x.d81:/a`; long lines shortened to the 80 columns, keeping the command), red with " failed" when it fails, as the m65 tools do. Not for `stat` (Dolphin sends dozens a second); an identical line is not repeated.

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
