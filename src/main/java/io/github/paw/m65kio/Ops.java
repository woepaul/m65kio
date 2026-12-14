package io.github.paw.m65kio;

import io.github.paw.m65fs.cbm.FileType;
import io.github.paw.m65fs.cbm.nio.CbmFileAttributes;
import io.github.paw.m65fs.cbm.nio.CbmFileSystem;
import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.ReadableByteChannel;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.DosFileAttributeView;
import java.nio.file.attribute.DosFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * The KIO operations, written against NIO paths: on the card and inside disk images on it
 * ({@link CardLocator}), or inside disk images on this computer ({@link LocalImages}). What is
 * opened stays open between operations until {@link #release()} (the worker calls it after a
 * second without commands). Errors are exceptions; {@link Bridge} maps them to KIO errors.
 */
final class Ops {

  /** Block size for get: one data() call per block. */
  static final int BLOCK = 64 * 1024;

  private final Locator locator;

  Ops(CardSource source) {
    this(new CardLocator(source));
  }

  Ops(Locator locator) {
    this.locator = locator;
  }

  /** Closes what is open: the card session and a disk image (writing its changes). */
  void release() {
    locator.release();
  }

  /** Whether something is open (for tests). */
  boolean hasSession() {
    return locator.isOpen();
  }

  private Path resolve(String path, boolean write) throws IOException {
    return locator.resolve(normalize(path), write);
  }

  /**
   * The extra fields of the protocols ({@code m65.json} "ExtraNames"), in this order: for the top
   * folder of a disk image its disk name, ID and DOS type ({@code my games | mg | 3d}) and its
   * blocks free, which Dolphin's Information panel (F11) shows for the folder it is in when
   * nothing is selected. Not for the images in a card listing: that costs ~11 ms per image (a
   * folder of 68: 0.13 s -> 0.90 s), too slow for big folders (user, 2026-12-01). Local images in
   * normal folders get it from the KFileMetaData extractor ({@code cbm-extractor.cpp}).
   */
  static final List<String> EXTRAS = List.of("Disk", "Blocks free");

  /** {@link #EXTRAS} for the top folder of a disk image (open already: costs nothing), else null. */
  private static String[] extras(Path p, BasicFileAttributes a) {
    if (!inImage(p) || !a.isDirectory() || p.toAbsolutePath().normalize().getNameCount() != 0) {
      return null;
    }
    try {
      var root = p.toAbsolutePath().normalize();
      var header = Files.readAllLines(root.resolve(CbmFileSystem.HEADER));
      long free = Files.getFileStore(root).getUnallocatedSpace() / 254;  // m65fs: blocks free * 254 bytes
      return new String[] {String.join(" | ", header), Long.toString(free)};
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  /**
   * The MIME type of folders in disk images (the top level too), a kind of {@code
   * inode/directory} ({@code m65kio-mime.xml}): "m65: Reorder entries" is for these only.
   */
  static final String CBM_DIRECTORY = "inode/x-cbm-directory";

  private static boolean inImage(Path p) {
    return p.getFileSystem() instanceof CbmFileSystem;
  }

  /**
   * m65fs's text files in disk images that aren't files of the disk (not listed): {@code
   * /__HEADER__} (disk name, ID, DOS type) and {@code DIR/__ENTRY_SEQUENCE__} (the order of the
   * entries), which the dialogs read and write.
   */
  private static boolean isPseudo(Path p) {
    return inImage(p) && p.getFileName() != null
        && List.of(CbmFileSystem.HEADER, CbmFileSystem.ENTRY_SEQUENCE).contains(p.getFileName().toString());
  }

  void stat(String path, Sink sink) throws IOException {
    var view = View.of(normalize(path));
    if (view.isPresent()) {
      var p = resolve(view.get().file(), false);
      var a = attributes(p);
      byte[] text = show(view.get().view(), p, a);
      sink.statEntry(name(p) + view.get().view().suffix(), text.length, mtime(a), -1, false, null, "text/plain", null);
      return;
    }
    var p = resolve(path, false);
    var a = attributes(p);
    sink.statEntry(name(p), a.size(), mtime(a), position(p), a.isDirectory(), type(a), mime(p, a), extras(p, a));
  }

  /**
   * A file's position in its directory inside a disk image (1, 2, …), else -1: the "creation
   * time" of the entries there (CBM DOS has no times), so Dolphin's "Sort By → Created" shows
   * the directory order. The image is in memory, so counting costs nothing.
   */
  private static long position(Path p) throws IOException {
    if (!inImage(p) || p.getParent() == null || p.getFileName() == null) {
      return -1;
    }
    long i = 0;
    try (var s = Files.newDirectoryStream(p.getParent())) {
      for (var q : s) {
        i++;
        if (q.getFileName().equals(p.getFileName())) {
          return i;
        }
      }
    }
    return -1;  // (not listed: __HEADER__)
  }

  /** File {@code p} as text ({@link View}). */
  private static byte[] show(View view, Path p, BasicFileAttributes a) throws IOException {
    if (a.isDirectory()) {
      throw new IsDirectoryException(name(p));
    }
    if (a.size() > MAX_IMAGE_FILE) {
      throw new MessageException(name(p) + " is too large to edit as text");
    }
    return view.show(Files.readAllBytes(p), name(p));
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
    sink.listEntry(".", 0, mtime(self), -1, true, null, inImage(dir) ? CBM_DIRECTORY : null, extras(dir, self));
    long position = 0;  // in disk images the "creation time" (see position(Path))
    try (var s = Files.newDirectoryStream(dir)) {
      for (var p : s) {
        var a = attributes(p);
        sink.listEntry(p.getFileName().toString(), a.size(), mtime(a), inImage(p) ? ++position : -1, a.isDirectory(),
            type(a), mime(p, a), extras(p, a));
      }
    }
  }

  void get(String path, Sink sink) throws IOException {
    var view = View.of(normalize(path));
    if (view.isPresent()) {
      var p = resolve(view.get().file(), false);
      byte[] text = show(view.get().view(), p, attributes(p));
      sink.totalSize(text.length);
      sink.data(text, text.length);
      return;
    }
    var p = resolve(path, false);
    var a = Files.readAttributes(p, BasicFileAttributes.class);
    if (a.isDirectory()) {
      throw new IsDirectoryException(path);
    }
    locator.show("get " + name(p), inImage(p) ? -1 : a.size());
    sink.totalSize(a.size());
    var buf = new byte[BLOCK];
    try (var in = Files.newInputStream(p)) {
      int n;
      while ((n = in.readNBytes(buf, 0, buf.length)) > 0) {
        if (!sink.data(buf, n)) {
          throw new CancelledException();
        }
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
    var view = View.of(normalize(path));
    if (view.isPresent()) {  // the edited text: converted back into the file
      byte[] text = Channels.newInputStream(new SinkChannel(sink)).readAllBytes();
      var p = resolve(view.get().file(), true);
      byte[] original = Files.readAllBytes(p);
      show(view.get().view(), p, attributes(p));  // (a file that can be shown this way)
      Files.write(p, view.get().view().store(text, original, name(p)));
      return;
    }
    var p = target(resolve(path, true));
    replaceable(p, path, overwrite);
    locator.show("put " + name(p), -1);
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
      if (isPseudo(p)) {
        // the dialogs' saves: the image written (to the card) and the session free now, so that the
        // KIO clients the dialog then tells (Dolphin) list the change, not the old image
        locator.release();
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
   * reading and one writing, and the protocol allows one). Within the card: streamed (times and
   * attributes kept); within one image: {@code Files.copy}; between them (into, out of or between images,
   * one image is open at a time) through memory: files in images are small. Into an image under
   * the derived CBM name, as {@link #put}.
   *
   * @param mtime the modification time to set on the card (seconds), or negative
   * @param cancelled asked between blocks: a cancelled copy leaves the target as it was
   */
  void copy(String from, String to, boolean overwrite, long mtime, BooleanSupplier cancelled) throws IOException {
    var src = resolve(from, false);
    if (Files.isDirectory(src)) {
      throw new IsDirectoryException(from);
    }
    if (sameFileSystem(from, to)) {
      var dst = target(resolve(to, true));
      src = resolve(from, true);  // (the same session, now writable)
      replaceable(dst, to, overwrite);
      locator.show("copy " + name(src), inImage(src) ? -1 : 2 * Files.size(src));
      if (src.getFileSystem() instanceof Mega65FileSystem card && Files.size(src) > 0) {
        copyOnCard(card, src, dst, cancelled);
      } else if (overwrite) {
        Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
      } else {
        Files.copy(src, dst, StandardCopyOption.COPY_ATTRIBUTES);
      }
      return;
    }
    boolean intoImage = locator.intoSmallImage(normalize(to));
    if (intoImage && Files.size(src) > MAX_IMAGE_FILE) {
      throw new io.github.paw.m65fs.cbm.DiskFullException(from + " is too large for a disk image");
    }
    locator.show("copy " + name(src), -1);
    var data = Files.readAllBytes(src);
    if (cancelled.getAsBoolean()) {
      throw new CancelledException();
    }
    var dst = target(resolve(to, true));
    replaceable(dst, to, overwrite);
    locator.show("copy " + name(dst), -1);
    Files.write(dst, data);
    if (mtime >= 0 && !inImage(dst)) {
      Files.setLastModifiedTime(dst, FileTime.from(mtime, TimeUnit.SECONDS));
    }
  }

  /** {@code Files.copy} with the attributes, but it can be cancelled (KIO kills the worker after 5 s). */
  private static void copyOnCard(Mega65FileSystem card, Path src, Path dst, BooleanSupplier cancelled)
      throws IOException {
    if (Files.exists(dst) && Files.isSameFile(src, dst)) {
      return;
    }
    var a = Files.readAttributes(src, DosFileAttributes.class);
    try (var in = Files.newByteChannel(src)) {
      card.write(dst, new CancellableChannel(in, cancelled), a.size());
    }
    var view = Files.getFileAttributeView(dst, DosFileAttributeView.class);
    view.setTimes(a.lastModifiedTime(), a.lastAccessTime(), a.creationTime());
    if (a.isHidden()) {
      view.setHidden(true);
    }
    if (a.isSystem()) {
      view.setSystem(true);
    }
    if (a.isReadOnly()) {
      view.setReadOnly(true);
    }
  }

  private record CancellableChannel(ReadableByteChannel in, BooleanSupplier cancelled) implements ReadableByteChannel {
    @Override
    public int read(ByteBuffer dst) throws IOException {
      if (cancelled.getAsBoolean()) {
        throw new CancelledException();
      }
      if (dst.remaining() <= BLOCK) {
        return in.read(dst);
      }
      var part = dst.slice(dst.position(), BLOCK);
      int n = in.read(part);
      if (n > 0) {
        dst.position(dst.position() + n);
      }
      return n;
    }

    @Override
    public boolean isOpen() {
      return in.isOpen();
    }

    @Override
    public void close() throws IOException {
      in.close();
    }
  }

  /** Whether both paths are on the same file system (the card, or one disk image). */
  private boolean sameFileSystem(String a, String b) throws IOException {
    return locator.fileSystemKey(normalize(a)).equals(locator.fileSystemKey(normalize(b)));
  }

  /**
   * In a disk image: the derived CBM name for a file of another system ({@code game.prg} ->
   * {@code game}); {@code __HEADER__} and {@code __ENTRY_SEQUENCE__} stay themselves.
   */
  private static Path target(Path p) {
    if (inImage(p) && p.getFileName() != null && !isPseudo(p)) {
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
    locator.show("delete " + name(p), -1);
    Files.delete(p);
  }

  /**
   * Renames or moves within the card or within one disk image. Between them (into or out of an
   * image, or between two images) it is unsupported, and KIO copies and deletes instead.
   */
  void rename(String from, String to, boolean overwrite) throws IOException {
    if (!sameFileSystem(from, to)) {
      throw new UnsupportedOperationException("Move into or out of a disk image: copied instead");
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

  /** The attributes; inside a disk image with the CBM ones (file type, locked, closed). */
  private static BasicFileAttributes attributes(Path p) throws IOException {
    return inImage(p) ? Files.readAttributes(p, CbmFileAttributes.class)
        : Files.readAttributes(p, BasicFileAttributes.class);
  }

  /**
   * The MIME type of a BASIC program ({@link BasicView#MIME}) or SEQ file ({@link View.Text#MIME})
   * in a disk image, for the right-click entries; text/plain for {@link #isPseudo m65fs's text
   * files}; else null (KIO goes by the name). The image is in memory once listed (its sizes need
   * every sector), so looking at the programs costs nothing more. On the card {@code *.prg} files
   * cost one sector read each ({@link #cardPrgType}).
   */
  private static String mime(Path p, BasicFileAttributes a) throws IOException {
    if (isPseudo(p)) {
      return "text/plain";
    }
    if (!inImage(p) && a.isRegularFile()) {
      var pc = pcImageType(p, a);
      if (pc != null) {
        return pc;
      }
      var prg = cardPrgType(p, a);
      if (prg != null) {
        return prg;
      }
      var seq = cardSeqType(p, a);
      if (seq != null) {
        return seq;
      }
    }
    if (inImage(p) && a.isDirectory()) {
      return CBM_DIRECTORY;
    }
    if (a instanceof CbmFileAttributes c && c.fileType() == FileType.SEQ && !c.isDirectory()) {
      return View.Text.MIME;
    }
    if (a instanceof CbmFileAttributes c && c.fileType() == FileType.PRG && !c.isDirectory() && c.size() >= 0) {
      try {
        return BasicView.dialect(Files.readAllBytes(p)).isPresent() ? BasicView.MIME : null;
      } catch (IOException e) {
        return null;  // a broken file: no BASIC
      }
    }
    return null;
  }

  /**
   * {@link BasicView#MIME} for a {@code *.prg} file outside disk images that looks like BASIC by its
   * first sector (one read; {@link BasicView#looksLikeBasic}), else null (KIO goes by the name:
   * a CBM program). {@code m65kio-mime.xml} gives local files the type by their load address.
   */
  static String cardPrgType(Path p, BasicFileAttributes a) {
    if (!name(p).toLowerCase(java.util.Locale.ROOT).endsWith(".prg") || a.size() < 4) {
      return null;
    }
    var head = firstBytes(p, a);
    return head != null && BasicView.looksLikeBasic(head, a.size()) ? BasicView.MIME : null;
  }

  /**
   * {@link View.Text#MIME} for a file without an extension outside disk images that looks like
   * PETSCII text by its first sector (one read; {@link View.Text#looksLikePetscii}), such as a
   * text for the MEGA65's {@code TYPE}; else null (KIO decides).
   */
  static String cardSeqType(Path p, BasicFileAttributes a) {
    if (name(p).contains(".") || a.size() < 1) {
      return null;
    }
    var head = firstBytes(p, a);
    return head != null && View.Text.looksLikePetscii(head) ? View.Text.MIME : null;
  }

  /** The first sector of a file (fewer bytes if it is smaller), or null if it can't be read. */
  private static byte[] firstBytes(Path p, BasicFileAttributes a) {
    var head = java.nio.ByteBuffer.allocate((int) Math.min(512, a.size()));
    try (var ch = Files.newByteChannel(p)) {
      while (head.hasRemaining() && ch.read(head) > 0) {
        // (the first sector)
      }
    } catch (IOException | RuntimeException e) {
      return null;
    }
    return java.util.Arrays.copyOf(head.array(), head.position());
  }

  /**
   * PC hard disk images (FAT16 or FAT32, with or without an MBR), which "m65: Open hard disk image
   * as folder" opens; {@code m65kio-mime.xml} gives local files this type by the same test.
   */
  static final String PC_HDD_IMAGE = "application/x-pc-hdd-image";

  /** PC floppy images (FAT12), which "m65: Open floppy image as folder" opens. */
  static final String PC_FLOPPY_IMAGE = "application/x-pc-floppy-image";

  /** Partition types of a FAT16 or FAT32 first partition. */
  private static final java.util.Set<Integer> FAT_PARTITIONS = java.util.Set.of(0x04, 0x06, 0x0e, 0x0b, 0x0c);

  /**
   * The type of a {@code *.img} or {@code *.hdd} file that is a PC hard disk or floppy image, by
   * its first sector (one sector read per such file on the card); null for other images.
   */
  static String pcImageType(Path p, BasicFileAttributes a) {
    var name = name(p).toLowerCase(java.util.Locale.ROOT);
    if (!(name.endsWith(".img") || name.endsWith(".hdd")) || a.size() < 512) {
      return null;
    }
    var sector = java.nio.ByteBuffer.allocate(512);
    try (var ch = Files.newByteChannel(p)) {
      while (sector.hasRemaining() && ch.read(sector) > 0) {
        // (the whole first sector)
      }
    } catch (IOException | RuntimeException e) {
      return null;
    }
    return pcImageType(sector.array());
  }

  /**
   * The test of {@link #pcImageType} on a first sector (as the magic in {@code m65kio-mime.xml}):
   * a floppy first (its boot code could look like a partition table), else a hard disk, else null.
   */
  static String pcImageType(byte[] s) {
    if (s.length < 512 || (s[510] & 0xff) != 0x55 || (s[511] & 0xff) != 0xaa) {
      return null;
    }
    var ascii = java.nio.charset.StandardCharsets.US_ASCII;
    if (new String(s, 54, 5, ascii).equals("FAT12")) {
      return PC_FLOPPY_IMAGE;
    }
    return new String(s, 54, 5, ascii).equals("FAT16") || new String(s, 82, 5, ascii).equals("FAT32")
        || FAT_PARTITIONS.contains(s[450] & 0xff) ? PC_HDD_IMAGE : null;
  }

  /** A file's CBM type as {@code m65.ls -l} shows it ({@code PRG}, {@code SEQ<} locked, {@code PRG*} unclosed), else null. */
  private static String type(BasicFileAttributes a) {
    if (a instanceof CbmFileAttributes c && !c.isDirectory() && c.fileType() != null) {
      return c.fileType() + (c.isLocked() ? "<" : "") + (c.isClosed() ? "" : "*");
    }
    return null;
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

  /** The job was cancelled (or a put's data source failed). */
  static final class CancelledException extends IOException {
    private static final long serialVersionUID = 1L;

    CancelledException() {
      super("cancelled");
    }
  }
}
