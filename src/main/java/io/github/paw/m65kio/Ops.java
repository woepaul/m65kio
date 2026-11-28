package io.github.paw.m65kio;

import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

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
    try (Mega65FileSystem fs = source.open()) {
      Path p = fs.getPath(normalize(path));
      BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
      sink.statEntry(name(p), a.size(), mtime(a), a.isDirectory());
    }
  }

  void listDir(String path, Sink sink) throws IOException {
    try (Mega65FileSystem fs = source.open()) {
      Path dir = fs.getPath(normalize(path));
      if (!Files.isDirectory(dir)) {
        Files.readAttributes(dir, BasicFileAttributes.class); // NoSuchFileException if missing
        throw new NotDirectoryException(path);
      }
      try (DirectoryStream<Path> s = Files.newDirectoryStream(dir)) {
        for (Path p : s) {
          BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
          sink.listEntry(p.getFileName().toString(), a.size(), mtime(a), a.isDirectory());
        }
      }
    }
  }

  void get(String path, Sink sink) throws IOException {
    try (Mega65FileSystem fs = source.open()) {
      Path p = fs.getPath(normalize(path));
      BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
      if (a.isDirectory()) {
        throw new IsDirectoryException(path);
      }
      sink.totalSize(a.size());
      byte[] buf = new byte[BLOCK];
      try (InputStream in = Files.newInputStream(p)) {
        int n;
        while ((n = in.readNBytes(buf, 0, buf.length)) > 0) {
          sink.data(buf, n);
        }
      }
    }
  }

  private static String normalize(String path) {
    return path == null || path.isEmpty() ? "/" : path;
  }

  private static String name(Path p) {
    Path f = p.getFileName();
    return f == null ? "." : f.toString();
  }

  private static long mtime(BasicFileAttributes a) {
    return a.lastModifiedTime().toMillis() / 1000;
  }

  /** A get on a directory. */
  static final class IsDirectoryException extends IOException {
    private static final long serialVersionUID = 1L;

    IsDirectoryException(String path) {
      super(path + " is a directory");
    }
  }
}
