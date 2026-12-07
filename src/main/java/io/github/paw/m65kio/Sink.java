package io.github.paw.m65kio;

/**
 * The worker's side of an operation: where results go, and (for put) where the data comes from.
 * The KIO worker through {@link Callbacks}, or a test.
 */
interface Sink {

  /**
   * One directory entry of a listing; {@code mtime} in seconds since the epoch; {@code type} the
   * CBM file type inside disk images, as {@code m65.ls -l} shows it ({@code PRG}, {@code SEQ<},
   * {@code PRG*}), else null; {@code mime} the MIME type if the worker knows it better than KIO
   * would from the name ({@code application/x-cbm-basic}), else null; {@code created} the
   * entry's position in its directory inside a disk image (1, 2, …: CBM DOS has no times, so
   * Dolphin's "Sort By → Created" shows the directory order), else negative; {@code extras}
   * the protocol's extra fields ({@code m65.json} "ExtraNames": {@link Ops#EXTRAS}), shown in
   * Dolphin's tooltips, or null.
   */
  void listEntry(String name, long size, long mtime, long created, boolean isDir, String type, String mime,
      String[] extras);

  /** The entry a stat asked for. */
  void statEntry(String name, long size, long mtime, long created, boolean isDir, String type, String mime,
      String[] extras);

  /** The size of the file a get sends. */
  void totalSize(long size);

  /** A block of the file a get sends (the first {@code len} bytes of {@code buf}); false if the job was cancelled. */
  boolean data(byte[] buf, int len);

  /** The next block of the file a put receives: empty at the end, null if the job was cancelled. */
  byte[] readData();
}
