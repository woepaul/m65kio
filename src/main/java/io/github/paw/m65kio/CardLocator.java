package io.github.paw.m65kio;

import io.github.paw.m65fs.cbm.nio.CbmFileSystem;
import io.github.paw.m65fs.cbm.nio.CbmFileSystemProvider;
import io.github.paw.m65fs.cbm.nio.ImagePath;
import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * {@code m65:} paths: the card, and disk images on it ({@code /GAMES/x.d81:/intro}, m65fs's
 * {@link ImagePath} syntax).
 *
 * <p>The session (the open card file system, with its directory and FAT caches) stays open
 * between operations, until {@link #release()}: the worker releases it after a second without
 * commands, so the MEGA65's helper is free again for other clients (the m65 tools) soon, while
 * a burst of operations (Dolphin stats the whole path on every drag event, KIO copies or deletes
 * a folder file by file) shares one session. The disk images last used (up to {@link
 * #MAX_IMAGES}, so copying from one image into another doesn't swap them for every file) stay
 * open with it: a changed image is written back to the card when it is closed, so once per
 * burst, not once per file.
 */
final class CardLocator implements Locator {

  private final CardSource source;
  private Mega65FileSystem session;
  private boolean writable;

  /** How many disk images stay open at once: a copy's source and its target. */
  static final int MAX_IMAGES = 2;

  private record OpenImage(CbmFileSystem fs, boolean writable) {}

  /** The disk images open on the card, by their card file's identity, least recently used first. */
  private final Map<String, OpenImage> images = new LinkedHashMap<>(4, 0.75f, true);

  /** The line last shown on the helper's screen in this session (an equal one is not repeated). */
  private String shownLine;
  /** Whether the current operation showed a line (else a failure is not this line's). */
  private boolean shownNow;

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
   * Closes the session, if one is open (the helper keeps running for the next one); the disk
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
      shownLine = null;
    }
  }

  @Override
  public void show(String command, String... args) {
    String line = "kio: " + command + (args.length == 0 ? "" : " " + String.join(" ", args));
    if (session == null || !session.isOpen()) {
      return;
    }
    if (line.equals(shownLine)) {
      shownNow = true;  // shown just before: a failure marks it
      return;
    }
    try {
      // a line too long for the helper's 80 columns keeps "kio: COMMAND " and the end of the paths
      session.showOnMega65(line, Mega65FileSystem.LineKind.COMMAND, false, ("kio: " + command + " ").length());
      shownLine = line;
      shownNow = true;
    } catch (IOException | RuntimeException e) {
      // only a log line: the operation goes on
    }
  }

  @Override
  public void beginOperation() {
    shownNow = false;
  }

  @Override
  public void showFailed() {
    if (session == null || !session.isOpen() || shownLine == null || !shownNow) {
      return;
    }
    try {
      session.showOnMega65(shownLine + " failed", Mega65FileSystem.LineKind.ERROR, true, 0);
    } catch (IOException | RuntimeException e) {
      // only a log line
    }
    shownLine = null;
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

  /** Closes one open disk image, writing its changes to the card. */
  private void closeImage(String key) throws IOException {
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
    var inImage = ImagePath.of(path);
    if (inImage.isEmpty()) {
      var p = card.getPath(path);
      if (write) {
        closeImages();
      } else if (!images.isEmpty() && Files.exists(p)) {
        closeImage(key(p));  // (if it is one)
      }
      return p;
    }
    var file = card.getPath(inImage.get().image());
    var key = key(file);
    var open = images.get(key);  // (now the most recently used)
    if (open == null || (write && !open.writable())) {
      closeImage(key);
      while (images.size() >= MAX_IMAGES) {
        closeImage(images.keySet().iterator().next());
      }
      var channel = write ? Files.newByteChannel(file, StandardOpenOption.READ, StandardOpenOption.WRITE)
          : Files.newByteChannel(file, StandardOpenOption.READ);
      try {
        open = new OpenImage(CbmFileSystemProvider.newFileSystem(channel, Map.of("readOnly", !write)), write);
      } catch (IOException | RuntimeException e) {
        channel.close();
        throw e;
      }
      images.put(key, open);
    }
    return open.fs().getPath(inImage.get().innerPath());
  }

  /** The card ({@code ""}) or the image (its path, lower case: card names are case-insensitive). */
  @Override
  public String fileSystemKey(String path) {
    return ImagePath.of(path).map(i -> i.image().toLowerCase(Locale.ROOT)).orElse("");
  }

  /** A card file's identity: its path as stored (names on the card are case-insensitive). */
  private static String key(Path cardPath) throws IOException {
    return cardPath.toRealPath().toString().toLowerCase(Locale.ROOT);
  }
}
