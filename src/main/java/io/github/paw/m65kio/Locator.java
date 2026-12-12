package io.github.paw.m65kio;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Where the paths of a protocol lead: {@link CardLocator} for {@code m65:} (the card, and disk
 * images on it), {@link LocalImages} for {@code d64:}, {@code d71:}, {@code d81:}, {@code d80:},
 * {@code d82:}, {@code hdd:} (disk images on this computer). Keeps what it opened until {@link #release()}.
 */
interface Locator {

  /** The NIO path for a KIO path; {@code write} if the operation changes something. */
  Path resolve(String path, boolean write) throws IOException;

  /** Which file system a path is on: paths with equal keys can be copied and moved with {@code Files}. */
  String fileSystemKey(String path) throws IOException;

  /** Whether a path leads into a Commodore disk image, where files are at most {@code Ops.MAX_IMAGE_FILE}. */
  default boolean intoSmallImage(String path) throws IOException {
    return !fileSystemKey(path).isEmpty();
  }

  /** Closes what is open (writes the changes of a disk image). */
  void release();

  /**
   * Shows what is being done in the top row of the MEGA65's screen (the card only; if it takes
   * longer); {@code bytes} to move to or from the card, for the percentage, or negative. After the
   * operation's last {@link #resolve}.
   */
  default void show(String text, long bytes) {}

  /** Whether something is open (for tests). */
  boolean isOpen();
}
