package io.github.paw.m65kio;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.spi.FileSystemProvider;

/**
 * Entry into m65fs for the KIO worker, called from C/C++ through JNI ({@code JNI_CreateJavaVM},
 * exported by libm65fs.so and by HotSpot's libjvm.so). Methods called that way are listed in
 * {@code META-INF/native-image/io.github.paw/m65kio-bridge/reachability-metadata.json}. For now
 * the spike: JNI in, FFM callbacks out ({@link Callbacks}); the real entry ({@code m65Call})
 * follows from it.
 */
public final class Bridge {

  /** The URI scheme of m65fs's NIO provider. */
  public static final String SCHEME = "mega65";

  private Bridge() {}

  /** Whether m65fs's file system provider is installed (in the JVM and in the native library). */
  public static boolean m65fsInstalled() {
    return FileSystemProvider.installedProviders().stream()
        .anyMatch(p -> SCHEME.equals(p.getScheme()));
  }

  /**
   * Spike: lists {@code dir} (a local directory) through the list_entry callback, sends a data
   * block, then calls finished. Returns 0, or 1 on an I/O error.
   *
   * @param table address of the C callback table
   * @param ctx the worker's context pointer, passed back to every callback
   */
  public static int spikeList(long table, long ctx, String dir) {
    Callbacks cb = new Callbacks(table, ctx);
    try (DirectoryStream<Path> s = Files.newDirectoryStream(Path.of(dir))) {
      for (Path p : s) {
        BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
        cb.listEntry(p.getFileName().toString(), a.size(), a.isDirectory());
      }
    } catch (IOException e) {
      return 1;
    }
    byte[] hello = "hello from Java".getBytes(StandardCharsets.UTF_8);
    cb.data(hello, hello.length);
    cb.finished();
    return 0;
  }

  /** Spike: {@code n} calls of the tick callback; returns the nanoseconds they took. */
  public static long spikeTicks(long table, long ctx, int n) {
    Callbacks cb = new Callbacks(table, ctx);
    long t0 = System.nanoTime();
    for (int i = 0; i < n; i++) {
      cb.tick();
    }
    return System.nanoTime() - t0;
  }
}
