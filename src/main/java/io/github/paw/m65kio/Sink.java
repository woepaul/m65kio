package io.github.paw.m65kio;

/** Where the results of an operation go: the KIO worker (through {@link Callbacks}), or a test. */
interface Sink {

  /** One directory entry of a listing; {@code mtime} in seconds since the epoch. */
  void listEntry(String name, long size, long mtime, boolean isDir);

  /** The entry a stat asked for. */
  void statEntry(String name, long size, long mtime, boolean isDir);

  /** The size of the file a get sends. */
  void totalSize(long size);

  /** A block of the file a get sends (the first {@code len} bytes of {@code buf}). */
  void data(byte[] buf, int len);
}
