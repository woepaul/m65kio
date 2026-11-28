package io.github.paw.m65kio;

import io.github.paw.m65fs.remotesd.Mega65BusyException;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.spi.FileSystemProvider;

/**
 * Entry into m65fs for the KIO worker, called from C++ through JNI ({@code JNI_CreateJavaVM},
 * exported by libm65fs.so and by HotSpot's libjvm.so). The methods called that way are listed in
 * {@code META-INF/native-image/io.github.paw/m65kio-bridge/reachability-metadata.json}.
 *
 * <p>Each operation takes the worker's context pointer ({@code ctx}, passed back to every
 * {@link Callbacks} call) and the URL's path, and returns {@link #OK} or an error code, after
 * reporting the error with {@link Callbacks#error}. The C++ side maps the codes to KIO errors.
 */
public final class Bridge {

  /** The URI scheme of m65fs's NIO provider. */
  public static final String SCHEME = "mega65";

  public static final int OK = 0;
  public static final int DOES_NOT_EXIST = 1;
  public static final int IS_DIRECTORY = 2;
  public static final int IS_FILE = 3;
  public static final int ACCESS_DENIED = 4;
  /** No MEGA65 found, or its helper is busy: the message says which. */
  public static final int CANNOT_CONNECT = 5;
  public static final int CANNOT_READ = 6;
  public static final int INTERNAL = 7;

  private Bridge() {}

  /** Whether m65fs's file system provider is installed (in the JVM and in the native library). */
  public static boolean m65fsInstalled() {
    return FileSystemProvider.installedProviders().stream()
        .anyMatch(p -> SCHEME.equals(p.getScheme()));
  }

  public static int stat(long ctx, String path) {
    return run(ctx, () -> ops().stat(path, new Callbacks.NativeSink(ctx)));
  }

  public static int listDir(long ctx, String path) {
    return run(ctx, () -> ops().listDir(path, new Callbacks.NativeSink(ctx)));
  }

  public static int get(long ctx, String path) {
    return run(ctx, () -> ops().get(path, new Callbacks.NativeSink(ctx)));
  }

  private static Ops ops() {
    return new Ops(CardSource.fromEnvironment());
  }

  @FunctionalInterface
  private interface Op {
    void run() throws IOException;
  }

  private static int run(long ctx, Op op) {
    try {
      op.run();
      return OK;
    } catch (Throwable e) {
      int code = code(e);
      Callbacks.error(ctx, code, message(e));
      return code;
    }
  }

  /** The error code for an exception from an operation. */
  static int code(Throwable e) {
    return switch (e) {
      case NoSuchFileException _ -> DOES_NOT_EXIST;
      case Ops.IsDirectoryException _ -> IS_DIRECTORY;
      case NotDirectoryException _ -> IS_FILE;
      case AccessDeniedException _ -> ACCESS_DENIED;
      case Mega65BusyException _ -> CANNOT_CONNECT;
      case IOException _ -> CANNOT_READ;
      default -> INTERNAL;
    };
  }

  /** The text for the error: the path for the "file" errors (KIO words them), else the message. */
  static String message(Throwable e) {
    if (e instanceof NoSuchFileException x && x.getFile() != null) {
      return x.getFile();
    }
    var m = e.getMessage();
    return m == null || m.isBlank() ? e.toString() : m;
  }
}
