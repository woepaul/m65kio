package io.github.paw.m65kio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.paw.m65fs.cbm.EmptyImage;
import io.github.paw.m65fs.cbm.nio.CbmFileSystemProvider;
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
      Files.write(fs.getPath("/GAMES/disk.d81"), EmptyImage.create(EmptyImage.formatFor("x.d81").orElseThrow()));
    }
  }

  final List<Boolean> opened = new ArrayList<>();  // one entry per session opened: writable?
  Ops ops = new Ops(write -> {
    opened.add(write);
    return Mega65FileSystem.openImage(image, Map.of("readOnly", !write, "formatEmptyImages", true));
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

  record Entry(String name, long size, long mtime, long created, boolean isDir, String type, String mime,
      List<String> extras) {
    Entry(String name, long size, long mtime, boolean isDir) {
      this(name, size, mtime, -1, isDir, null, null, null);
    }
  }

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

    Recorder send(byte[] block) {
      toSend.add(block);
      return this;
    }

    byte[] bytes() {
      return data.toByteArray();
    }

    @Override
    public byte[] readData() {
      var b = toSend.poll();
      return b != null ? b : cancelAtEnd ? null : new byte[0];
    }

    @Override
    public void listEntry(String name, long size, long mtime, long created, boolean isDir, String type, String mime,
        String[] extras) {
      listed.add(new Entry(name, size, mtime, created, isDir, type, mime, extras == null ? null : List.of(extras)));
    }

    @Override
    public void statEntry(String name, long size, long mtime, long created, boolean isDir, String type, String mime,
        String[] extras) {
      stated.add(new Entry(name, size, mtime, created, isDir, type, mime, extras == null ? null : List.of(extras)));
    }

    @Override
    public void totalSize(long size) {
      totalSize = size;
    }

    @Override
    public boolean data(byte[] buf, int len) {
      data.write(buf, 0, len);
      blocks++;
      return !cancelAtEnd;
    }
  }

  @Test
  void petsciiTextConvertedFromAsciiReadsAsText() throws IOException {
    // as the card's TYPEME: capitals at $61-$7A ("Quick" = $71 $55 $49 $43 $4B)
    byte[] typeme = {0x71, 0x55, 0x49, 0x43, 0x4b, 0x20, 0x74, 0x49, 0x50, 0x53, 0x0d};
    ops().put("/QUICK.SEQ", false, -1, new Recorder().send(typeme));
    var g = new Recorder();
    ops().get("/QUICK.SEQ.__TEXT__", g);
    assertEquals("Quick Tips\n", g.data.toString());
    ops().put("/QUICK.SEQ.__TEXT__", true, -1, new Recorder().send("Quick Tips\nNew\n"));
    var back = new Recorder();
    ops().get("/QUICK.SEQ", back);
    assertArrayEquals(new byte[] {0x71, 0x55, 0x49, 0x43, 0x4b, 0x20, 0x74, 0x49, 0x50, 0x53, 0x0d, 0x6e, 0x45, 0x57, 0x0d},
        back.data.toByteArray());  // unchanged bytes, and the new capital in the file's form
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
    assertEquals(List.of(".", "Big File.prg", "disk.d81"), r.listed.stream().map(Entry::name).toList());
    assertEquals(new Entry("Big File.prg", big.length, r.listed.get(1).mtime(), false), r.listed.get(1));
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
  void busyIsNotAReadError() {
    var e = new io.github.paw.m65fs.transport.Mega65BusyException("busy");
    assertEquals(Bridge.CANNOT_CONNECT, Bridge.code(e));
    assertEquals("busy", Bridge.message(e));
  }

  @Test
  void cancelledGetStops() throws IOException {
    ops().put("/LONG.BIN", false, -1, new Recorder().send(new byte[3 * Ops.BLOCK]));
    var r = new Recorder();
    r.cancelAtEnd = true;
    var e = assertThrows(Ops.CancelledException.class, () -> ops().get("/LONG.BIN", r));
    assertEquals(Bridge.CANCELLED, Bridge.code(e));
    assertEquals(1, r.blocks);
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

  /** The names in a directory of the card image, inside a disk image on it (read afresh). */
  private List<String> namesInImage(String image, String dir) throws IOException {
    ops.release();
    try (var card = Mega65FileSystem.openImage(OpsTest.image, Map.of("readOnly", true));
        var disk = CbmFileSystemProvider.newFileSystem(Files.newByteChannel(card.getPath(image)), Map.of());
        var s = Files.list(disk.getPath(dir))) {
      return s.map(p -> p.getFileName().toString()).sorted().toList();
    }
  }

  @Test
  void headerOfADiskImageOnTheCard() throws IOException {
    var g = new Recorder();
    ops().get("/GAMES/disk.d81:/__HEADER__", g);
    assertEquals("new disk\n00\n3d\n", g.data.toString());
    ops().put("/GAMES/disk.d81:/__HEADER__", true, -1, new Recorder().send("my games\nmg\n3d\n"));
    ops().release();  // written back to the card
    var g2 = new Recorder();
    ops().get("/GAMES/disk.d81:/__HEADER__", g2);
    assertEquals("my games\nmg\n3d\n", g2.data.toString());
    var st = new Recorder();
    ops().stat("/GAMES/disk.d81:/__HEADER__", st);  // not listed, but there, as text for the editor
    assertEquals("text/plain", st.stated.getFirst().mime());
  }

  @Test
  void insideADiskImage() throws IOException {
    var r = new Recorder();
    ops().listDir("/games/DISK.D81:/", r);
    assertEquals(List.of("."), r.listed.stream().map(Entry::name).toList());
    ops().put("/GAMES/disk.d81:/Hello.PRG", false, 1_700_000_000L, new Recorder().send("10 PRINT"));
    ops().put("/GAMES/disk.d81:/notes.seq", false, -1, new Recorder().send("some text"));
    var r2 = new Recorder();
    ops().listDir("/GAMES/disk.d81:", r2);  // (no slash after the colon: the same)
    assertEquals(List.of(".", "hello", "notes"), r2.listed.stream().map(Entry::name).sorted().toList());
    assertEquals(List.of("hello PRG", "notes SEQ"), r2.listed.stream().filter(e -> e.type() != null)
        .map(e -> e.name() + " " + e.type()).sorted().toList());
    // the directory order as "creation time" (Dolphin: Sort By -> Created)
    assertEquals(List.of(". -1", "hello 1", "notes 2"), r2.listed.stream().map(e -> e.name() + " " + e.created()).toList());
    var st = new Recorder();
    ops().stat("/GAMES/disk.d81:/notes", st);
    assertEquals(2, st.stated.getFirst().created());
    var card = new Recorder();
    ops().stat("/GAMES/disk.d81", card);
    assertEquals(-1, card.stated.getFirst().created());  // on the card: none (FAT has real times)
    assertEquals(null, card.stated.getFirst().extras());  // not for images in card listings (too slow)
    var top = new Recorder();
    ops().stat("/GAMES/disk.d81:/", top);  // the image's top folder (F11 with nothing selected): disk, blocks free
    assertEquals(List.of("new disk | 00 | 3d", "3158"), top.stated.getFirst().extras());
    var sub = new Recorder();
    ops().stat("/GAMES/disk.d81:/hello", sub);
    assertEquals(null, sub.stated.getFirst().extras());
    // the order, as the reorder dialog writes it (m65fs's __ENTRY_SEQUENCE__, passed through)
    var seq = new Recorder();
    ops().get("/GAMES/disk.d81:/__ENTRY_SEQUENCE__", seq);
    assertEquals("hello\nnotes\n", seq.data.toString());
    ops().put("/GAMES/disk.d81:/__ENTRY_SEQUENCE__", true, -1, new Recorder().send("notes\nhello\n"));
    var r3 = new Recorder();
    ops().listDir("/GAMES/disk.d81:/", r3);
    assertEquals(List.of(". -1", "notes 1", "hello 2"), r3.listed.stream().map(e -> e.name() + " " + e.created()).toList());
    var g = new Recorder();
    ops().get("/GAMES/disk.d81:/hello", g);
    assertEquals("10 PRINT", g.data.toString());
    // a copy over an existing file under its derived name
    assertThrows(Ops.AlreadyExistsException.class,
        () -> ops().put("/GAMES/disk.d81:/HELLO.prg", false, -1, new Recorder().send("x")));
    ops().rename("/GAMES/disk.d81:/hello", "/GAMES/disk.d81:/intro", false);
    ops().mkdir("/GAMES/disk.d81:/sub");
    ops().put("/GAMES/disk.d81:/sub/a.prg", false, -1, new Recorder().send("a"));
    var s = new Recorder();
    ops().stat("/GAMES/disk.d81:/sub", s);
    assertTrue(s.stated.getFirst().isDir());
    ops().setModificationTime("/GAMES/disk.d81:/intro", 1_700_000_000L);  // ignored: no times
    // moving between the card and an image: unsupported, KIO copies instead
    assertEquals(Bridge.UNSUPPORTED, Bridge.code(assertThrows(UnsupportedOperationException.class,
        () -> ops().rename("/TYPEME", "/GAMES/disk.d81:/typeme", false))));
    // the changes reach the card when the session is released
    assertEquals(List.of("intro", "notes", "sub"), namesInImage("/GAMES/disk.d81", "/"));
    assertEquals(List.of("a"), namesInImage("/GAMES/disk.d81", "/sub"));
    ops().del("/GAMES/disk.d81:/sub/a", true);
    ops().del("/GAMES/disk.d81:/sub", false);
    ops().del("/GAMES/disk.d81:/intro", true);
    assertEquals(List.of("notes"), namesInImage("/GAMES/disk.d81", "/"));
  }

  @Test
  void theImageFileSeesChangesInsideIt() throws IOException {
    ops().put("/GAMES/disk.d81:/x", false, -1, new Recorder().send("data"));
    var before = new Recorder();
    ops().get("/GAMES/disk.d81", before);  // the image as a file: closed (written) first
    try (var disk = CbmFileSystemProvider.newFileSystem(inMemory(before.data.toByteArray()), Map.of())) {
      assertTrue(Files.exists(disk.getPath("/x")));
    }
  }

  @Test
  void copiesBetweenImagesKeepBothOpen() throws IOException {
    ops().put("/SRC.D64", false, -1, new Recorder());  // formatted
    for (var n : List.of("a", "b", "c")) {
      ops().put("/SRC.D64:/" + n, false, -1, new Recorder().send("file " + n));
    }
    ops().mkdir("/GAMES/disk.d81:/sub");
    for (var n : List.of("a", "b", "c")) {  // source and target alternate, both stay open
      ops().copy("/SRC.D64:/" + n, "/GAMES/disk.d81:/sub/" + n, false, -1, () -> false);
    }
    ops().put("/THIRD.D81", false, -1, new Recorder());  // a card write: both written and closed
    ops().put("/THIRD.D81:/x", false, -1, new Recorder().send("x"));
    ops().copy("/SRC.D64:/a", "/GAMES/disk.d81:/a", false, -1, () -> false);  // a third image open: the oldest goes
    var image = new Recorder();
    ops().get("/THIRD.D81", image);  // the image as a file: closed (written) first
    try (var disk = CbmFileSystemProvider.newFileSystem(inMemory(image.data.toByteArray()), Map.of())) {
      assertEquals("x", Files.readString(disk.getPath("/x")));
    }
    ops().release();
    var r = new Recorder();
    ops().listDir("/GAMES/disk.d81:/sub", r);
    assertEquals(List.of(".", "a", "b", "c"), r.listed.stream().map(Entry::name).sorted().toList());
    var g = new Recorder();
    ops().get("/GAMES/disk.d81:/a", g);
    assertEquals("file a", g.data.toString());
  }

  private java.nio.channels.SeekableByteChannel inMemory(byte[] bytes) throws IOException {
    var f = tmp.resolve("copy.d81");
    Files.write(f, bytes);
    return Files.newByteChannel(f);
  }

  @Test
  void emptyNewImageIsFormatted() throws IOException {
    ops().put("/NEW.D81", false, -1, new Recorder());  // Dolphin's "new empty file"
    var r = new Recorder();
    ops().listDir("/NEW.D81:/", r);
    assertEquals(List.of("."), r.listed.stream().map(Entry::name).toList());
    var st = new Recorder();
    ops().stat("/NEW.D81", st);
    assertEquals(819_200, st.stated.getFirst().size());
  }

  @Test
  void cancelledCopyLeavesTheCardAsItWas() throws IOException {
    ops().put("/LONG.BIN", false, 1_000_000_000L, new Recorder().send(new byte[40 * Ops.BLOCK]));
    ops().put("/KEEP.BIN", false, -1, new Recorder().send("old"));
    for (var to : List.of("/KEEP.BIN", "/GONE.BIN")) {
      int[] asked = {0};
      var e = assertThrows(Ops.CancelledException.class,
          () -> ops().copy("/LONG.BIN", to, true, -1, () -> ++asked[0] > 20));
      assertEquals(Bridge.CANCELLED, Bridge.code(e));
    }
    assertEquals("old", read("/KEEP.BIN"));
    assertFalse(exists("/GONE.BIN"));
    ops().copy("/LONG.BIN", "/KEEP.BIN", true, -1, () -> false);
    var r = new Recorder();
    ops().stat("/KEEP.BIN", r);
    assertEquals(40L * Ops.BLOCK, r.stated.getFirst().size());
    assertEquals(1_000_000_000L, r.stated.getFirst().mtime());
  }

  @Test
  void copyEverywhere() throws IOException {
    ops().copy("/TYPEME", "/GAMES/typeme.txt", false, -1, () -> false);                  // card -> card
    assertEquals("HELLO MEGA65\r", read("/GAMES/TYPEME.TXT"));
    ops().copy("/GAMES/typeme.txt", "/GAMES/disk.d81:/typeme.seq", false, -1, () -> false);  // card -> image
    assertEquals(List.of("typeme"), namesInImage("/GAMES/disk.d81", "/"));
    ops().copy("/GAMES/disk.d81:/typeme", "/BACK.TXT", false, 1_700_000_000L, () -> false);  // image -> card
    assertEquals("HELLO MEGA65\r", read("/BACK.TXT"));
    ops().put("/OTHER.D81", false, -1, new Recorder());
    ops().copy("/GAMES/disk.d81:/typeme", "/OTHER.D81:/copy", false, -1, () -> false);   // image -> image
    assertEquals(List.of("copy"), namesInImage("/OTHER.D81", "/"));
    ops().copy("/GAMES/disk.d81:/typeme", "/GAMES/disk.d81:/again", false, -1, () -> false);  // within one image
    assertEquals(List.of("again", "typeme"), namesInImage("/GAMES/disk.d81", "/"));
    assertThrows(Ops.AlreadyExistsException.class, () -> ops().copy("/TYPEME", "/BACK.TXT", false, -1, () -> false));
    ops().copy("/TYPEME", "/BACK.TXT", true, -1, () -> false);
    assertThrows(Ops.IsDirectoryException.class, () -> ops().copy("/GAMES", "/G2", false, -1, () -> false));
    assertEquals(Bridge.DISK_FULL, Bridge.code(assertThrows(IOException.class, () -> {
      ops().put("/HUGE.BIN", false, -1, new Recorder().send("x".repeat(3_000_000)));
      ops().copy("/HUGE.BIN", "/GAMES/disk.d81:/huge", false, -1, () -> false);
    })));
  }
}
