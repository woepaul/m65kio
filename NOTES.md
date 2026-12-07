# Notes for m65kio: what is known already

Collected 2026-11-28 from the m65fs work (releases 0.1 to 0.3.0), so a new session doesn't have
to rediscover it. Paths are relative to `../m65fs`.

## Opening the card from Java

```java
Map<String, Object> env = Map.of(
    "target", "fe80::…%enp5s0",   // the MEGA65's address (see "Needed from m65fs")
    "quitOnClose", false,          // end with release: the helper keeps running, next open ~40 ms
    "readOnly", false);
try (var fs = (Mega65FileSystem) FileSystems.newFileSystem(URI.create("mega65://auto/"), env)) {
  Files.list(fs.getPath("/GAMES"))...
}
```

- One open = one session with the transfer helper on the MEGA65. Opening with a helper that is
  already running costs about 40 ms; without one, m65fs triggers the MEGA65 over Ethernet and
  uploads the helper (about 0.5 s, the screen switches to the transfer screen).
- `quitOnClose` defaults to `true` (the MEGA65 resets on close). The CLI uses `false`, so the
  helper stays for the next command; m65kio should too.
- Env options (README "Options"): `target`, `timeout` (3000 ms per request), `readAhead`,
  `readOnly`, `zone` (FAT stores local times), `shadowMemoryLimit` (write buffer before it
  spills to a temp file, 8 MiB), `force`, and since 0.3.0 `runningOnly` (only a running, free
  helper, never trigger; used by tab completion; `runningTimeout`, 150 ms).
- A second `newFileSystem` for the same URI while one is open throws
  `FileSystemAlreadyExistsException` (one registered file system per key).
- Image files: `Mega65FileSystem.openImage(path, env)`; same code, no network.

## The file system's behaviour (mirror it in KIO)

- FAT32, long names, **case-insensitive** lookups (`/GAMES/x.d81` = `/games/X.D81`); show
  names as stored. Max file size 4 GiB - 1.
- **Write on close:** a write channel collects everything on this computer (`Shadow`: memory,
  then a temp file) and writes it to the card **contiguously** when it is closed; files are
  never fragmented (some cores and the hypervisor can't use fragmented files). If there is no
  contiguous space, close fails (map to `ERR_DISK_FULL`) and an overwritten file keeps its old
  content. Known gap: an interrupted copy to a *new* file leaves a 0-byte file (the directory
  entry is created at open).
- Progress of the real transfer happens at close: `Mega65FileSystem.bytesWritten()` /
  `bytesRead()` count the bytes on the wire (the CLI's progress, `tools/CopyLine.java`, polls
  them from a thread every 250 ms; the time-left estimate uses a 10 s rate window).
- Attributes: `Files.readAttributes(p, Mega65FileAttributes.class)` (view `mega65`): size,
  times (FAT has no access time worth showing), `isContiguous()`, `shortName()`,
  `startSector()`; views `basic`, `dos`, `mega65`. Free space: `Mega65FileStore`
  (`getUsableSpace()`, `getTotalSpace()`); `Files.getFileStore(path)` or `fs.fileStore()`.
- `Files.move` within the card works for files and directories (updates `..`).
- `fs.showOnMega65(line, LineKind, replace)` prints a line on the MEGA65's transfer screen (the
  CLI shows each command line there, e.g. `cp -v a m65:/`); m65kio could show
  `dolphin: get /GAMES/x.d81`. `LineKind.COMMAND` for the command line.
- Working directory: the hypervisor keeps a working directory shared with BASIC (`m65.cd`,
  needs MEGA65 core development build 179+). KIO URLs are absolute; ignore it.

## The helper's ownership model (decides the session strategy)

The helper (`src/main/asm/helper/helper.a`, `HELPER_VERSION` 6) serves one session at a time,
identified by the client's **IPv6 address**:

- Hello is answered with the version, or with **busy** (`Mega65BusyException`, `status()`):
  - `1`: another session *of this computer* is running (e.g. an `m65.cp` in a terminal, or a
    second KIO worker);
  - `2`: a session of another computer is running;
  - `3`: the idle helper is reserved for another computer (its last user), until `m65.reset`
    there or RUN/STOP on the MEGA65.
- A session that has been **silent for 5 s (IDLE_SECS)** can be taken over by the same
  computer. A session ends with *release* (`quitOnClose` false) or *quit* (reset).
- The CLI exits on busy (no waiting). For KIO: never hold a session longer than an operation
  (or a few seconds idle), or every `m65.*` command gets "busy 1"; on busy 1, wait and retry
  briefly; on 2/3, show the exception's message (it is written for users).
- The transfer screen shows `reserved for <IPv6>` plus idle/busy, a green border when idle and
  red when busy, and RUN/STOP quits to BASIC only when idle.

## Timings (MEGA65 R6, wired, helper already running, 2026-11-28)

`m65.ls` (a whole process: start, session, lookup, list) on the user's card:
`/` 46 ms, `/c64` 72 ms, `/c64/d64` 83 ms, depth 4 103 ms, depth 5 with 93 entries 128 ms.
So about 46 ms base plus 20-25 ms per path level (each directory on the way is read); the
number of entries matters little. A whole-card `m65.ls -R` (1244 entries) took 1.0 s. Native
start of the m65 binary itself is a few ms. Inside one long-lived process the base drops
(no process start; directory cache within a session).

## Needed from m65fs (first steps)

1. **Done (2026-11-28, `remotesd.Mega65Finder`, released in m65fs 0.4.0).** Was: **Finding the MEGA65 as library API.** The CLI's logic is in `tools/M65fs.java`
   (`machine()`, `discoverAndRemember()`, `targetCache()`), which is not exported: `M65_TARGET`;
   else the address remembered in `$XDG_CACHE_HOME/m65fs/target` (`~/.cache/m65fs/target`),
   used if it is on a wired interface and answers a quick check
   (`RemoteSdSession.helperAnswers(target, 150 ms)` or `Etherload.answers(target, 300 ms)`);
   else `Mega65Locator.discover(3 s)` (waits for the beacon, sent once a second; prefers wired)
   and remember the result. Move this into the library (e.g. `transport`), keep the CLI using it,
   so m65kio and the CLI share the cache file.
2. Wait-and-retry on busy 1: done in m65kio itself (`CardSource.Machine`, up to 10 s).
3. **Done (m65fs "Unreleased"): streaming writes, `Mega65FileSystem.write(path, channel,
   size)`** (size -1: unknown), straight to the card as the data arrives; a failing source
   leaves the card unchanged.

## native-image lessons from m65fs

- `tools/build-native.sh`: `native-image -jar m65fs.jar -o m65 -march=compatibility`; about
  15 s; the CLI image is ~19.6 MB. Resources must be listed in reachability metadata; the build
  checks that the blobs are embedded. Platform-specific resources are assembled into one
  `install.zip` before the build (only what that platform needs).
- The GraalVM SDK (`org.graalvm.sdk:nativeimage`) is `provided`/optional in m65fs and
  `requires static`; code that touches it is behind a check of
  `System.getProperty("org.graalvm.nativeimage.imagecode")` and in a nested class, so the JVM
  never loads it. The bridge doesn't need the SDK: the entry is JNI (`JNI_CreateJavaVM` is
  exported by every `--shared` image), configured by reachability metadata, no `@CEntryPoint`.
- `@Platforms(...)` / `Platform.includedIn(...)` exist to keep platform code out of an image
  (not used in m65fs: a few KB weren't worth it).
- `-H:+AddAllCharsets` costs 5.8 MB: avoid; m65fs writes UTF-8.
- The running binary's path: `ProcessHandle.current().info().command()`; argv[0]:
  `ProcessProperties.getArgumentVectorProgramName()` (not on Windows).
- `--shared` with m65fs (2026-11-28): build on the **class path**, not the module path. With
  `--module-path`/`--add-modules`, native-image leaves out m65fs's NIO provider (registered by
  `provides` in its module-info), `installedProviders()` doesn't find `mega65`; on the class
  path `META-INF/services` works. 13 MB library with m65fs, 9 s build.
- JNI Invocation API into the `--shared` image works: C calls `JNI_CreateJavaVM`, `FindClass`,
  `GetStaticMethodID`, `CallStaticBooleanMethod` (`src/test/c/smoke.c`; `jni.h` from
  `$GRAALVM_HOME/include`). Metadata: `reflection` entry with `"jniAccessible": true` and the
  `methods`; a missing one gives `MissingJNIRegistrationError` (to list them:
  `--exact-reachability-metadata -XX:MissingRegistrationReportingMode=Warn`).
- Callbacks into C: JNI `native` methods (`Callbacks.java`) that the C side binds with
  `RegisterNatives` (after `FindClass`; the class and its methods `jniAccessible` in the
  metadata). In the image an empty callback costs 11 ns (HotSpot 5 ns); no extra options, no
  native-access warning on HotSpot.
- FFM tried first and dropped: downcalls to function pointers handed over by C work in the
  image (address-less `Linker.downcallHandle(descriptor)`, `foreign.downcalls` metadata,
  `--enable-native-access=ALL-UNNAMED`), but cost ~2.7 us per call (HotSpot 10 ns) and FFM
  support adds ~3 MB (13.7 -> 16 MB). `--initialize-at-build-time` for the class holding the
  handles fails (NPE in the builder: downcall handles can't go into the image heap).

## KIO side

- Worker = Qt plugin (`KIO::WorkerBase`, KF6) with JSON metadata (protocol `m65`,
  `maxInstancesPerHost: 1` to keep Dolphin's parallel workers from fighting over the helper).
- `kioclient ls m65:/`, `kioclient cat m65:/TYPEME` for testing without Dolphin; KIO workers
  run in `kioworker` processes started per request; logs with `QT_LOGGING_RULES` and
  `journalctl --user -f` (category `kf.kio.workers.m65`, e.g. "VM started ... in 1 ms").
- First worker (2026-11-28): `kioclient ls m65:/` on the 16 GB release image 80 ms in all
  (kioworker start, VM 1 ms, image open, listing), `cat` of an 800 KB D81 73 ms, byte-identical
  to `m65.cp`. With HotSpot (`M65KIO_LIB`) the VM starts in 29 ms.
- On the MEGA65 (R6, wired, helper running, 2026-11-28): `kioclient ls m65:/` 117 ms in all,
  of which the worker's `listDir` is 45 ms (as `m65.ls /`, 46 ms) and ~70 ms are kioclient and
  kioworker starting (per kioclient call; Dolphin keeps its worker). `cat` of MEGA65.ROM
  (128 KB) 245 ms (`m65.cp` 182 ms). Using the remembered address without
  `Mega65Finder.find`'s check saved nothing measurable. Per-operation times in the log:
  `QT_LOGGING_RULES=kf.kio.workers.m65.debug=true`, `journalctl --user`.
- Writing: KIO `put` pulls blocks with `dataReq()`/`readData()` (Java: `Callbacks.readData`,
  empty array = end, null = error or `wasKilled()`), and they go straight to the card (m65fs
  `write(path, channel, -1)`, streaming). Why: in a copy's data pump KIO shows only the *get*
  side's progress ("Progress info depends on get", `FileCopyJob`), the put worker's
  `processedSize` is not connected, and `put` gets no `size` metadata. The pump is
  flow-controlled (the get job is suspended until the put asks for the next block), so writing
  while the data arrives makes the bar follow the real transfer. Buffering first (m65fs write
  channels write on close) showed 100 % at once, then stood still. Finding the largest free run
  instead takes 29 s on the user's 28 GB card (`m65.df --contiguous`), so m65fs streams into
  the free run at the allocation hint, checked as it goes. KIO kills a cancelled job's worker
  with SIGTERM and gives it 5 s (`wasKilled()`); the write then fails and the card is unchanged.
  A get checks it after each block, a copy within the card too (`Callbacks.cancelled`). When the connection is gone, KIO calls `exit()` inside `data()`
  instead: `Jvm::releaseAtExit` closes the session.
  The source mtime arrives as metadata `modified` (ISO). Deleting a folder: KIO lists it and
  calls `del` per file, then per folder (one session each).
- A listing must start with a "." entry describing the folder itself (with `UDS_ACCESS`):
  without it, Dolphin refused drops into an empty folder opened directly (no item for the
  folder, so not writable); KIO then adds a bare "." of its own.
- Sessions kept between operations (2026-11-28): `Ops` keeps the open `Mega65FileSystem`
  (with its directory and FAT caches); after each operation the worker calls
  `setTimeoutSpecialCommand(1, "release")`, and KIO calls `special("release")` after a second
  without commands (also `closeConnection()` and the end of `dispatchLoop`). Measured in
  Dolphin on the MEGA65: `stat` 0 ms within a burst (was 17-72 ms, a new session and path walk
  each), first data of a put after 4 ms (was ~90 ms), 18 small files copied in 1.0 s; released
  1.0 s after the last operation, and `m65.ls` right after works (no "busy"). A read-only
  session is reopened writable for a write; errors that may mean a broken session (cannot
  connect/read, internal, cancelled) close it, plain answers ("does not exist") keep it.
- **Copies within m65: need the worker's own `copy`:** without it KIO copies m65: -> m65: with a
  get job and a put job at once, i.e. two m65: workers, and `maxInstancesPerHost: 1` never
  starts the second: the job hangs forever (found 2026-11-30 with a move out of an image:
  `rename` answers "unsupported", KIO falls back to copy + delete). The worker implements
  `copy` (card/image in any direction) and accepts `chmod` (KIO sends one after a copy; FAT and
  CBM images have no permissions). CI jobs have `timeout-minutes: 20`.
- Disk images on the card (2026-11-30): `Ops.resolve` splits `…x.d81:/inner` with m65fs's
  `ImagePath`, opens the image through a channel on the card session
  (`CbmFileSystemProvider.newFileSystem(channel, readOnly)`) and keeps it with the session; a
  changed image goes back to the card when the session is released (once per burst; a D81 is
  800 KB, about 1.8 s at 450 KiB/s). Card writes, and reads of the image file itself, close it
  first. Copies into an image get m65fs's `deriveName` (`game.prg` -> `game`); renames across
  the boundary are "unsupported" (KIO then copies); times inside images are ignored.
  `formatEmptyImages` is on, so Dolphin's empty new `x.d81` is a formatted image.
- **Dolphin opens a file as a folder only if it is local** (`DolphinView::openItemAsFolderUrl`:
  `browseThroughArchives && item.isFile() && url.isLocalFile()`; that setting, "Browse
  compressed files as folders", is off by default). For m65: files a click always means "open
  with an application", whatever the worker declares. So disk images open through a service
  menu, "m65: Open d81 disk image as folder" (one entry per format, made by CMake from `src/worker/m65kio-open-image.desktop.in`, so the label names the format): only for
  the D64/D71/D81/D80/D82 MIME types (shared-mime-info has `application/x-commodore-*-disk`;
  an empty `x.d81` gets the type by its name, checked with `kmimetypefinder6`), on m65: and
  local files (`X-KDE-Protocols=m65,file`). Its helper `m65kio-open-image` (libexec) starts
  `dolphin m65:/…/x.d81:/` or `dolphin d81:/home/…/x.d81` (protocol from the extension; KIO
  passes local files as paths or `file://` URLs). Only the preferred application of a type
  shows in the context menu's top section ("Open with X"); service menus go further down.
- Local disk images: the plugin also serves `d64:` … `d82:`, without `archiveMimetype` (the
  user wants a click to keep opening images in their application; with it, and Dolphin's
  setting on, a click opened a local image like a zip). An empty file with such a name is
  formatted as an empty image when it is opened (as `formatEmptyImages` on the card).
- Service menu Exec: the desktop entry spec allows only double quotes, `$` and `"` escaped
  (`desktop-file-validate`); user service menus must be executable.
- With a non-system prefix (`~/.local`) ECM installs plugins to `lib64/plugins`, not
  `lib64/qt6/plugins`; `QT_PLUGIN_PATH` must name it. kioclient spawns kioworker itself and
  passes its environment on (so `M65_IMAGE`, `QT_PLUGIN_PATH` work); Dolphin would need them
  in the session, or a system install.
- KIO texts for the "file" errors (`ERR_DOES_NOT_EXIST` etc.) take the URL; m65fs's own
  messages (busy, no MEGA65) go out as `ERR_WORKER_DEFINED`.
- CI: Ubuntu runners have no KF6 development packages; the worker job runs in `fedora:latest`
  (`kf6-kio-devel qt6-qtbase-devel extra-cmake-modules java-devel kde-cli-tools dosfstools
  mtools diffutils`), checked locally with podman.
- Previews/thumbnails would read every file over the network: off for `m65:/`.
- PETSCII: m65fs 0.3.0 has `tools/Petscii.java` (PETSCII to Unicode, both character sets,
  checked against the real machine). Card file names are FAT/ASCII, so KIO doesn't need it;
  inside D81 images (m65fs M11, planned) names are PETSCII.

## Disk images in m65fs (M11, done 2026-11-30, unreleased)

What m65fs offers now (`CHANGELOG.md` "Unreleased", design in `../m65fs/docs/cbm-disk-images.md`):

- Packages `io.github.paw.m65fs.cbm` (formats, `CbmVolume`, `Petscii`, `EmptyImage`) and
  `...cbm.nio` (exported): providers `d64:`, `d71:`, `d81:`, plus `d80:`, `d82:` (PET).
  `CbmFileSystemProvider.newFileSystem(SeekableByteChannel, env)` opens an image on any channel,
  e.g. `Files.newByteChannel(cardPath, READ, WRITE)` for an image on the card: sectors read on
  demand (a D81 directory in a few ms); a changed image is written back on close (by the card
  channel: write on close, contiguous). Images opened through a channel are read-only unless
  env `"readOnly": false`; local images opened by path are writable by default.
- Reading and writing: create, overwrite, delete, rename, file type (`cbm:fileType`), lock;
  D81 subdirectories (partitions; `Files.createDirectory`, size attribute `cbm:tracks`). Writes
  are byte-identical to VICE's `c1541`, crash-safe order per operation.
- Names: PETSCII shown in the lower/upper case set (env `"charset": "upper"` for the other);
  every name round-trips (`/` shown as `∕`, control codes as U+E000+byte). Lookups inside
  images are case-sensitive (unlike the card). A trailing `_s`/`_p`/`_u`/`_d` sets the type
  (SEQ, PRG, USR, DEL) and is a rule of `CbmFileSystem`, so it works through KIO too. Names
  starting with `__` are reserved for pseudo-files (ideas: disk header, BASIC/text views).
- Attributes: `basic` (times: all entries the image file's time), view `cbm`: type, locked,
  closed, blocks, start track/sector. File store in blocks x 254 bytes ("blocks free").
- Path syntax `IMAGE.d81:/PATH` (also d64, d71, d80, d82; the first such boundary): the rule
  is a regex in the tools (`M65fs.ImageWord`, `tools` not exported):
  `(?i)^(.*?\.d(?:64|71|81|80|82)):(.*)$`. Copies into an image directory get CBM names in the
  tools only (`cbmTarget`: `.prg`/`.seq`/... extension becomes the type, `_` -> `←`, at most 16
  characters, collisions `#2`).
- Card env `formatEmptyImages` (default off): a new empty `*.d64`/`*.d71`/`*.d81` closed on the
  card becomes an empty formatted image; meant for Dolphin's "new empty file" (m65kio should
  turn it on).
- Also new: GEOS sequential files readable, D80/D82, `m65.touch`, BASIC lister/tokenizer;
  breaking CLI change: card paths always start with `m65:` in every tool.

## Plans for disk images in m65kio (written before M11; still the plan)

m65fs M11 adds D64/D71/D81 images as a NIO provider over any `SeekableByteChannel`, also on a
file inside the card. Path syntax, decided 2026-11-28: an
explicit separator, **`x.d81:/FILE`** (`x.d81:/` for the image's directory; `x.d81:FILE`
accepted as the same), nesting like `m65:/c64/d81/game.d81:/INTRO`; `x.d81` alone is the image
file. The same form is used in KIO URLs: **`m65:/GAMES/x.d81:/INTRO`** (`:` is allowed in a URL
path; KIO passes it through).

For m65kio that means:

1. **Write the bridge against NIO `Path`s** (`Files.list`, `readAttributes`, channels), not
   m65fs-specific calls, so a path inside an image is served by the same code once M11 exists.
   Files as files (copy, delete, rename a `.d81`) work from day one anyway.
2. **URL split:** the bridge splits a URL at the same boundary as the command line (a `:`
   right after a name ending in `.d64`/`.d71`/`.d81`, any case) into "image file on the card"
   and "path inside it". Ideally that rule lives in m65fs (one implementation for CLI and KIO).
3. **Dolphin opens images as folders** only if a KIO worker declares itself for the file type,
   as for zip files (`archiveMimetype` in the worker metadata, plus Dolphin's "Open archives as
   folders"). D64/D71/D81 have no MIME type in shared-mime-info yet: m65kio would ship one
   (e.g. `application/x-d81`, by extension and size) and declare it.
4. **A separate `d81:` protocol** (or `d64:`), using the same M11 provider on local files,
   would let Dolphin browse local disk images on the PC like zip archives; likely as popular
   as the card itself.
5. Writes inside an image on the card: the M11 provider buffers its changes, m65fs writes the
   whole image (800 KB for a D81) back contiguously on close. Names inside images are PETSCII;
   M11 maps them to Unicode both ways, KIO sees Unicode.

## Disk image type names (2026-11-30)

shared-mime-info names the types "Commodore 1581 floppy disk image" (and calls D64 a 1571).
`src/worker/m65kio-mime.xml` (installed to `<datadir>/mime/packages`, CMake runs
`update-mime-database`) redefines the comments as "C1541 floppy image" … "C8250 floppy image".
A type's XML in the user's mime directory replaces the system's for Qt (comment and its
translations), so the system's translated names no longer show; globs and icons are merged.

## `__HEADER__` (2026-11-30)

m65fs's `CbmFileSystem` has `/__HEADER__` (disk name, ID, DOS type, one per line). `Ops.target`
leaves the name alone (no CBM name derived). Deleting it does nothing in m65fs (a disk always has
a header).
- **Not listed** (2026-12-01): listing it (env `"listHeader": true`) broke select-all + copy in
  Dolphin (the header came along) and it vanished from the view after a save until F5. Now
  m65kio opens images without `listHeader`; the header is still there by name. The context menu
  entry "m65: Edit D81 disk name and ID" (second action in `m65kio-open-image.desktop.in`) runs
  `m65kio-open-image --header URL`: the same URL mapping as "open as folder", plus
  `__HEADER__`, given to `m65kio-header` (`src/worker/header-dialog.cpp`, next to the script in
  libexec): a Qt Widgets dialog, three fields, reads and writes the header with
  `KIO::storedGet`/`storedPut`. Checks lengths as you type (name ≤ 16, ID and DOS type = 2, in
  code points: PETSCII glyphs can be outside the BMP); characters without a PETSCII equivalent
  only the worker knows, its error shows in the dialog, which stays open. 32 KB stripped; Qt
  Widgets/Gui are on every Plasma desktop, `qt6-qtbase-devel` has the headers, so no new
  dependency. `Ops.mime` gives the header `text/plain` (it is text, for `kioclient exec`).

## BASIC programs as text (2026-11-30)

`PROGRAM.__BASIC__` next to a program (unlisted; `Ops`, `BasicView`) is its listing (m65fs's
`BasicLister`, upper case set, as `m65.cat -b`); a put tokenizes it back (`BasicTokenizer`, the
program's dialect and load address), anywhere: card, images on the card, local images. Done in
m65kio, not as an NIO pseudo-file in m65fs, so it works on the FAT card too.
- **Only on BASIC programs:** listings pass a MIME type to the worker (new `mime` argument of
  `listEntry`/`statEntry`, `UDS_MIME_TYPE`): `application/x-cbm-basic` for PRGs in images whose
  load address is a usual BASIC start and whose lines list. Costs nothing extra there: the
  listing reads every sector for the sizes anyway. On the card it would cost a read per file, so
  `*.prg` gets `application/x-cbm-prg` by name (`m65kio-mime.xml`), and the menu entry
  `m65kio-edit-basic.desktop` takes both types.
- The entries run `m65kio-edit-as SUFFIX URL`, which opens `URL` + `SUFFIX` with `kioclient exec`
  (the default program for text/plain).
- **PETSCII text** the same way (`View.Text`, m65fs's `PetsciiText`, lossless: CR as line end,
  control codes as `{clr}`/`{$xx}`, a byte whose glyph another byte also has as `{$xx}`):
  `FILE.__TEXT__` (lower/upper case set) and `FILE.__TEXT_UPPER__` (upper case/graphics set),
  "m65: Edit as PETSCII text" and "… (upper case set)" (`m65kio-edit-text.desktop`), on SEQ files
  in images (`application/x-cbm-seq`, by type) and `*.seq` on the card (by name only, decided
  2026-11-30: a file is easily renamed).
- Errors meant for the user (syntax errors on save, "not a BASIC program") use the new error
  code `MESSAGE` (16), shown as they are (`ERR_WORKER_DEFINED`).

## Release archive (2026-11-30)

`tools/package.sh VERSION PLATFORM` makes `target/dist/m65kio-VERSION-PLATFORM.tar.gz`: the
plugin, `lib/m65kio/libm65fs.so`, the helpers, the `.desktop.in` templates, the MIME XML,
`install-templates.sh`, and `dist/install.sh` / `dist/uninstall.sh`. CI builds it per platform
(worker job, Fedora container), installs it as a normal user into a fresh home and runs
`tools/test-worker.sh` against it; a tag `v*` publishes the archives with `SHA256SUMS` as a
GitHub release.
- **Relocatable:** the plugin loads `m65kio/libm65fs.so` from its own directory (`dladdr`), no
  path compiled in (before: `M65KIO_LIB_PATH`, the CMake prefix). Qt doesn't scan
  subdirectories of `kf6/kio`, so the library there isn't taken for a plugin.
- **User install only** (the user's decision): `~/.local/lib64/plugins/kf6/kio`,
  `~/.local/libexec/m65kio` (helpers; the service menus get the path by `sed`),
  `~/.local/share` (menus, MIME), `~/.config/environment.d/m65kio.conf` (QT_PLUGIN_PATH plus
  Qt's own plugin directory from `qtpaths6`; written only if missing, removed only if it carries
  install.sh's marker). Every file is listed in `~/.local/share/m65kio/installed-files`, which
  `uninstall.sh` (copied there too) works from; install.sh first uninstalls an installed version.
- **Compatibility:** built in `fedora:latest`, so the plugin wants Qt/KF6 at least as new as
  Fedora's; libm65fs.so needs only glibc (built on Ubuntu's runner, `-march=compatibility`).

## Two disk images open at once (2026-12-01)

`CardLocator` kept one image open; copying between two images on the card (`Ops.copy` through
memory) closed and reopened them for every file: read the D64 (170 KB), read the D81 (800 KB),
on the next file write the D81 back (800 KB). Now up to `MAX_IMAGES` = 2 stay open (LRU), each
written back once per burst. Measured on the R6 over the LAN, 20 files of 2 KB from a D64 into a
D81 subfolder with one `kioclient copy`: 48.6 s before, 1.2 s after. Card writes still close
all images (a write could rename or delete an image file); a read of an image file closes that
one. So copying out of an image onto the card still reopens it per file (a read of the image,
no write-back); not measured. Local images don't need this: `d64:` and `d81:` are different
workers, each with its own image.

## Directory order as creation time (2026-12-01)

Dolphin always sorts (`KFileItemModel`), there is no "as listed". Inside disk images the worker
sets `UDS_CREATION_TIME` to the entry's position in its directory (1, 2, …; m65fs lists in
directory order; `Ops.position` for a stat), so Sort By → Created is the `DIR` order. Decided
(user, 2026-12-01): images only, on the card FAT has real creation times; plain small numbers
(shown as 1970), which a later reorder dialog can rewrite. Modified stays real (KIO copies it).
New `created` argument of `listEntry`/`statEntry` (Sink, Callbacks, JNI signature `JJJZ`,
reachability metadata, smoke.c), negative for none.
- **Reordering** (2026-12-01): m65fs's `__ENTRY_SEQUENCE__` in every directory of an image
  (not listed; `CbmFileSystem.SequenceNode`, a `PseudoNode` like the header): the names one per
  line; writing a permutation calls `CbmVolume.reorder`, which refills the directory's slots
  (bytes 2-31 moved, chain/BAM/files untouched; scratched slots kept after the entries for
  unscratch tools; duplicate names matched in order). `Ops.isPseudo` passes both pseudo-files
  through (no CBM name derived, `text/plain`).
- **The dialog** `m65kio-reorder FOLDER-URL` (`src/worker/reorder-dialog.cpp`, 44 KB stripped): a
  `QListWidget` in `InternalMove` mode, `ExtendedSelection`; Ctrl+Up/Down move the selection a
  row (as a block, gaps kept), Ctrl+Home/End gather it at the top/bottom (window shortcuts, so
  they work while the list has the focus); buttons for the same. OK: `KIO::storedPut` of the
  names, then `KDirNotify::emitFilesAdded(folder)` so Dolphin reloads it like F5 (user,
  2026-12-01). Errors (a name changed meanwhile) show in the dialog.
- **Menu entry** "m65: Reorder entries" (`m65kio-reorder.desktop`) only on folders in images
  (their top level too, i.e. the background of an image view), on the card and local: the
  worker gives those folders (and the listing's ".") the MIME type `inode/x-cbm-directory`, a
  `sub-class-of` `inode/directory` (`m65kio-mime.xml`), and the menu asks for it. The m65:
  protocol also has the card's folders, which a service menu can't tell apart otherwise. (First
  try, on the image file, was wrong: the user wants it inside the image view.)
- **Refresh:** the dialog gets the folder URL as Dolphin has it (`%u`) and announces exactly that.
  Deriving it from `…x.d81:/__ENTRY_SEQUENCE__` (RemoveFilename + StripTrailingSlash →
  `m65:/GAMES/x.d81:`) refreshed the folder holding the image instead.
- **Refresh, the real cause** (found with a small `KCoreDirLister` program, as Dolphin lists):
  the lister did re-list after `emitFilesAdded`, but Dolphin's worker still had the local image
  open and listed its old copy (same entry mtimes, so no `refreshItems`). `LocalImages` now
  reopens an image whose file time or size changed since it opened it. On the card the dialog's
  worker wrote the image back only at release (a second later), with the MEGA65 session still
  held: `Ops.put` of a pseudo-file now releases right away, before the dialog announces.
- **Duplicate names** (e.g. two `────────────────` separator entries in demo directories): KIO
  addresses entries by name, so Dolphin shows only one of them; the dialog shows both, which is
  why the orders seemed to differ.
- **Missing menu entry, the real cause** (Dolphin source, `dolphincontextmenu.cpp`
  `baseFileItem()`): for a background right-click Dolphin uses the lister's root item only if
  `rootItem.url() == view url`, strictly. The lister keeps folder URLs without a trailing slash,
  Dolphin's view URL is kept as opened; with a slash Dolphin makes a bare `KFileItem(url)`, typed
  by guess (`inode/directory` for a trailing slash, the disk image type for `…x.d64`,
  `octet-stream` for `…x.d81:`). Workarounds: local images get the entry by `inode/directory`
  (`m65kio-reorder-local.desktop`, protocols d64 … d82, where every folder is in an image);
  the card keeps `inode/x-cbm-directory` (`m65kio-reorder.desktop`, m65 only) and "Open disk image
  as folder" opens `m65:/x.d81:` without the slash. Left: `m65:/x.d81:/` (typed, or Up from a
  D81 subfolder on the card) has no entry. Checked with a `KFileItemActions` test program that
  builds the item as Dolphin does.

## Disk name and blocks free in tooltips (2026-12-01)

Dolphin's tooltips and Information panel (baloo-widgets `FileMetaDataProvider`) show two kinds
of extra data: KFileMetaData extractor output, for **local** files only
(`filemetadataprovider.cpp`, `url.isLocalFile()`), and a protocol's **extra fields**
(`KProtocolInfo::extraFields`, `UDS_EXTRA + i`) for any file. So:
- **Local images:** `kfilemetadata_m65kio_cbmdisk` (`src/worker/cbm-extractor.cpp`), C++, reads
  header and BAM by the m65fs layouts (format by size, error block allowed; D64 counts tracks
  1-35 as a stock drive; free counts without the directory track, D71 also without 53). Name via
  a 256-entry table generated from m65fs's `Petscii.toName` (lower/upper case set). Checked
  against `CbmVolume.blocksFree()` on all five formats and real disks: equal.
- Extractor properties are a fixed enum, no own labels: Title = `name | id | type`, blocks free
  in **Description**, because KDE's defaults (`~/.config/baloofileinformationrc` `[Show]`)
  hide Comment.
- Installed to `<plugins>/kf6/kfilemetadata` (found through QT_PLUGIN_PATH like the worker).
  Build dependency `kf6-kfilemetadata-devel` (user OK'd, 2026-12-01); 23 KB stripped.
- **Extra fields:** `m65.json` declares `ExtraNames` "Disk", "Blocks free" (QString) for m65 and
  d64 … d82, passed as a new `String[] extras` argument of `listEntry`/`statEntry` (JNI
  `[Ljava/lang/String;`) to `UDS_EXTRA + i`. Generic: more fields later (user, 2026-12-01).
- **Only for an image's top folder** (`Ops.extras`: its `__HEADER__` and file store, the image is
  open already). Dolphin's tooltips and F11 panel take an item's data from the listing
  (`informationpanel.cpp`: the hovered/selected item as is); only with nothing selected does the
  panel stat the folder shown (`KIO::stat`), so inside an image F11 shows the disk. Disk info for
  the images in card listings was built and dropped: first listing ~11 ms per image (below), a
  scalability problem for big folders (user, 2026-12-01); a per-worker cache would only help
  re-listings.
- **Cost on the card, measured** (R6 over the LAN, `kioclient ls`, three runs each, same values):
  `c64/d64/paw` with 68 D64s 0.13 s without the disk info, 0.90 s with; `c64/d81` with 21 D81s
  0.12 s / 0.35 s. About 11 ms per image whatever the format (round trips: open the card file,
  read 1-3 sectors), against 0.09 s for `m65.ls` of the 68.

## Lines on the transfer helper's screen (2026-12-01)

The m65 tools show their command line in the helper's log (`Mega65FileSystem.showOnMega65`,
`Request.Text`: 80 columns, a long line keeps `keep` leading characters and shows its end).
The worker does the same: `Locator.show(command, args)` after the operation's `resolve` (so the
session has the right mode), `CardLocator` sends `kio: COMMAND ARGS` (COMMAND kind, keep = up
to the arguments). Left out: `stat` (Dolphin stats every path element on each folder change and
drag event, dozens a second: log spam and a round trip each). An identical line is not repeated
(Dolphin re-lists). `Bridge.run` marks the current operation's line red + " failed" on an error
(`beginOperation`/`showFailed`: not a failing stat's predecessor, not a cancel). Checked by the
user on the R6.

## Menu entries: outside and inside an image (2026-12-01)

The user's rule: on the image file only "m65: Open … disk image as folder"
(`m65kio-open-image.desktop.in`); everything about the disk inside the opened image:
`m65kio-image-folder.desktop` (m65, `inode/x-cbm-directory`) and
`m65kio-image-folder-local.desktop` (d64 … d82, `inode/directory`, see the trailing-slash
finding), each with "m65: Reorder entries" and "m65: Edit disk name and ID" (renamed from
`m65kio-reorder*.desktop`; `install.sh` removes the old ones through the previous manifest, a
CMake install leaves them: delete by hand). Menus can't tell the top folder from a D81
subfolder, so `m65kio-header FOLDER-URL` looks for `__HEADER__` upwards (stops at `…x.d81:` on
the card, or where the worker refuses above a local image). `m65kio-open-image --header` is gone.
Both dialogs print what they would edit with `M65KIO_DRY_RUN` (tests).

