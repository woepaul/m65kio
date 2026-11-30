package io.github.paw.m65kio;

import io.github.paw.m65fs.cbm.nio.CbmFileSystem;
import io.github.paw.m65fs.cbm.nio.CbmFileSystemProvider;
import io.github.paw.m65fs.cbm.nio.ImagePath;
import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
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
 * a folder file by file) shares one session. The disk image last used stays open with it: a
 * changed image is written back to the card when it is closed, so once per burst, not once per
 * file.
 */
final class CardLocator implements Locator {

  private final CardSource source;
  private Mega65FileSystem session;
  private boolean writable;

  /** The disk image open on the card (or null), its card file's identity, and whether writable. */
  private CbmFileSystem image;
  private String imageKey;
  private boolean imageWritable;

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
   * Closes the session, if one is open (the helper keeps running for the next one); a disk image
   * open on it first, which writes its changes to the card.
   */
  @Override
  public void release() {
    try {
      closeImage();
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
  public boolean isOpen() {
    return session != null && session.isOpen();
  }

  /** Closes the open disk image, writing its changes to the card. */
  private void closeImage() throws IOException {
    if (image != null) {
      var i = image;
      image = null;
      imageKey = null;
      i.close();
    }
  }

  /**
   * On the card, or inside a disk image on the card (opened, or reused if it is the one open). A
   * card operation that could see or change the open image as a file (any write, or a read of
   * the image file itself) closes it first, so its changes are on the card.
   */
  @Override
  public Path resolve(String path, boolean write) throws IOException {
    var card = session(write);
    var inImage = ImagePath.of(path);
    if (inImage.isEmpty()) {
      var p = card.getPath(path);
      if (image != null && (write || isImageFile(p))) {
        closeImage();
      }
      return p;
    }
    var file = card.getPath(inImage.get().image());
    var key = key(file);
    if (image == null || !key.equals(imageKey) || (write && !imageWritable)) {
      closeImage();
      var channel = write ? Files.newByteChannel(file, StandardOpenOption.READ, StandardOpenOption.WRITE)
          : Files.newByteChannel(file, StandardOpenOption.READ);
      try {
        image = CbmFileSystemProvider.newFileSystem(channel, Map.of("readOnly", !write, "listHeader", true));
      } catch (IOException | RuntimeException e) {
        channel.close();
        throw e;
      }
      imageKey = key;
      imageWritable = write;
    }
    return image.getPath(inImage.get().innerPath());
  }

  /** The card ({@code ""}) or the image (its path, lower case: card names are case-insensitive). */
  @Override
  public String fileSystemKey(String path) {
    return ImagePath.of(path).map(i -> i.image().toLowerCase(Locale.ROOT)).orElse("");
  }

  private boolean isImageFile(Path cardPath) throws IOException {
    return Files.exists(cardPath) && key(cardPath).equals(imageKey);
  }

  /** A card file's identity: its path as stored (names on the card are case-insensitive). */
  private static String key(Path cardPath) throws IOException {
    return cardPath.toRealPath().toString().toLowerCase(Locale.ROOT);
  }
}
