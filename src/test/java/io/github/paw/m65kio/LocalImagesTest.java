package io.github.paw.m65kio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.paw.m65fs.cbm.EmptyImage;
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
    ops.copy(base + "/x", other + "/y", false, -1);
    ops.copy(base + "/x", base + "/z", false, -1);
    ops.rename(base + "/z", base + "/w", false);
    assertEquals(Bridge.UNSUPPORTED, Bridge.code(assertThrows(UnsupportedOperationException.class,
        () -> ops.rename(base + "/x", other + "/x", false))));
    assertEquals(List.of("w", "x"), namesInFile(d81, "/"));
    assertEquals(List.of("y"), namesInFile(other, "/"));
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
