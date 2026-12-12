package io.github.paw.m65kio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.paw.m65fs.cbm.EmptyImage;
import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * PC hard disk images (FAT16, as the z486 core's hdd.img): on the card ({@code m65:/z486/hdd.img:/})
 * and on this computer ({@code hdd:/home/.../hdd.img}), written in place. Made by mkfs.fat and
 * checked by fsck.fat (skipped without them).
 */
class HddImagesTest {

  @TempDir Path tmp;

  private static void run(String... command) throws Exception {
    Process p;
    try {
      p = new ProcessBuilder(command).redirectErrorStream(true).start();
    } catch (IOException e) {
      assumeTrue(false, command[0] + " not installed");
      return;
    }
    var out = new String(p.getInputStream().readAllBytes());
    assertEquals(0, p.waitFor(), String.join(" ", command) + ": " + out);
  }

  /** A FAT16 volume of 16 MB, the size of the file then never changes. */
  private Path hdd(String name) throws Exception {
    var file = tmp.resolve(name);
    run("mkfs.fat", "-F", "16", "-n", "DOS", "-C", file.toString(), "16384");
    return file;
  }

  private static List<String> names(Ops ops, String dir) throws IOException {
    var r = new OpsTest.Recorder();
    ops.listDir(dir, r);
    return r.listed.stream().map(OpsTest.Entry::name).sorted().toList();
  }

  private static byte[] get(Ops ops, String path) throws IOException {
    var r = new OpsTest.Recorder();
    ops.get(path, r);
    return r.bytes();
  }

  @Test
  void onTheCard() throws Exception {
    var card = tmp.resolve("card.img");
    run("mkfs.fat", "-F", "32", "-s", "1", "-n", "M65KIO", "-C", card.toString(), "40960");
    var big = new byte[300_000];
    new Random(486).nextBytes(big);
    try (var fs = Mega65FileSystem.openImage(card, Map.of())) {
      Files.createDirectory(fs.getPath("/z486"));
      Files.copy(hdd("hdd.img"), fs.getPath("/z486/hdd.img"));
      Files.writeString(fs.getPath("/TYPEME"), "HELLO MEGA65\r");
      var floppy = tmp.resolve("floppy.img");
      run("mkfs.fat", "-C", floppy.toString(), "1440");
      Files.copy(floppy, fs.getPath("/z486/dos-disk1.img"));
    }
    var ops = new Ops(write -> Mega65FileSystem.openImage(card, Map.of("readOnly", !write)));
    String hdd = "/z486/hdd.img:";

    // by content: the FAT16 image is a PC hard disk image, the FAT12 one a floppy (icon, menu entry)
    var listing = new OpsTest.Recorder();
    ops.listDir("/z486", listing);
    var mimes = new java.util.TreeMap<String, String>();
    listing.listed.forEach(e -> mimes.put(e.name(), String.valueOf(e.mime())));
    assertEquals(Ops.PC_HDD_IMAGE, mimes.get("hdd.img"));
    assertEquals(Ops.PC_FLOPPY_IMAGE, mimes.get("dos-disk1.img"));
    ops.put("/z486/dos-disk1.img:/README.TXT", false, -1, new OpsTest.Recorder().send("floppy"));
    assertEquals(List.of(".", "README.TXT"), names(ops, "/z486/dos-disk1.img:/"));
    assertEquals("floppy", new String(get(ops, "/z486/dos-disk1.img:/README.TXT")));

    assertEquals(List.of("."), names(ops, hdd + "/"));
    ops.mkdir(hdd + "/Games and more");
    ops.put(hdd + "/Games and more/big.bin", false, -1, new OpsTest.Recorder().send(big));
    ops.copy("/TYPEME", hdd + "/TYPEME.TXT", false, -1, () -> false);  // card -> image
    ops.put(hdd + "/Games and more/disk.d81", false, -1,
        new OpsTest.Recorder().send(EmptyImage.create(EmptyImage.formatFor("x.d81").orElseThrow())));
    ops.put(hdd + "/Games and more/disk.d81:/hello", false, -1, new OpsTest.Recorder().send("10 PRINT"));
    assertEquals(List.of(".", "Games and more", "TYPEME.TXT"), names(ops, hdd + "/"));
    assertEquals(List.of(".", "hello"), names(ops, hdd + "/Games and more/disk.d81:/"));
    assertArrayEquals(big, get(ops, hdd + "/games and more/BIG.BIN"));
    ops.release();

    // the image as the card holds it now: its size kept, its files there, fsck.fat clean
    var back = tmp.resolve("back.img");
    try (var fs = Mega65FileSystem.openImage(card, Map.of("readOnly", true))) {
      assertEquals(16L << 20, Files.size(fs.getPath("/z486/hdd.img")));
      Files.copy(fs.getPath("/z486/hdd.img"), back);
    }
    run("fsck.fat", "-n", back.toString());
    try (var fs = Mega65FileSystem.openImage(back, Map.of("readOnly", true))) {
      assertArrayEquals(big, Files.readAllBytes(fs.getPath("/Games and more/big.bin")));
      assertEquals("HELLO MEGA65\r", Files.readString(fs.getPath("/TYPEME.TXT")));
    }
  }

  @Test
  void onThisComputer() throws Exception {
    var file = hdd("pc.img");
    var ops = new Ops(new LocalImages("hdd"));
    String base = file.toString();

    assertEquals(List.of("."), names(ops, base));
    ops.mkdir(base + "/Neuer Ordner");
    ops.put(base + "/Neuer Ordner/readme.txt", false, -1, new OpsTest.Recorder().send("hello"));
    assertEquals(List.of(".", "readme.txt"), names(ops, base + "/Neuer Ordner"));
    assertEquals(List.of(".", "readme.txt"), names(ops, base + ":/Neuer Ordner"));  // m65fs's syntax too
    assertEquals("hello", new String(get(ops, base + "/Neuer Ordner/readme.txt")));
    var s = new OpsTest.Recorder();
    ops.stat(base, s);
    assertTrue(s.stated.getFirst().isDir());  // the image itself is the root folder
    var e = assertThrows(LocalImages.NotInImageException.class, () -> names(ops, tmp.toString()));
    assertEquals(Bridge.NOT_IN_IMAGE, Bridge.code(e));
    ops.release();

    assertEquals(16L << 20, Files.size(file));
    run("fsck.fat", "-n", file.toString());
    try (var fs = Mega65FileSystem.openImage(file, Map.of("readOnly", true))) {
      assertEquals("hello", Files.readString(fs.getPath("/Neuer Ordner/readme.txt")));
    }
  }
}
