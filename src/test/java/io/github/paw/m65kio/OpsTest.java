package io.github.paw.m65kio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The operations on a FAT32 image made by mkfs.fat (skipped without it), filled through m65fs; a new image per test. */
class OpsTest {

  @TempDir
  Path tmp;

  static Path image;
  static byte[] big;

  @BeforeEach
  void createImage() throws Exception {
    image = tmp.resolve("card.img");
    Process p;
    try {
      p = new ProcessBuilder("mkfs.fat", "-F", "32", "-s", "1", "-n", "M65KIO", "-C",
          image.toString(), "40960").redirectErrorStream(true).start();
    } catch (IOException e) {
      assumeTrue(false, "mkfs.fat not installed");
      return;
    }
    p.getInputStream().readAllBytes();
    assumeTrue(p.waitFor() == 0, "mkfs.fat failed");

    big = new byte[3 * Ops.BLOCK + 123];
    new Random(65).nextBytes(big);
    try (Mega65FileSystem fs = Mega65FileSystem.openImage(image, Map.of())) {
      Files.createDirectory(fs.getPath("/GAMES"));
      Files.write(fs.getPath("/GAMES/Big File.prg"), big);
      Files.writeString(fs.getPath("/TYPEME"), "HELLO MEGA65\r");
    }
  }

  final List<Boolean> opened = new ArrayList<>();  // one entry per session opened: writable?
  Ops ops = new Ops(write -> {
    opened.add(write);
    return Mega65FileSystem.openImage(image, Map.of("readOnly", !write));
  });

  private Ops ops() {
    return ops;
  }

  private String read(String path) throws IOException {
    ops.release();
    try (var fs = Mega65FileSystem.openImage(image, Map.of("readOnly", true))) {
      return Files.readString(fs.getPath(path));
    }
  }

  private boolean exists(String path) throws IOException {
    ops.release();
    try (var fs = Mega65FileSystem.openImage(image, Map.of("readOnly", true))) {
      return Files.exists(fs.getPath(path));
    }
  }

  record Entry(String name, long size, long mtime, boolean isDir) {}

  static final class Recorder implements Sink {
    final List<Entry> listed = new ArrayList<>();
    final List<Entry> stated = new ArrayList<>();
    final ByteArrayOutputStream data = new ByteArrayOutputStream();
    long totalSize = -1;
    int blocks;
    final java.util.ArrayDeque<byte[]> toSend = new java.util.ArrayDeque<>();
    boolean cancelAtEnd;

    Recorder send(String... blocks) {
      for (var b : blocks) {
        toSend.add(b.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      }
      return this;
    }

    @Override
    public byte[] readData() {
      var b = toSend.poll();
      return b != null ? b : cancelAtEnd ? null : new byte[0];
    }

    @Override
    public void listEntry(String name, long size, long mtime, boolean isDir) {
      listed.add(new Entry(name, size, mtime, isDir));
    }

    @Override
    public void statEntry(String name, long size, long mtime, boolean isDir) {
      stated.add(new Entry(name, size, mtime, isDir));
    }

    @Override
    public void totalSize(long size) {
      totalSize = size;
    }

    @Override
    public void data(byte[] buf, int len) {
      data.write(buf, 0, len);
      blocks++;
    }
  }

  @Test
  void listRoot() throws IOException {
    Recorder r = new Recorder();
    ops().listDir("/", r);
    assertEquals(List.of(".", "GAMES", "TYPEME"), r.listed.stream().map(Entry::name).sorted().toList());
    assertTrue(r.listed.getFirst().isDir());
    Entry games = r.listed.stream().filter(e -> e.name().equals("GAMES")).findFirst().orElseThrow();
    assertTrue(games.isDir());
    assertTrue(games.mtime() > 1_700_000_000L, "mtime in seconds: " + games.mtime());
  }

  @Test
  void listIsCaseInsensitive() throws IOException {
    Recorder r = new Recorder();
    ops().listDir("/games", r);
    assertEquals(new Entry("Big File.prg", big.length, r.listed.get(1).mtime(), false), r.listed.get(1));
    assertEquals(2, r.listed.size());
  }

  @Test
  void statRootAndFile() throws IOException {
    Recorder r = new Recorder();
    ops().stat("", r);
    ops().stat("/GAMES/Big File.prg", r);
    assertEquals(".", r.stated.get(0).name());
    assertTrue(r.stated.get(0).isDir());
    assertEquals("Big File.prg", r.stated.get(1).name());
    assertEquals(big.length, r.stated.get(1).size());
  }

  @Test
  void getSendsBlocks() throws IOException {
    Recorder r = new Recorder();
    ops().get("/GAMES/Big File.prg", r);
    assertEquals(big.length, r.totalSize);
    assertEquals(4, r.blocks);
    assertArrayEquals(big, r.data.toByteArray());
  }

  @Test
  void errors() {
    Recorder r = new Recorder();
    var missing = assertThrows(NoSuchFileException.class, () -> ops().stat("/NOPE", r));
    assertEquals(Bridge.DOES_NOT_EXIST, Bridge.code(missing));
    var dir = assertThrows(Ops.IsDirectoryException.class, () -> ops().get("/GAMES", r));
    assertEquals(Bridge.IS_DIRECTORY, Bridge.code(dir));
    var file = assertThrows(NotDirectoryException.class, () -> ops().listDir("/TYPEME", r));
    assertEquals(Bridge.IS_FILE, Bridge.code(file));
    assertThrows(NoSuchFileException.class, () -> ops().listDir("/NOPE", r));
  }

  @Test
  void putNewFile() throws IOException {
    var r = new Recorder().send("HELLO ", "MEGA65");
    ops().put("/GAMES/NEW.TXT", false, 1_700_000_000L, r);
    assertEquals("HELLO MEGA65", read("/GAMES/NEW.TXT"));
    var st = new Recorder();
    ops().stat("/GAMES/NEW.TXT", st);
    assertEquals(1_700_000_000L, st.stated.getFirst().mtime(), 2);  // FAT: 2 s resolution
  }

  @Test
  void putOverwrite() throws IOException {
    ops().put("/OVER.TXT", false, -1, new Recorder().send("one"));
    var refused = assertThrows(Ops.AlreadyExistsException.class,
        () -> ops().put("/over.txt", false, -1, new Recorder().send("two")));
    assertEquals(Bridge.FILE_ALREADY_EXISTS, Bridge.code(refused));
    ops().put("/over.txt", true, -1, new Recorder().send("two"));
    assertEquals("two", read("/OVER.TXT"));
    var dir = assertThrows(Ops.AlreadyExistsException.class,
        () -> ops().put("/GAMES", true, -1, new Recorder().send("x")));
    assertEquals(Bridge.DIR_ALREADY_EXISTS, Bridge.code(dir));
  }

  @Test
  void cancelledPutLeavesTheCardAsItWas() throws IOException {
    ops().put("/KEEP.TXT", false, -1, new Recorder().send("old"));
    var r = new Recorder().send("partial");
    r.cancelAtEnd = true;
    var e = assertThrows(Ops.CancelledException.class, () -> ops().put("/KEEP.TXT", true, -1, r));
    assertEquals(Bridge.CANCELLED, Bridge.code(e));
    assertEquals("old", read("/KEEP.TXT"));
    var r2 = new Recorder().send("partial");
    r2.cancelAtEnd = true;
    assertThrows(Ops.CancelledException.class, () -> ops().put("/GONE.TXT", false, -1, r2));
    assertFalse(exists("/GONE.TXT"));
  }

  @Test
  void mkdirDelete() throws IOException {
    ops().mkdir("/NEWDIR");
    var again = assertThrows(Ops.AlreadyExistsException.class, () -> ops().mkdir("/newdir"));
    assertEquals(Bridge.DIR_ALREADY_EXISTS, Bridge.code(again));
    ops().put("/NEWDIR/F", false, -1, new Recorder().send("f"));
    var notEmpty = assertThrows(DirectoryNotEmptyException.class, () -> ops().del("/NEWDIR", false));
    assertEquals(Bridge.DIR_NOT_EMPTY, Bridge.code(notEmpty));
    assertEquals(Bridge.IS_DIRECTORY, Bridge.code(
        assertThrows(Ops.IsDirectoryException.class, () -> ops().del("/NEWDIR", true))));
    ops().del("/NEWDIR/F", true);
    ops().del("/NEWDIR", false);
    assertFalse(exists("/NEWDIR"));
    assertThrows(NoSuchFileException.class, () -> ops().del("/NEWDIR", false));
  }

  @Test
  void rename() throws IOException {
    ops().mkdir("/REN");
    ops().put("/REN/a.txt", false, -1, new Recorder().send("a"));
    ops().put("/REN/b.txt", false, -1, new Recorder().send("b"));
    var clash = assertThrows(Ops.AlreadyExistsException.class, () -> ops().rename("/REN/a.txt", "/REN/B.TXT", false));
    assertEquals(Bridge.FILE_ALREADY_EXISTS, Bridge.code(clash));
    ops().rename("/REN/a.txt", "/REN/A.txt", false);  // only the case changes
    var r = new Recorder();
    ops().listDir("/REN", r);
    assertEquals(List.of(".", "A.txt", "b.txt"), r.listed.stream().map(Entry::name).sorted().toList());
    ops().rename("/REN/A.txt", "/REN/b.txt", true);
    assertEquals("a", read("/REN/b.txt"));
    ops().rename("/REN/b.txt", "/GAMES/moved.txt", false);  // other directory
    assertEquals("a", read("/GAMES/MOVED.TXT"));
    assertFalse(exists("/REN/b.txt"));
  }

  @Test
  void sessionIsKeptBetweenOperations() throws IOException {
    var r = new Recorder();
    ops().stat("/", r);
    ops().stat("/GAMES", r);
    ops().listDir("/GAMES", r);
    assertThrows(NoSuchFileException.class, () -> ops().stat("/NOPE", r));  // answers keep it
    assertEquals(List.of(false), opened);
    ops().mkdir("/S");  // a write: reopened writable
    ops().stat("/S", r);
    assertEquals(List.of(false, true), opened);
    assertTrue(ops.hasSession());
    ops.release();
    assertFalse(ops.hasSession());
    ops().stat("/S", r);
    assertEquals(List.of(false, true, false), opened);
  }
}
