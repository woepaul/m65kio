package io.github.paw.m65kio;

import io.github.paw.m65fs.cbm.nio.CbmFileSystem;
import io.github.paw.m65fs.cbm.nio.CbmFileSystemProvider;
import io.github.paw.m65fs.cbm.nio.ImagePath;
import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.ReadableByteChannel;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * The KIO operations on the card, written against NIO paths, also inside disk images on the
 * card ({@code /GAMES/x.d81:/intro}, m65fs's {@link ImagePath} syntax).
 *
 * <p>The session (the open card file system, with its directory and FAT caches) stays open
 * between operations, until {@link #release()}: the worker releases it after a second without
 * commands, so the MEGA65's helper is free again for other clients (the m65 tools) soon, while
 * a burst of operations (Dolphin stats the whole path on every drag event, KIO copies or deletes
 * a folder file by file) shares one session. The disk image last used stays open with it: a
 * changed image is written back to the card when it is closed, so once per burst, not once per
 * file. Errors are exceptions; {@link Bridge} maps them to KIO errors.
 */
final class Ops {

  /** Block size for get: one data() call per block. */
  static final int BLOCK = 64 * 1024;

  private final CardSource source;
  private Mega65FileSystem session;
  private boolean writable;

  /** The disk image open on the card (or null), its card file's identity, and whether writable. */
  private CbmFileSystem image;
  private String imageKey;
  private boolean imageWritable;

  Ops(CardSource source) {
    this.source = source;
  }

  /** The open session, opened (or reopened writable) if needed. */
  private Mega65FileSystem session(boolean write) throws IOException {
    if (session != null && session.isOpen() && (writable || !write)) {
      return session;
    }
    release();
    session = source.open(write);
    writable = write;
    return session;
  }

  /**
   * Closes the session, if one is open (the helper keeps running for the next one); a disk image
   * open on it first, which writes its changes to the card.
   */
  void release() {
    try {
      closeImage();
    } catch (IOException _) {
      // the image's changes could not be written; the card keeps the old image
    } finally {
      if (session != null) {
        try {
          session.close();
        } catch (IOException _) {
          // the next operation opens a new one
        }
        session = null;
      }
    }
  }

  /** Closes the open disk image, writing its changes to the card. */
  private void closeImage() throws IOException {
    if (image != null) {
      var i = image;
      image = null;
      imageKey = null;
      i.close();
    }
  }

  /** Whether a session is open (for tests). */
  boolean hasSession() {
    return session != null && session.isOpen();
  }

  /**
   * The path a KIO path names: on the card, or inside a disk image on the card (opened, or
   * reused if it is the one open). A card operation that could see or change the open image as a
   * file (any write, or a read of the image file itself) closes it first, so its changes are on
   * the card.
   */
  private Path resolve(String path, boolean write) throws IOException {
    var card = session(write);
    var inImage = ImagePath.of(normalize(path));
    if (inImage.isEmpty()) {
      var p = card.getPath(normalize(path));
      if (image != null && (write || isImageFile(p))) {
        closeImage();
      }
      return p;
    }
    var file = card.getPath(inImage.get().image());
    var key = key(file);
    if (image == null || !key.equals(imageKey) || (write && !imageWritable)) {
      closeImage();
      var channel = write ? Files.newByteChannel(file, StandardOpenOption.READ, StandardOpenOption.WRITE)
          : Files.newByteChannel(file, StandardOpenOption.READ);
      try {
        image = CbmFileSystemProvider.newFileSystem(channel, Map.of("readOnly", !write));
      } catch (IOException | RuntimeException e) {
        channel.close();
        throw e;
      }
      imageKey = key;
      imageWritable = write;
    }
    return image.getPath(inImage.get().innerPath());
  }

  private boolean isImageFile(Path cardPath) throws IOException {
    return Files.exists(cardPath) && key(cardPath).equals(imageKey);
  }

  /** A card file's identity: its path as stored (names on the card are case-insensitive). */
  private static String key(Path cardPath) throws IOException {
    return lower(cardPath.toRealPath().toString());
  }

  private static boolean inImage(Path p) {
    return p.getFileSystem() instanceof CbmFileSystem;
  }

  void stat(String path, Sink sink) throws IOException {
    var p = resolve(path, false);
    var a = Files.readAttributes(p, BasicFileAttributes.class);
    sink.statEntry(name(p), a.size(), mtime(a), a.isDirectory());
  }

  void listDir(String path, Sink sink) throws IOException {
    var dir = resolve(path, false);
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

  void get(String path, Sink sink) throws IOException {
    var p = resolve(path, false);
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

  /**
   * Receives a file from the worker and writes it as it arrives. On the card: m65fs's streaming
   * write (size unknown: KIO doesn't tell); KIO's copy hands over the next block only when the
   * previous one is taken, and shows the progress of that, so the bar follows the real transfer.
   * Into a disk image: under the CBM name m65fs derives from the file name ({@code game.prg}
   * becomes the PRG file {@code game}), as {@code m65.cp} does. A cancelled job (or failing
   * source) leaves the card as it was.
   *
   * @param mtime the file's modification time to set (seconds), or a negative number for now
   */
  void put(String path, boolean overwrite, long mtime, Sink sink) throws IOException {
    var p = target(resolve(path, true));
    replaceable(p, path, overwrite);
    if (p.getFileSystem() instanceof Mega65FileSystem card) {
      card.write(p, new SinkChannel(sink), -1);
      if (mtime >= 0) {
        Files.setLastModifiedTime(p, FileTime.from(mtime, TimeUnit.SECONDS));
      }
    } else {
      // disk images hold no times
      try (var out = Files.newOutputStream(p)) {
        Channels.newInputStream(new SinkChannel(sink)).transferTo(out);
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

  /** The largest file that fits into any disk image (D82, 2 MB); larger ones aren't read. */
  static final long MAX_IMAGE_FILE = 2_100_000;

  /**
   * Copies a file within the worker (KIO would otherwise need two m65: workers at once, one
   * reading and one writing, and the protocol allows one). Within the card or within one image:
   * {@code Files.copy} (times kept on the card); between them (into, out of or between images,
   * one image is open at a time) through memory: files in images are small. Into an image under
   * the derived CBM name, as {@link #put}.
   *
   * @param mtime the modification time to set on the card (seconds), or negative
   */
  void copy(String from, String to, boolean overwrite, long mtime) throws IOException {
    var src = resolve(from, false);
    if (Files.isDirectory(src)) {
      throw new IsDirectoryException(from);
    }
    if (sameFileSystem(from, to)) {
      var dst = target(resolve(to, true));
      src = resolve(from, true);  // (the same session, now writable)
      replaceable(dst, to, overwrite);
      if (overwrite) {
        Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
      } else {
        Files.copy(src, dst, StandardCopyOption.COPY_ATTRIBUTES);
      }
      return;
    }
    if (ImagePath.of(normalize(to)).isPresent() && Files.size(src) > MAX_IMAGE_FILE) {
      throw new io.github.paw.m65fs.cbm.DiskFullException(from + " is too large for a disk image");
    }
    var data = Files.readAllBytes(src);
    var dst = target(resolve(to, true));
    replaceable(dst, to, overwrite);
    Files.write(dst, data);
    if (mtime >= 0 && !inImage(dst)) {
      Files.setLastModifiedTime(dst, FileTime.from(mtime, TimeUnit.SECONDS));
    }
  }

  /** Whether both paths are on the card, or in the same disk image. */
  private static boolean sameFileSystem(String a, String b) {
    return ImagePath.of(normalize(a)).map(i -> lower(i.image()))
        .equals(ImagePath.of(normalize(b)).map(i -> lower(i.image())));
  }

  /** In a disk image: the derived CBM name for a file of another system ({@code game.prg} -> {@code game}). */
  private static Path target(Path p) {
    if (inImage(p) && p.getFileName() != null) {
      return p.resolveSibling(((CbmFileSystem) p.getFileSystem()).deriveName(p.getFileName().toString()).name());
    }
    return p;
  }

  private static void replaceable(Path dst, String to, boolean overwrite) throws IOException {
    if (Files.exists(dst) && (Files.isDirectory(dst) || !overwrite)) {
      throw new AlreadyExistsException(to, Files.isDirectory(dst));
    }
  }

  void mkdir(String path) throws IOException {
    var p = resolve(path, true);
    if (Files.exists(p)) {
      throw new AlreadyExistsException(path, Files.isDirectory(p));
    }
    Files.createDirectory(p);
  }

  /** Deletes a file, or an empty directory (KIO deletes the contents first). */
  void del(String path, boolean isFile) throws IOException {
    var p = resolve(path, true);
    var a = Files.readAttributes(p, BasicFileAttributes.class);
    if (isFile && a.isDirectory()) {
      throw new IsDirectoryException(path);
    }
    Files.delete(p);
  }

  /**
   * Renames or moves within the card or within one disk image. Between them (into or out of an
   * image, or between two images) it is unsupported, and KIO copies and deletes instead.
   */
  void rename(String from, String to, boolean overwrite) throws IOException {
    if (!sameFileSystem(from, to)) {
      throw new UnsupportedOperationException("move into or out of a disk image: copied instead");
    }
    var src = resolve(from, true);
    var dst = resolve(to, true);
    Files.readAttributes(src, BasicFileAttributes.class); // NoSuchFileException if missing
    // (card names are case-insensitive: "a" -> "A" is the same file, not a conflict)
    if (Files.exists(dst) && !Files.isSameFile(src, dst)) {
      if (!overwrite || Files.isDirectory(dst)) {
        throw new AlreadyExistsException(to, Files.isDirectory(dst));
      }
      Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
    } else {
      Files.move(src, dst);
    }
  }

  void setModificationTime(String path, long mtime) throws IOException {
    var p = resolve(path, true);
    if (!inImage(p)) { // disk images hold no times
      Files.setLastModifiedTime(p, FileTime.from(mtime, TimeUnit.SECONDS));
    }
  }

  private static String lower(String s) {
    return s.toLowerCase(Locale.ROOT);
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
