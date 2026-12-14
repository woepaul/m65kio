# m65kio

A KIO worker for `m65:/` URLs: the MEGA65's SD card in Dolphin (and every KDE program, and via
kio-fuse every other program). The file system logic is **m65fs** (`../m65fs`, Java NIO
provider, same author); this project is the bridge. Plan: `PLAN.md`. Facts already worked out
(m65fs API, sessions, timings, native-image lessons, this machine's KF6
setup): **`NOTES.md`, read it before designing anything.**

## Working with the user

- Commit and push only when the user asks ("commit", "commit and push"). Develop on `main`.
  Repo: github.com/woepaul/m65kio (public, like m65fs at github.com/woepaul/m65fs; `gh` is
  logged in as woepaul).
- Answers short and concrete; a recommendation rather than a list of options. Measure before
  optimising (the user likes numbers: "time it").
- The user cares about size: no bloat in native images (a 5.8 MB charset table was rejected;
  resources go into the image zipped). Linux only here (KDE); no Windows concerns.
- Hardware: the user's MEGA65 (R6 board) is on their desk, on the LAN. **Ask before using it**
  and wait for "MEGA65 is on"; the user may be copying files to it. Never `m65.reset` or write
  to the card during the user's work without asking. Remote mode (DIP switch 2 on, then
  SHIFT+£) is lost on every reset/power cycle, the DIP switch alone doesn't bring it back; if
  `m65.discover` finds nothing, ask the user to enable it.
- Messages and file text in English. Licence GPL-3.0 (like m65fs).

## Environment (checked 2026-11-28)

- Fedora 45, KDE Plasma 6.8.3, x86-64. KF6 6.32 with headers: `kf6-kio-devel`,
  `extra-cmake-modules`, `qt6-qtbase-devel` (Qt 6.11); CMake package `KF6KIO`
  (`/usr/lib64/cmake/KF6KIO`). Worker plugins live in `/usr/lib64/qt6/plugins/kf6/kio/`.
  `kio-fuse` and `kioclient` are installed. cmake, gcc/g++, clang available.
- Java: the system `java` is 27; m65fs needs 25+. GraalVM Community for JDK 25 (25.0.2) is in
  `~/.cache/m65fs/graalvm-community-openjdk-25.0.2+10.1` (downloaded by m65fs's
  `tools/build-native.sh`, which shows how to fetch and checksum it).
- The m65 command line tools are installed in `~/.local/bin` (`m65.ls`, `m65.cp`, …, bash
  completion; since 2026-11-30 an m65fs snapshot with disk images: card paths always start
  with `m65:`, `m65.ls m65:/x.d81:/`). The skill `../m65fs/.claude/skills/m65fs/SKILL.md` documents
  them; use them to set up and check card state while testing the worker.

## Using m65fs from here

- The bridge (`pom.xml`, module `io.github.paw.m65kio`) depends on `io.github.paw:m65fs:${m65fs.version}`,
  default the release in `pom.xml`. `tools/fetch-m65fs.sh` installs that release jar into `~/.m2`
  (SHA-256 pinned in `tools/m65fs.sha256`; add a line per new release). Against the local
  checkout: `cd ../m65fs && ./mvnw -q -DskipTests install` (the source pom stays at
  `0.1.0-SNAPSHOT`), then `-Dm65fs.version=0.1.0-SNAPSHOT` for Maven, `M65FS_VERSION=0.1.0-SNAPSHOT`
  for the scripts. CI (`.github/workflows/build.yml`) uses the release, or a given `m65fs-ref`.
- `tools/build-native.sh`: `target/native/libm65fs.so` (+ headers) and the C smoke test
  (`src/test/c/smoke.c`, the bridge's operations on a small FAT32 image, against the native
  library and HotSpot); about 10 s, 18 MB.
- The worker: `cmake -B build -DCMAKE_INSTALL_PREFIX=$HOME/.local && cmake --build build &&
  cmake --install build` (plugin in `~/.local/lib64/plugins/kf6/kio`, library in
  `~/.local/lib64/plugins/kf6/kio/m65kio`, next to the plugin, which finds it there), then `tools/test-worker.sh` (kioclient on an image). By hand:
  `QT_PLUGIN_PATH=~/.local/lib64/plugins M65_IMAGE=card.img kioclient ls m65:/`. Without
  `M65_IMAGE` the worker talks to the MEGA65 (ask first, see above). HotSpot instead of the
  native library (debugging): `M65KIO_LIB=$GRAALVM/lib/server/libjvm.so
  M65KIO_CLASSPATH=target/m65kio-bridge-*.jar:target/lib/m65fs-*.jar`.
- m65fs is a JPMS module `io.github.paw.m65fs`; `tools` is **not** exported. Its native-image
  metadata (`META-INF/native-image/io.github.paw/m65fs/reachability-metadata.json`, the MEGA65
  blobs as resources) is inside the jar and is picked up automatically by native-image.
- `INSTALL.md` (in the release archive) shows every file `dist/install.sh` puts down, as a tree,
  with what update and uninstall do. Any change to `dist/install.sh`, `dist/uninstall.sh`,
  `tools/install-templates.sh` or the archive's contents updates it in the same commit. CI
  (`tools/check-install-doc.sh`, after installing the archive) fails when an installed file's
  name is missing from it; it doesn't notice stale entries or wrong descriptions.
- Changes needed in m65fs go there (its own conventions: CHANGELOG "Unreleased" entry, tests,
  README); the first one is in `NOTES.md` ("Needed from m65fs").

## Testing without hardware

- `Mega65FileSystem.openImage(Path, env)` opens an SD card image file with the same code paths
  (m65fs's tests build small images with `src/test/.../fat32/FatImages.java`). The tools take
  `M65_IMAGE=card.img`. `../mega65_release_sd_master_16gb.img` is a real 16 GB card image
  (use a copy, or open it read-only).
