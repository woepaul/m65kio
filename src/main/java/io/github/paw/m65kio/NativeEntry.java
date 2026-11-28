package io.github.paw.m65kio;

import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;

/**
 * C entry points of libm65fs.so. Only loaded inside the native library (the JVM never touches
 * this class, the GraalVM SDK is compile only). For now one smoke test for the build setup
 * ({@code src/test/c/smoke.c}); the spike decides between JNI and @CEntryPoint for the real entry.
 */
final class NativeEntry {

  private NativeEntry() {}

  /** 1 if m65fs's NIO provider is in the library, else 0. */
  @CEntryPoint(name = "m65kio_smoke")
  static int smoke(IsolateThread thread) {
    return Bridge.m65fsInstalled() ? 1 : 0;
  }
}
