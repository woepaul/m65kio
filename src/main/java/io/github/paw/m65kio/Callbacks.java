package io.github.paw.m65kio;

/**
 * The worker's callbacks: native methods that the C++ side binds to its own functions with JNI
 * {@code RegisterNatives} after {@code JNI_CreateJavaVM} (see {@code src/test/c/smoke.c}). Each
 * call passes back the worker's context pointer (its WorkerBase*) as a {@code long}. The methods
 * are listed (jniAccessible) in the bridge's reachability-metadata.json.
 */
final class Callbacks {

  private Callbacks() {}

  static native void data(long ctx, byte[] buf, int len);

  static native void listEntry(long ctx, String name, long size, boolean isDir);

  static native void finished(long ctx);

  static native void tick(long ctx);
}
