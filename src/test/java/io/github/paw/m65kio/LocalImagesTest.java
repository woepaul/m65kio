package io.github.paw.m65kio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.paw.m65fs.cbm.BasicLister.Dialect;
import io.github.paw.m65fs.cbm.BasicTokenizer;
import io.github.paw.m65fs.cbm.EmptyImage;
import io.github.paw.m65fs.cbm.Petscii;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The d81: protocol on disk images of this computer (as Dolphin opens a clicked image). */
class LocalImagesTest {

  @TempDir Path tmp;
  Path d81;
  String base;  // the image's path, as in d81:/home/.../disk.d81
  Ops ops;

  @BeforeEach
  void setUp() throws IOException {
    Files.createDirectories(tmp.resolve("games"));
    d81 = tmp.resolve("games/disk.d81");
    Files.write(d81, EmptyImage.create(EmptyImage.formatFor("x.d81").orElseThrow()));
    base = d81.toString();
    ops = new Ops(new LocalImages("d81"));
  }

  private List<String> names(String dir) throws IOException {
    var r = new OpsTest.Recorder();
    ops.listDir(dir, r);
    return r.listed.stream().map(OpsTest.Entry::name).sorted().toList();
  }

  /** The names in the image file, read afresh (after the worker released it). */
  private List<String> namesInFile(Path image, String dir) throws IOException {
    ops.release();
    try (var disk = FileSystems.newFileSystem(image, Map.of("readOnly", true)); var s = Files.list(disk.getPath(dir))) {
      return s.map(p -> p.getFileName().toString()).sorted().toList();
    }
  }

  @Test
  void browseLikeAnArchive() throws IOException {
    assertEquals(List.of("."), names(base));
    ops.put(base + "/Hello.PRG", false, -1, new OpsTest.Recorder().send("10 PRINT"));
    ops.mkdir(base + "/sub");
    ops.put(base + "/sub/a.seq", false, -1, new OpsTest.Recorder().send("a"));
    assertEquals(List.of(".", "hello", "sub"), names(base));
    assertEquals(List.of(".", "a"), names(base + "/sub"));
    assertEquals(List.of(".", "a"), names(base + ":/sub"));  // m65fs's syntax works too
    var g = new OpsTest.Recorder();
    ops.get(base + "/hello", g);
    assertEquals("10 PRINT", g.data.toString());
    var s = new OpsTest.Recorder();
    ops.stat(base, s);
    assertTrue(s.stated.getFirst().isDir());  // the image itself is the root folder
    assertEquals(List.of("hello", "sub"), namesInFile(d81, "/"));
  }

  @Test
  void outsideAnImage() {
    var e = assertThrows(LocalImages.NotInImageException.class, () -> names(tmp.resolve("games").toString()));
    assertEquals(Bridge.NOT_IN_IMAGE, Bridge.code(e));
    assertThrows(LocalImages.NotInImageException.class, () -> names(tmp.resolve("nope/x").toString()));
  }

  @Test
  void copyBetweenTwoImages() throws IOException {
    var other = tmp.resolve("games/other.d81");
    Files.copy(d81, other);
    ops.put(base + "/x", false, -1, new OpsTest.Recorder().send("data"));
    ops.copy(base + "/x", other + "/y", false, -1, () -> false);
    ops.copy(base + "/x", base + "/z", false, -1, () -> false);
    ops.rename(base + "/z", base + "/w", false);
    assertEquals(Bridge.UNSUPPORTED, Bridge.code(assertThrows(UnsupportedOperationException.class,
        () -> ops.rename(base + "/x", other + "/x", false))));
    assertEquals(List.of("w", "x"), namesInFile(d81, "/"));
    assertEquals(List.of("y"), namesInFile(other, "/"));
  }

  @Test
  void basicProgramAsText() throws Exception {
    byte[] prg = BasicTokenizer.tokenize("10 PRINT \"HELLO\"\n20 GOTO 10\n", Dialect.BASIC_2, Petscii.Charset.UPPER);
    ops.put(base + "/hello", false, -1, new OpsTest.Recorder().send(prg));
    ops.put(base + "/code", false, -1, new OpsTest.Recorder().send(new byte[] {0x00, (byte) 0xc0, 0x60}));
    var r = new OpsTest.Recorder();
    ops.listDir(base, r);
    assertEquals(List.of("code null", "hello application/x-cbm-basic"), r.listed.stream()
        .filter(e -> e.type() != null).map(e -> e.name() + " " + e.mime()).sorted().toList());
    assertEquals(List.of(".", "code", "hello"), names(base));  // the view is not listed

    var s = new OpsTest.Recorder();
    ops.stat(base + "/hello.__BASIC__", s);
    assertEquals("hello.__BASIC__ text/plain", s.stated.getFirst().name() + " " + s.stated.getFirst().mime());
    var g = new OpsTest.Recorder();
    ops.get(base + "/hello.__BASIC__", g);
    assertEquals("10 PRINT \"HELLO\"\n20 GOTO 10\n", g.data.toString());
    assertEquals(g.data.size(), s.stated.getFirst().size());

    ops.put(base + "/hello.__BASIC__", true, -1, new OpsTest.Recorder().send("10 PRINT \"BYE\"\n\n"));
    var g2 = new OpsTest.Recorder();
    ops.get(base + "/hello", g2);
    assertArrayEquals(BasicTokenizer.tokenize("10 PRINT \"BYE\"\n", Dialect.BASIC_2, Petscii.Charset.UPPER),
        g2.bytes());

    var e = assertThrows(IOException.class,
        () -> ops.put(base + "/hello.__BASIC__", true, -1, new OpsTest.Recorder().send("PRINT 1\n")));
    assertTrue(e.getMessage().contains("not saved"), e.getMessage());
    assertEquals(Bridge.MESSAGE, Bridge.code(e));
    var notBasic = assertThrows(IOException.class, () -> ops.get(base + "/code.__BASIC__", new OpsTest.Recorder()));
    assertEquals("code is not a BASIC program", notBasic.getMessage());
  }

  @Test
  void plainLocalProgramAsText() throws Exception {
    var prg = tmp.resolve("games/ron.prg");  // no disk image: the file itself
    Files.write(prg, BasicTokenizer.tokenize("10 PRINT \"HI\"\n", Dialect.BASIC_2, Petscii.Charset.UPPER));
    var g = new OpsTest.Recorder();
    ops.get(prg + ".__BASIC__", g);
    assertEquals("10 PRINT \"HI\"\n", g.data.toString());
    ops.put(prg + ".__BASIC__", true, -1, new OpsTest.Recorder().send("10 PRINT \"BYE\"\n"));
    assertArrayEquals(BasicTokenizer.tokenize("10 PRINT \"BYE\"\n", Dialect.BASIC_2, Petscii.Charset.UPPER),
        Files.readAllBytes(prg));
  }

  @Test
  void petsciiTextInBothSets() throws IOException {
    byte[] seq = {(byte) 0x93, (byte) 0xc8, 0x45, 0x4c, 0x4c, 0x4f, 0x0d};  // {clr}Hello, CR
    ops.put(base + "/notes.seq", false, -1, new OpsTest.Recorder().send(seq));
    var r = new OpsTest.Recorder();
    ops.listDir(base, r);
    assertEquals(List.of("notes application/x-cbm-seq"), r.listed.stream()
        .filter(e -> e.type() != null).map(e -> e.name() + " " + e.mime()).toList());
    var lower = new OpsTest.Recorder();
    ops.get(base + "/notes.__TEXT__", lower);
    assertEquals("{clr}Hello\n", lower.data.toString(java.nio.charset.StandardCharsets.UTF_8));
    var upper = new OpsTest.Recorder();
    ops.get(base + "/notes.__TEXT_UPPER__", upper);
    var u = upper.data.toString(java.nio.charset.StandardCharsets.UTF_8);  // $C8 is a graphic there
    assertTrue(u.startsWith("{clr}") && u.endsWith("ELLO\n") && !u.contains("H"), u);

    ops.put(base + "/notes.__TEXT__", true, -1, new OpsTest.Recorder().send("Bye\n"));
    var g = new OpsTest.Recorder();
    ops.get(base + "/notes", g);
    assertArrayEquals(new byte[] {(byte) 0xc2, 0x59, 0x45, 0x0d}, g.bytes());
    var e = assertThrows(IOException.class,
        () -> ops.put(base + "/notes.__TEXT__", true, -1, new OpsTest.Recorder().send("café\n")));
    assertEquals("notes: not saved, line 1: 'é' is not in the lower/upper case character set", e.getMessage());
  }

  @Test
  void header() throws IOException {
    ops.put(base + "/__HEADER__", true, -1, new OpsTest.Recorder().send("local\nl1\n3d"));
    ops.release();
    try (var v = io.github.paw.m65fs.cbm.CbmVolume.open(Files.newByteChannel(d81))) {
      assertEquals("LOCAL", new String(v.diskName()));
      assertEquals("L1", new String(v.diskId()));
    }
  }

  @Test
  void anotherProgramsChangeIsSeen() throws IOException {
    ops.put(base + "/a", false, -1, new OpsTest.Recorder().send("a"));
    ops.put(base + "/b", false, -1, new OpsTest.Recorder().send("b"));
    assertEquals(List.of(".", "a", "b"), inOrder(base));  // the image open in this worker
    var other = new Ops(new LocalImages("d81"));  // another worker (the reorder dialog's)
    other.put(base + "/__ENTRY_SEQUENCE__", true, -1, new OpsTest.Recorder().send("b\na\n"));
    assertEquals(List.of(".", "b", "a"), inOrder(base));
  }

  private List<String> inOrder(String dir) throws IOException {
    var r = new OpsTest.Recorder();
    ops.listDir(dir, r);
    return r.listed.stream().map(OpsTest.Entry::name).toList();
  }

  @Test
  void emptyFileBecomesAnImage() throws IOException {
    var empty = tmp.resolve("games/new.d64");
    Files.createFile(empty);
    var d64 = new Ops(new LocalImages("d64"));
    var r = new OpsTest.Recorder();
    d64.listDir(empty.toString(), r);
    assertEquals(List.of("."), r.listed.stream().map(OpsTest.Entry::name).toList());
    assertEquals(174_848, Files.size(empty));
    var text = tmp.resolve("games/notes.d64");  // not empty: never touched
    Files.writeString(text, "not an image");
    assertThrows(IOException.class, () -> d64.listDir(text.toString(), new OpsTest.Recorder()));
    assertEquals("not an image", Files.readString(text));
  }
}
