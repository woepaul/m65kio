package io.github.paw.m65kio;

import io.github.paw.m65fs.cbm.DiskFullException;
import io.github.paw.m65fs.fat32.NoContiguousSpaceException;
import io.github.paw.m65fs.transport.Mega65BusyException;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.ReadOnlyFileSystemException;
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
  /** No MEGA65 found, or it is busy with another session: the message says which. */
  public static final int CANNOT_CONNECT = 5;
  public static final int CANNOT_READ = 6;
  public static final int INTERNAL = 7;
  public static final int FILE_ALREADY_EXISTS = 8;
  public static final int DIR_ALREADY_EXISTS = 9;
  public static final int DIR_NOT_EMPTY = 10;
  /** No contiguous run of free space large enough (m65fs never fragments a file). */
  public static final int DISK_FULL = 11;
  public static final int CANCELLED = 12;
  public static final int READ_ONLY = 13;
  /** Not possible here (e.g. a move into a disk image): KIO falls back (copy and delete). */
  public static final int UNSUPPORTED = 14;
  /** A disk image protocol's path that leads into no image: the worker redirects to file:. */
  public static final int NOT_IN_IMAGE = 15;
  /** A message for the user as it is (e.g. a BASIC listing that doesn't tokenize). */
  public static final int MESSAGE = 16;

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

  /** @param mtime modification time to set (seconds since the epoch), negative for none */
  public static int put(long ctx, String path, boolean overwrite, long mtime) {
    return run(ctx, () -> ops().put(path, overwrite, mtime, new Callbacks.NativeSink(ctx)));
  }

  /** @param mtime modification time to set on the card (seconds since the epoch), negative for none */
  public static int copy(long ctx, String from, String to, boolean overwrite, long mtime) {
    return run(ctx, () -> ops().copy(from, to, overwrite, mtime, () -> Callbacks.cancelled(ctx)));
  }

  public static int mkdir(long ctx, String path) {
    return run(ctx, () -> ops().mkdir(path));
  }

  public static int del(long ctx, String path, boolean isFile) {
    return run(ctx, () -> ops().del(path, isFile));
  }

  public static int rename(long ctx, String from, String to, boolean overwrite) {
    return run(ctx, () -> ops().rename(from, to, overwrite));
  }

  public static int setModificationTime(long ctx, String path, long mtime) {
    return run(ctx, () -> ops().setModificationTime(path, mtime));
  }

  /**
   * Closes the session kept open between operations; the worker calls it after a second without
   * commands (KIO's timeout special command), so other clients can use the MEGA65 again.
   */
  public static int release(long ctx) {
    OPS.release();
    return OK;
  }

  /**
   * The operations of this worker process, with what they keep open. A kioworker process serves
   * one protocol: {@code m65} (the default) or a disk image protocol ({@link #setProtocol}).
   */
  private static CardSource SOURCE = CardSource.fromEnvironment(Bridge::host);
  private static Ops OPS = new Ops(SOURCE);

  /** The host of the URLs the worker serves now ({@code m65://HOST/}): "" or a MAC address. */
  private static String host = "";

  /** Chooses the protocol this worker process serves: {@code m65}, {@code d64} ... {@code d82}, or {@code hdd}. */
  public static void setProtocol(String protocol) {
    OPS.release();
    SOURCE = protocol.equalsIgnoreCase("m65") ? CardSource.fromEnvironment(Bridge::host) : null;
    OPS = SOURCE != null ? new Ops(SOURCE) : new Ops(new LocalImages(protocol));
  }

  /**
   * The host of the next operations' URLs (the worker passes it before each one): {@code m65:/}
   * gives "", {@code m65://e2-7a-02-ff-86-e4/} the MEGA65 with that MAC address. KIO may give an
   * idle worker another host: then what the old one keeps open is closed first.
   */
  public static void setHost(String newHost) {
    var h = newHost == null ? "" : newHost.strip().toLowerCase(java.util.Locale.ROOT);
    if (!h.equals(host)) {
      OPS.release();
      host = h;
    }
  }

  /**
   * The MAC address of the MEGA65 {@code m65:/} found ({@code e2-7a-02-ff-86-e4}), after an
   * operation on it: the worker then redirects {@code m65:/PATH} to {@code m65://MAC/PATH}.
   * Empty if there is none (an image file, not found yet, a disk image protocol).
   */
  public static String foundMachine() {
    return SOURCE == null ? "" : SOURCE.foundMachine();
  }

  static String host() {
    return host;
  }

  private static Ops ops() {
    return OPS;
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
      if (code == CANNOT_CONNECT || code == CANNOT_READ || code == INTERNAL || code == CANCELLED) {
        OPS.release();  // the session may be broken or half-way through something: start afresh
      }
      Callbacks.error(ctx, code, message(e));
      return code;
    }
  }

  /** The error code for an exception from an operation. */
  static int code(Throwable e) {
    return switch (e) {
      case LocalImages.NotInImageException _ -> NOT_IN_IMAGE;
      case MessageException _ -> MESSAGE;
      case NoSuchFileException _ -> DOES_NOT_EXIST;
      case Ops.AlreadyExistsException x -> x.directory() ? DIR_ALREADY_EXISTS : FILE_ALREADY_EXISTS;
      case FileAlreadyExistsException _ -> FILE_ALREADY_EXISTS;
      case DirectoryNotEmptyException _ -> DIR_NOT_EMPTY;
      case NoContiguousSpaceException _ -> DISK_FULL;
      case DiskFullException _ -> DISK_FULL;
      case Ops.CancelledException _ -> CANCELLED;
      case ReadOnlyFileSystemException _ -> READ_ONLY;
      case UnsupportedOperationException _ -> UNSUPPORTED;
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
    if (e instanceof Ops.AlreadyExistsException || e instanceof DirectoryNotEmptyException) {
      return e.getMessage();  // the path
    }
    var m = e.getMessage();
    return m == null || m.isBlank() ? e.toString() : m;
  }
}
