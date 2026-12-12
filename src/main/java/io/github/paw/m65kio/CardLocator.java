package io.github.paw.m65kio;

import io.github.paw.m65fs.cbm.nio.CbmFileSystemProvider;
import io.github.paw.m65fs.cbm.nio.ImagePath;
import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * {@code m65:} paths: the card, and disk images on it ({@code /GAMES/x.d81:/intro}, m65fs's
 * {@link ImagePath} syntax), and PC hard disk images ({@code /z486/hdd.img:/GAMES}, FAT16 or
 * FAT32, opened in place: their sectors are read and written where the image file lies on the
 * card, so a 2 GB image is never copied). Images nest ({@code hdd.img:/X.D81:/intro}).
 *
 * <p>The session (the open card file system, with its directory and FAT caches) stays open
 * between operations, until {@link #release()}: the worker releases it after a second without
 * commands, so the paused program on the MEGA65 continues (and the m65 tools get the MEGA65) soon, while
 * a burst of operations (Dolphin stats the whole path on every drag event, KIO copies or deletes
 * a folder file by file) shares one session. The disk images last used (up to {@link
 * #MAX_IMAGES}, so copying from one image into another doesn't swap them for every file) stay
 * open with it. A Commodore disk image is written in place (only the blocks a change touches,
 * when it is closed); with {@code M65_IN_PLACE=0} as a copy written back whole, once per burst.
 */
final class CardLocator implements Locator {

  private final CardSource source;
  private Mega65FileSystem session;
  private boolean writable;

  /**
   * Whether Commodore disk images on the card are opened in place ({@link
   * Mega65FileSystem#openInPlace}): {@code M65_IN_PLACE=0} chooses the copy in memory written
   * back whole on close (meant to become a setting).
   */
  static final boolean IMAGES_IN_PLACE = !"0".equals(System.getenv("M65_IN_PLACE"));

  /** How many disk images stay open at once: a copy's source and its target. */
  static final int MAX_IMAGES = 2;

  private record OpenImage(FileSystem fs, boolean writable) {}

  /** A path into a PC hard disk image (as m65fs's tools): the image part, then its inner path. */
  private static final Pattern FAT_IMAGE = Pattern.compile("(?i)^(.*\\.(?:img|hdd)):(.*)$");

  /** Where a path leads into an image: the image file's path and the path inside. */
  private record Split(String image, String inner, boolean fat) {}

  /** The innermost image a path leads into (the longer image part of the two syntaxes), or null. */
  private static Split split(String path) {
    var cbm = ImagePath.of(path).map(i -> new Split(i.image(), i.innerPath(), false)).orElse(null);
    var m = FAT_IMAGE.matcher(path);
    Split fat = null;
    if (m.matches()) {
      var inner = m.group(2).isEmpty() ? "/" : m.group(2);
      fat = new Split(m.group(1), inner.startsWith("/") ? inner : "/" + inner, true);
    }
    if (cbm == null || (fat != null && fat.image().length() > cbm.image().length())) {
      return fat;
    }
    return cbm;
  }

  /** The disk images open on the card, by their card file's identity, least recently used first. */
  private final Map<String, OpenImage> images = new LinkedHashMap<>(4, 0.75f, true);

  CardLocator(CardSource source) {
    this.source = source;
  }

  /** The open session, opened (or reopened writable) if needed. */
  private Mega65FileSystem session(boolean write) throws IOException {
    if (session != null && session.isOpen() && (writable || !write)) {
      return session;
    }
    release();
    session = source.open(write);
    writable = write;
    return session;
  }

  /**
   * Closes the session, if one is open (the program on the MEGA65 continues); the disk
   * images open on it first, which writes their changes to the card.
   */
  @Override
  public void release() {
    try {
      closeImages();
    } catch (IOException _) {
      // the image's changes could not be written; the card keeps the old image
    } finally {
      if (session != null) {
        try {
          session.close();
        } catch (IOException _) {
          // the next operation opens a new one
        }
        session = null;
      }
    }
  }

  @Override
  public void show(String text, long bytes) {
    var card = session;
    if (card == null || !card.isOpen()) {
      return;
    }
    long start = card.bytesRead() + card.bytesWritten();
    try {
      card.showStatus("kio: " + text, () -> {
        long moved = card.bytesRead() + card.bytesWritten() - start;
        return bytes > 0 ? Math.clamp(moved * 100 / bytes, 0, 100) + "%" : moved / 1024 + " kb";
      });
    } catch (IOException | RuntimeException e) {
      // only a status line: the operation goes on (and reports what is wrong)
    }
  }

  @Override
  public boolean isOpen() {
    return session != null && session.isOpen();
  }

  /** Closes the open disk images, writing their changes to the card (all of them, then the first failure). */
  private void closeImages() throws IOException {
    IOException failure = null;
    for (var key : new ArrayList<>(images.keySet())) {
      try {
        closeImage(key);
      } catch (IOException e) {
        failure = failure == null ? e : failure;
      }
    }
    if (failure != null) {
      throw failure;
    }
  }

  /** Closes one open disk image (the images open inside it first), writing its changes to the card. */
  private void closeImage(String key) throws IOException {
    for (var inner : new ArrayList<>(images.keySet())) {
      if (inner.startsWith(key + ":")) {
        closeImage(inner);
      }
    }
    var i = images.remove(key);
    if (i != null) {
      i.fs().close();
    }
  }

  /**
   * On the card, or inside a disk image on the card (opened, or reused if it is open). A card
   * operation that could see or change an open image as a file (any write closes all, a read of
   * the image file itself that one) closes it first, so its changes are on the card.
   */
  @Override
  public Path resolve(String path, boolean write) throws IOException {
    var card = session(write);
    var in = split(path);
    if (in == null) {
      var p = card.getPath(path);
      if (write) {
        closeImages();
      } else if (!images.isEmpty() && Files.exists(p)) {
        closeImage(key(p));  // (if it is one)
      }
      return p;
    }
    return open(card, in, write).fs().getPath(in.inner());
  }

  /** The image a path leads into, opened (or reused if it is open), and the images around it. */
  private OpenImage open(Mega65FileSystem card, Split in, boolean write) throws IOException {
    var outer = split(in.image());
    var file = outer == null ? card.getPath(in.image()) : open(card, outer, write).fs().getPath(outer.inner());
    var key = outer == null ? key(file) : key(card, outer) + ":" + key(file);
    var open = images.get(key);  // (now the most recently used)
    if (open == null || (write && !open.writable())) {
      closeImage(key);
      evictFor(key);
      if (in.fat()) {
        var fs = ((Mega65FileSystem) file.getFileSystem()).openImage(file, !write);
        open = new OpenImage(fs, write);
      } else {
        // in place (a change writes only the blocks it touches), else, the way before, a copy in
        // memory written back whole when the image is closed; an empty file (it becomes a
        // formatted image) always so
        var channel = IMAGES_IN_PLACE && file.getFileSystem() instanceof Mega65FileSystem fs && Files.size(file) > 0
            ? fs.openInPlace(file, !write)
            : write ? Files.newByteChannel(file, StandardOpenOption.READ, StandardOpenOption.WRITE)
            : Files.newByteChannel(file, StandardOpenOption.READ);
        try {
          open = new OpenImage(CbmFileSystemProvider.newFileSystem(channel, Map.of("readOnly", !write)), write);
        } catch (IOException | RuntimeException e) {
          channel.close();
          throw e;
        }
      }
      images.put(key, open);
    }
    return open;
  }

  /** The key of an open image's file system (as {@link #open} gives it). */
  private String key(Mega65FileSystem card, Split in) throws IOException {
    var outer = split(in.image());
    var file = outer == null ? card.getPath(in.image()) : images.get(key(card, outer)).fs().getPath(outer.inner());
    return outer == null ? key(file) : key(card, outer) + ":" + key(file);
  }

  /** Makes room for one more image: closes the least recently used ones, never one {@code key} lies in. */
  private void evictFor(String key) throws IOException {
    while (images.size() >= MAX_IMAGES) {
      var victim = images.keySet().stream().filter(k -> !key.startsWith(k + ":")).findFirst();
      if (victim.isEmpty()) {
        return;
      }
      closeImage(victim.get());
    }
  }

  /** Into a Commodore disk image (whose files are small); not a PC hard disk image. */
  @Override
  public boolean intoSmallImage(String path) {
    var in = split(path);
    return in != null && !in.fat();
  }

  /** The card ({@code ""}) or the image (its path, lower case: card names are case-insensitive). */
  @Override
  public String fileSystemKey(String path) {
    var in = split(path);
    return in == null ? "" : in.image().toLowerCase(Locale.ROOT);
  }

  /** A file's identity in its file system: its path as stored (names on the card are case-insensitive). */
  private static String key(Path cardPath) throws IOException {
    return cardPath.toRealPath().toString().toLowerCase(Locale.ROOT);
  }
}
