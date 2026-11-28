package io.github.paw.m65kio;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ReadableByteChannel;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.TimeUnit;


/**
 * The KIO operations on the card, written against NIO paths. Each operation opens the card,
 * does its work and closes it again, so the MEGA65's helper is free for other clients (the m65
 * tools) in between. Errors are exceptions; {@link Bridge} maps them to KIO errors.
 */
final class Ops {

  /** Block size for get: one data() call per block. */
  static final int BLOCK = 64 * 1024;

  private final CardSource source;

  Ops(CardSource source) {
    this.source = source;
  }

  void stat(String path, Sink sink) throws IOException {
    try (var fs = source.open(false)) {
      var p = fs.getPath(normalize(path));
      var a = Files.readAttributes(p, BasicFileAttributes.class);
      sink.statEntry(name(p), a.size(), mtime(a), a.isDirectory());
    }
  }

  void listDir(String path, Sink sink) throws IOException {
    try (var fs = source.open(false)) {
      var dir = fs.getPath(normalize(path));
      if (!Files.isDirectory(dir)) {
        Files.readAttributes(dir, BasicFileAttributes.class); // NoSuchFileException if missing
        throw new NotDirectoryException(path);
      }
      // "." first: the directory itself, from which KIO clients (Dolphin) learn that it is
      // writable, also when it is empty or opened directly by URL
      var self = Files.readAttributes(dir, BasicFileAttributes.class);
      sink.listEntry(".", 0, mtime(self), true);
      try (var s = Files.newDirectoryStream(dir)) {
        for (var p : s) {
          var a = Files.readAttributes(p, BasicFileAttributes.class);
          sink.listEntry(p.getFileName().toString(), a.size(), mtime(a), a.isDirectory());
        }
      }
    }
  }

  void get(String path, Sink sink) throws IOException {
    try (var fs = source.open(false)) {
      var p = fs.getPath(normalize(path));
      var a = Files.readAttributes(p, BasicFileAttributes.class);
      if (a.isDirectory()) {
        throw new IsDirectoryException(path);
      }
      sink.totalSize(a.size());
      var buf = new byte[BLOCK];
      try (var in = Files.newInputStream(p)) {
        int n;
        while ((n = in.readNBytes(buf, 0, buf.length)) > 0) {
          sink.data(buf, n);
        }
      }
    }
  }

  /**
   * Receives a file from the worker and writes it to the card as it arrives (m65fs streaming
   * write, size unknown: KIO doesn't tell): KIO's copy hands over the next block only when the
   * previous one is taken, and shows the progress of that, so the bar follows the real transfer.
   * A cancelled job (or failing source) leaves the card as it was.
   *
   * @param mtime the file's modification time to set (seconds), or a negative number for now
   */
  void put(String path, boolean overwrite, long mtime, Sink sink) throws IOException {
    try (var fs = source.open(true)) {
      var p = fs.getPath(path);
      if (Files.exists(p)) {
        if (Files.isDirectory(p) || !overwrite) {
          throw new AlreadyExistsException(path, Files.isDirectory(p));
        }
      }
      fs.write(p, new SinkChannel(sink), -1);
      if (mtime >= 0) {
        Files.setLastModifiedTime(p, FileTime.from(mtime, TimeUnit.SECONDS));
      }
    }
  }

  /** The data of a put as a channel: blocks from {@link Sink#readData}, pulled as m65fs reads. */
  private static final class SinkChannel implements ReadableByteChannel {
    private final Sink sink;
    private ByteBuffer pending = ByteBuffer.allocate(0);
    private boolean end;

    SinkChannel(Sink sink) {
      this.sink = sink;
    }

    @Override
    public int read(ByteBuffer dst) throws IOException {
      while (!pending.hasRemaining()) {
        if (end) {
          return -1;
        }
        var b = sink.readData();
        if (b == null) {
          throw new CancelledException();
        }
        end = b.length == 0;
        pending = ByteBuffer.wrap(b);
      }
      int n = Math.min(dst.remaining(), pending.remaining());
      dst.put(pending.slice(pending.position(), n));
      pending.position(pending.position() + n);
      return n;
    }

    @Override
    public boolean isOpen() {
      return true;
    }

    @Override
    public void close() {}
  }

  void mkdir(String path) throws IOException {
    try (var fs = source.open(true)) {
      var p = fs.getPath(path);
      if (Files.exists(p)) {
        throw new AlreadyExistsException(path, Files.isDirectory(p));
      }
      Files.createDirectory(p);
    }
  }

  /** Deletes a file, or an empty directory (KIO deletes the contents first). */
  void del(String path, boolean isFile) throws IOException {
    try (var fs = source.open(true)) {
      var p = fs.getPath(path);
      var a = Files.readAttributes(p, BasicFileAttributes.class);
      if (isFile && a.isDirectory()) {
        throw new IsDirectoryException(path);
      }
      Files.delete(p);
    }
  }

  void rename(String from, String to, boolean overwrite) throws IOException {
    try (var fs = source.open(true)) {
      var src = fs.getPath(from);
      var dst = fs.getPath(to);
      Files.readAttributes(src, BasicFileAttributes.class); // NoSuchFileException if missing
      // (names are case-insensitive: "a" -> "A" is the same file, not a conflict)
      if (Files.exists(dst) && !Files.isSameFile(src, dst)) {
        if (!overwrite || Files.isDirectory(dst)) {
          throw new AlreadyExistsException(to, Files.isDirectory(dst));
        }
        Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
      } else {
        Files.move(src, dst);
      }
    }
  }

  void setModificationTime(String path, long mtime) throws IOException {
    try (var fs = source.open(true)) {
      Files.setLastModifiedTime(fs.getPath(path), FileTime.from(mtime, TimeUnit.SECONDS));
    }
  }

  private static String normalize(String path) {
    return path == null || path.isEmpty() ? "/" : path;
  }

  private static String name(Path p) {
    var f = p.getFileName();
    return f == null ? "." : f.toString();
  }

  private static long mtime(BasicFileAttributes a) {
    return a.lastModifiedTime().toMillis() / 1000;
  }

  /** A get on a directory, or deleting a directory as a file. */
  static final class IsDirectoryException extends IOException {
    private static final long serialVersionUID = 1L;

    IsDirectoryException(String path) {
      super(path + " is a directory");
    }
  }

  /** The target exists (and may not be overwritten). */
  static final class AlreadyExistsException extends IOException {
    private static final long serialVersionUID = 1L;
    private final boolean directory;

    AlreadyExistsException(String path, boolean directory) {
      super(path);
      this.directory = directory;
    }

    boolean directory() {
      return directory;
    }
  }

  /** The worker cancelled a put (or its data source failed). */
  static final class CancelledException extends IOException {
    private static final long serialVersionUID = 1L;

    CancelledException() {
      super("cancelled");
    }
  }
}
