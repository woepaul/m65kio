package io.github.paw.m65kio;

/**
 * The worker's side of an operation: where results go, and (for put) where the data comes from.
 * The KIO worker through {@link Callbacks}, or a test.
 */
interface Sink {

  /**
   * One directory entry of a listing; {@code mtime} in seconds since the epoch; {@code type} the
   * CBM file type inside disk images, as {@code m65.ls -l} shows it ({@code PRG}, {@code SEQ<},
   * {@code PRG*}), else null.
   */
  void listEntry(String name, long size, long mtime, boolean isDir, String type);

  /** The entry a stat asked for. */
  void statEntry(String name, long size, long mtime, boolean isDir, String type);

  /** The size of the file a get sends. */
  void totalSize(long size);

  /** A block of the file a get sends (the first {@code len} bytes of {@code buf}). */
  void data(byte[] buf, int len);

  /** The next block of the file a put receives: empty at the end, null if the job was cancelled. */
  byte[] readData();
}
