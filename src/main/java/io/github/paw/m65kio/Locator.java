package io.github.paw.m65kio;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Where the paths of a protocol lead: {@link CardLocator} for {@code m65:} (the card, and disk
 * images on it), {@link LocalImages} for {@code d64:}, {@code d71:}, {@code d81:}, {@code d80:},
 * {@code d82:} (disk images on this computer). Keeps what it opened until {@link #release()}.
 */
interface Locator {

  /** The NIO path for a KIO path; {@code write} if the operation changes something. */
  Path resolve(String path, boolean write) throws IOException;

  /** Which file system a path is on: paths with equal keys can be copied and moved with {@code Files}. */
  String fileSystemKey(String path) throws IOException;

  /** Closes what is open (writes the changes of a disk image). */
  void release();

  /** Whether something is open (for tests). */
  boolean isOpen();

  /**
   * Shows {@code kio: COMMAND ARGS} in the log on the MEGA65's transfer helper, as the m65 tools
   * show their command lines (the card only; after the operation's {@link #resolve}).
   */
  default void show(String command, String... args) {}

  /** Marks the line the current operation {@link #show showed} as failed (red, " failed" appended). */
  default void showFailed() {}

  /** An operation begins: {@link #showFailed} is about its line only (a stat shows none). */
  default void beginOperation() {}
}
