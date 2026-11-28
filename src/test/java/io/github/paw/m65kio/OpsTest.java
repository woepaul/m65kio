package io.github.paw.m65kio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The operations on a FAT32 image made by mkfs.fat (skipped without it), filled through m65fs. */
class OpsTest {

  @TempDir
  static Path tmp;

  static Path image;
  static byte[] big;

  @BeforeAll
  static void createImage() throws Exception {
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

  private static Ops ops() {
    return new Ops(() -> Mega65FileSystem.openImage(image, Map.of("readOnly", true)));
  }

  record Entry(String name, long size, long mtime, boolean isDir) {}

  static final class Recorder implements Sink {
    final List<Entry> listed = new ArrayList<>();
    final List<Entry> stated = new ArrayList<>();
    final ByteArrayOutputStream data = new ByteArrayOutputStream();
    long totalSize = -1;
    int blocks;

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
    assertEquals(List.of("GAMES", "TYPEME"), r.listed.stream().map(Entry::name).sorted().toList());
    Entry games = r.listed.stream().filter(e -> e.name().equals("GAMES")).findFirst().orElseThrow();
    assertTrue(games.isDir());
    assertTrue(games.mtime() > 1_700_000_000L, "mtime in seconds: " + games.mtime());
  }

  @Test
  void listIsCaseInsensitive() throws IOException {
    Recorder r = new Recorder();
    ops().listDir("/games", r);
    assertEquals(List.of(new Entry("Big File.prg", big.length, r.listed.get(0).mtime(), false)), r.listed);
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
}
