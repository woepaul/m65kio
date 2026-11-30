# m65kio: the MEGA65's SD card in Dolphin (planned)

A KIO worker for `m65:/` URLs, so that KDE's Dolphin (and every KDE program, and through
kio-fuse every other program) shows the MEGA65's SD card like a local folder. The file system
logic stays in m65fs (`~/Labs/mega65/m65fs`, Java NIO provider); a native-image shared library
makes it callable from the C++ worker.

Status (2026-11-28): spike done; the worker reads (`stat`, `listDir`, `get`; on images and the
real MEGA65, browsed in Dolphin by the user) and writes (`put` streamed to the card, so Dolphin's progress is real, `mkdir`, `del`, `rename`,
`setModificationTime`; tested on images and by the user in Dolphin on the MEGA65). Read
`NOTES.md` first: m65fs API, the helper's ownership model, timings, native-image lessons and
this machine's KF6 setup. The worker finds the MEGA65 like the m65 tools
(`Mega65Finder` in m65fs; m65kio builds against the m65fs 0.4.0 release). Sessions are kept for a second between
operations (KIO timeout special command). Inside disk images on the card
(`m65:/GAMES/x.d81:/`): read, write, copy, move, folders in D81s, opened with the right-click
"m65: Open dNN disk image as folder" (2026-11-30, tried by the user in Dolphin on the MEGA65); the
same entry opens local disk images (`d64:` … `d82:`). Since then (2026-11-30): `__HEADER__`,
BASIC programs and PETSCII text as editable text, the release archive with install.sh, m65fs
0.4.0 released and used. Next steps: GitHub Actions on Node 24 (below), a first m65kio release.

## To do: GitHub Actions on Node 24 (noted 2026-11-30)

Every workflow run warns that `actions/checkout@v4`, `actions/upload-artifact@v4` and
`actions/download-artifact@v4` run on Node.js 20, which is deprecated. Move all actions, in m65kio
and in m65fs (`ci.yml`, `native.yml`, `release.yml`), to the releases that run on Node 24 (check
each action's `action.yml`, `runs.using: node24`). Checked 2026-11-30: `actions/checkout`
v7.0.1, `actions/upload-artifact` v7.0.2, `actions/download-artifact` v8.0.2, `actions/setup-java`
v6.3.0 and `graalvm/setup-graalvm` v1.6.10 run on Node 24 (`@v1` already gets it); still to check:
`ilammy/msvc-dev-cmd@v1` (m65fs, Windows). Read the major versions' release notes for breaking
changes (artifact names, merge behaviour) before switching.

## Architecture

```
Dolphin ── KIO ── kioworker process
                    └─ m65kio worker plugin (C++, KF6 KIO::WorkerBase, thin shim)
                          │  JNI Invocation API: start the VM, call one static method
                          ▼
                    libm65fs.so (native-image --shared)   or   libjvm.so + m65fs.jar (HotSpot, for debugging)
                          │  m65Call(op, args, callbacks)
                          ▼
                    m65fs: Mega65FileSystem (NIO), RemoteSdSession, helper on the MEGA65
                          │  callbacks into the worker: JNI native methods (RegisterNatives)
                          ▼
                    shim functions: data(), listEntry(), statEntry(), dataReq(), error(), finished()
```

- **Entry: JNI.** The C++ shim starts the VM with `JNI_CreateJavaVM` and calls one static
  Java method (`m65Call`). A `--shared` native image exports the JNI Invocation API itself;
  the classes and methods reachable from C are listed in the bridge's
  `META-INF/native-image/io.github.paw/m65kio-bridge/reachability-metadata.json`
  (`"jniAccessible": true`). No `@CEntryPoint`, no GraalVM SDK dependency. The same C++ works
  with a normal HotSpot JVM (`libjvm.so`, plus `-Djava.class.path=…`), so the Java side can be
  developed and debugged in the IDE (both checked 2026-11-28 with `src/test/c/smoke.c`).
- **Callbacks: JNI too, no FFM.** The Java callbacks (`data`, `listEntry`, `statEntry`,
  `dataReq`, `error`, `finished`, `processedSize`, …) are `native` methods of `Callbacks`; the
  shim binds its functions wrapping `WorkerBase` to them with `RegisterNatives` after
  `JNI_CreateJavaVM`, and every call passes the `WorkerBase*` back as a `long`. Strings arrive
  as `jstring` (`GetStringChars`, UTF-16, straight into a `QString`), data as `jbyteArray`.
  No KIO logic in C++. (FFM downcalls were tried first: 2.7 us per call in the image, +3 MB,
  extra metadata; JNI natives: 11 ns, nothing extra.)
- KIO workers are single threaded: the thread that calls `m65Call` is attached to the VM, the
  callbacks run on the same thread.

- **One library, one plugin, all protocols:** `m65:` (images on the card are folders inside it)
  and `d64:` … `d82:` for local disk images share the same `libm65fs.so` and plugin; a kioworker
  process serves one protocol and tells the bridge at start (`Bridge.setProtocol`). Images are
  opened with the menu entry "m65: Open dNN disk image as folder" (`NOTES.md`).

## Operations

| KIO | m65fs |
|---|---|
| `stat` | attributes of a path |
| `listDir` | `Files.list` plus attributes, one `UDSEntry` per entry |
| `get` | read channel, handed to KIO in chunks (`data()`) |
| `put` | write channel (write-on-close: collected, written contiguously on close) |
| `mkdir`, `del`, `rename` | `createDirectory`, `delete`, `move` |
| errors | `NoSuchFileException` → `ERR_DOES_NOT_EXIST`, no contiguous space → `ERR_DISK_FULL`, `Mega65BusyException` → a readable message, … |

## Points to get right

1. **Session per burst of operations**, closed after 1 s without commands (done), not one for
   the worker's lifetime: an open session locks the helper, and every `m65.*` command in a
   terminal would get "busy" while Dolphin shows the card. m65fs reuses the running helper, so
   a new session costs about 40 ms.
2. **Several workers:** Dolphin starts workers in parallel (listing, copying, previews), i.e.
   several sessions from the same computer, which the helper answers with "busy 1".
   `maxInstancesPerHost: 1` in the protocol metadata; in the bridge, wait and retry briefly on
   "busy, same computer" (the CLI exits instead); previews off for `m65:/` (no thumbnails
   reading every file over the network).
3. **Progress when writing:** KIO counts the bytes handed to the worker; m65fs transfers on
   close. The bridge reports progress itself from the block counters
   (`Mega65FileSystem.bytesWritten()`, as `m65.cp -v` does), or the bar stands at 100 % while
   the real transfer runs.
4. **URLs:** `m65:/GAMES/...` without a host, using the remembered address (as the CLI; that
   logic has to move from m65fs's CLI into its library first, see `NOTES.md`); optional host
   for a specific MEGA65 later.
5. **Interrupted jobs:** cancelling a copy in Dolphin = closing without commit; m65fs keeps
   the old content of an overwritten file (new files: currently left empty, see m65fs notes).

## Spike first (the risky parts)

With GraalVM for JDK 25 (the one m65fs's `tools/build-native.sh` uses, already in
`~/.cache/m65fs/graalvm-community-openjdk-25.0.2+10.1`), Linux x86-64 and aarch64:

1. ~~JNI Invocation API in a `native-image --shared` library: `JNI_CreateJavaVM`, find a class,
   call a static method; what the JNI configuration needs.~~ Works (2026-11-28, the smoke test
   in `tools/build-native.sh`): one `reflection` entry with `jniAccessible` and `methods`.
2. ~~Callbacks from Java into the worker.~~ Works (2026-11-28) with JNI: `native` methods bound
   by the C side with `RegisterNatives`, listed `jniAccessible` in the metadata. (FFM downcalls
   through a table of function pointers worked too, but cost 2.7 us per call and 3 MB; dropped.)
3. ~~Both in the same process; size of the library, start time, isolate handling.~~ Measured
   (`src/test/c/smoke.c`, x86-64): `JNI_CreateJavaVM` 1 ms (HotSpot 26 ms); first call with
   callbacks 0.1 ms (HotSpot 1 ms); an empty callback 11 ns (HotSpot 5 ns); library 13.7 MB.
   No isolate handling needed: `JNI_CreateJavaVM` creates the isolate.
4. A tiny C test program first, then the C++ worker with CMake and KF6.

## Next: PETSCII text and BASIC programs readable in KDE programs (noted 2026-11-30)

BASIC: done 2026-11-30, the right-click "m65: Edit as BASIC text" (`NOTES.md`). PETSCII text
(SEQ files) still to do.

Ways to open PETSCII text files and BASIC programs (on the card and inside disk images) as
readable text, e.g. in Kate, like `m65.cat -p`/`-P` and `m65.cat -b` do. m65fs has the pieces:
`cbm.Petscii` (both character sets), `cbm.BasicLister` (BASIC 2, 7, 65, 4, 3.5; petcat's
`{clr}` names) and `cbm.BasicTokenizer` (the reverse, so writing back is possible). Design idea
in `../m65fs/docs/cbm-disk-images.md` §3.5a: views of a file as pseudo-files named with `__`
(`__BASIC__`, `__TEXT_LOWER__`, `__TEXT_UPPER__`; `_` can't collide with CBM names), opened like
a folder. To decide: how Dolphin offers it (pseudo-folder, "Open as …" service menu, a URL
suffix), which character set by default, and whether writing back (tokenizing) comes in the
first step.

## Deliverables, in order

1. **Spike** (above): JNI entry and JNI callbacks in a `native-image --shared` library (done).
2. **`m65:` worker:** the MEGA65's SD card (stat, list, get, put, mkdir, del, rename), with the
   session strategy and progress above. Needs the m65fs library API for finding the MEGA65
   (`NOTES.md`, "Needed from m65fs").
3. **Into disk images on the card:** `m65:/GAMES/x.d81:/INTRO`, once m65fs has M11
   (D64/D71/D81 provider, `../m65fs/PLAN.md` §2.7). The bridge is written against NIO `Path`s
   from the start, so this is mostly the URL split plus Dolphin's "open as folder"
   (`NOTES.md`, "Related plans"). Done 2026-11-30, opened with the right-click "m65: Open dNN
   disk image as folder".
4. **`d64:` … `d82:` protocols for local disk images:** done 2026-11-30, opened with the menu
   entry "m65: Open dNN disk image as folder" (no `archiveMimetype`: a click keeps opening images
   in their application); an empty local file becomes an empty image.

## Licence

m65fs is GPL-3.0; KIO is LGPL. The worker can be GPL-3.0.
