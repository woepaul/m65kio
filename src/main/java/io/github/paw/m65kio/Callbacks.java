package io.github.paw.m65kio;

/**
 * The worker's callbacks: native methods that the C++ side binds to its own functions with JNI
 * {@code RegisterNatives} after {@code JNI_CreateJavaVM} ({@code src/worker/jvm.cpp},
 * {@code src/test/c/smoke.c}). Each call passes back the worker's context pointer (its
 * WorkerBase*) as a {@code long}. The methods are listed (jniAccessible) in the bridge's
 * reachability-metadata.json.
 */
final class Callbacks {

  private Callbacks() {}

  static native void listEntry(long ctx, String name, long size, long mtime, long created, boolean isDir, String type, String mime, String[] extras);

  static native void statEntry(long ctx, String name, long size, long mtime, long created, boolean isDir, String type, String mime, String[] extras);

  static native void totalSize(long ctx, long size);

  /** A block of a get; false if the job was cancelled. */
  static native boolean data(long ctx, byte[] buf, int len);

  /** The next block of a put: empty at the end, null if the job was cancelled or failed. */
  static native byte[] readData(long ctx);

  /** Whether the job was cancelled (asked during long operations without data callbacks). */
  static native boolean cancelled(long ctx);

  /** The operation failed: {@code code} one of {@link Bridge}'s error codes. */
  static native void error(long ctx, int code, String message);

  /** A {@link Sink} that hands everything to the worker. */
  record NativeSink(long ctx) implements Sink {
    @Override
    public void listEntry(String name, long size, long mtime, long created, boolean isDir, String type, String mime, String[] extras) {
      Callbacks.listEntry(ctx, name, size, mtime, created, isDir, type, mime, extras);
    }

    @Override
    public void statEntry(String name, long size, long mtime, long created, boolean isDir, String type, String mime, String[] extras) {
      Callbacks.statEntry(ctx, name, size, mtime, created, isDir, type, mime, extras);
    }

    @Override
    public void totalSize(long size) {
      Callbacks.totalSize(ctx, size);
    }

    @Override
    public boolean data(byte[] buf, int len) {
      return Callbacks.data(ctx, buf, len);
    }

    @Override
    public byte[] readData() {
      return Callbacks.readData(ctx);
    }
  }
}
