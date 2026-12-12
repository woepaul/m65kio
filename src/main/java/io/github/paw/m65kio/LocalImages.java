package io.github.paw.m65kio;

import io.github.paw.m65fs.cbm.EmptyImage;
import io.github.paw.m65fs.cbm.nio.CbmFileSystemProvider;
import io.github.paw.m65fs.cbm.nio.ImagePath;
import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.spi.FileSystemProvider;
import java.util.Map;

/**
 * {@code d64:}, {@code d71:}, {@code d81:}, {@code d80:}, {@code d82:} paths: disk images on this
 * computer, no MEGA65 involved, opened by the menu entry "m65: Open disk image as folder" as
 * {@code d81:/home/x.d81}; Dolphin builds the folders inside as {@code d81:/home/x.d81/sub}: the
 * image is the first path component that is a regular file, as for KDE's archive workers. An
 * empty file is formatted as an empty image first. m65fs's {@code /home/x.d81:/sub} works too. A path
 * that leads into no image is a {@link NotInImageException} (the worker redirects to
 * {@code file:}). The image last used stays open until {@link #release()}; its changes are
 * written to the file then. A local file whose name is no disk image's ({@code d81:/home/x.prg}) is
 * the file itself, so that its text views work ({@code d81:/home/x.prg.__BASIC__}).
 *
 * <p>{@code hdd:} paths: PC hard disk images ({@code *.img}, {@code *.hdd}, FAT16 or FAT32, such
 * as the z486 core's), {@code hdd:/home/x.img/GAMES}, opened by "m65: Open hard disk image as
 * folder" through m65fs's FAT code, read and written in place (never copied as a whole).
 */
final class LocalImages implements Locator {

  /** The KIO protocol whose paths lead into PC hard disk images. */
  static final String HDD = "hdd";

  private final CbmFileSystemProvider provider;  // (null for hdd:)
  private FileSystem image;
  private Path imageFile;
  private boolean imageWritable;
  /** The image file's time and size when opened or last written here: another changed it if they differ. */
  private Stamp imageStamp;

  private record Stamp(java.nio.file.attribute.FileTime time, long size) {
    static Stamp of(Path file) throws IOException {
      return new Stamp(Files.getLastModifiedTime(file), Files.size(file));
    }
  }

  /** @param protocol the KIO protocol, the scheme of m65fs's provider ({@code d81} ...) */
  LocalImages(String protocol) {
    this.provider = protocol.equalsIgnoreCase(HDD) ? null : FileSystemProvider.installedProviders().stream()
        .filter(p -> p instanceof CbmFileSystemProvider && p.getScheme().equalsIgnoreCase(protocol))
        .map(p -> (CbmFileSystemProvider) p)
        .findFirst()
        .orElseThrow(() -> new FileSystemNotFoundException("No m65fs disk image provider for " + protocol));
  }

  /** The image file and the path inside it. */
  private record Split(Path image, String inner) {}

  private static final java.util.regex.Pattern HDD_COLON = java.util.regex.Pattern.compile("(?i)^(.*\\.(?:img|hdd)):(.*)$");

  private static Split split(String path) throws IOException {
    var withColon = ImagePath.of(path);
    if (withColon.isPresent()) {
      return new Split(Path.of(withColon.get().image()), withColon.get().innerPath());
    }
    var hdd = HDD_COLON.matcher(path);  // /home/x.img:/GAMES
    if (hdd.matches()) {
      var inner = hdd.group(2);
      return new Split(Path.of(hdd.group(1)), inner.startsWith("/") ? inner : "/" + inner);
    }
    var p = Path.of(path).toAbsolutePath().normalize();
    for (int n = 1; n <= p.getNameCount(); n++) {
      var prefix = p.getRoot().resolve(p.subpath(0, n));
      if (Files.isRegularFile(prefix)) {
        var inner = n == p.getNameCount() ? "/" : "/" + p.subpath(n, p.getNameCount()).toString();
        return new Split(prefix, inner);
      }
      if (!Files.isDirectory(prefix)) {
        break;
      }
    }
    throw new NotInImageException(path);
  }

  @Override
  public Path resolve(String path, boolean write) throws IOException {
    var s = split(path);
    var file = s.image().toRealPath();
    if (s.inner().equals("/") && !isImageName(file.getFileName().toString())) {
      // a plain local file (no disk image name), e.g. d81:/home/x.prg for the text views of
      // local programs and SEQ files: d81:/home/x.prg.__BASIC__ ("m65: Edit as BASIC text")
      return file;
    }
    // reopened if another program changed the file meanwhile (another worker: the reorder dialog,
    // or this worker's own last write, which costs a reread of a local file)
    if (image == null || !file.equals(imageFile) || (write && !imageWritable) || !Stamp.of(file).equals(imageStamp)) {
      release();
      if (provider == null) {
        image = Mega65FileSystem.openImage(file, Map.of("readOnly", !write));
      } else {
        formatIfEmpty(file);
        try {
          image = provider.newFileSystem(file, Map.of("readOnly", !write));
        } catch (UnsupportedOperationException e) {
          throw new IOException(file + ": not a " + provider.getScheme() + " disk image (" + e.getMessage() + ")", e);
        }
      }
      imageFile = file;
      imageWritable = write;
      imageStamp = Stamp.of(file);
    }
    return image.getPath(s.inner());
  }

  /** Whether a file name is that of an image this protocol opens. */
  private boolean isImageName(String name) {
    if (provider == null) {
      var n = name.toLowerCase(java.util.Locale.ROOT);
      return n.endsWith(".img") || n.endsWith(".hdd");
    }
    return EmptyImage.formatFor(name).isPresent();
  }

  /** Commodore disk images only: their files are small. */
  @Override
  public boolean intoSmallImage(String path) throws IOException {
    return provider != null && !fileSystemKey(path).isEmpty();
  }

  /**
   * An empty file named {@code *.d64}, {@code *.d71}, {@code *.d81}, {@code *.d80} or {@code *.d82}
   * becomes an empty disk image (as m65fs's {@code formatEmptyImages} does on the card), so a new
   * empty file can be opened as a folder. Files with content are never touched.
   */
  private static void formatIfEmpty(Path file) throws IOException {
    if (Files.size(file) == 0) {
      var format = EmptyImage.formatFor(file.getFileName().toString());
      if (format.isPresent()) {
        Files.write(file, EmptyImage.create(format.get()), StandardOpenOption.WRITE);
      }
    }
  }

  @Override
  public String fileSystemKey(String path) throws IOException {
    return split(path).image().toRealPath().toString();
  }

  @Override
  public void release() {
    if (image != null) {
      var i = image;
      image = null;
      imageFile = null;
      try {
        i.close();
      } catch (IOException _) {
        // the changes could not be written; the file keeps its old content
      }
    }
  }

  @Override
  public boolean isOpen() {
    return image != null;
  }

  /** The path leads into no disk image (e.g. {@code d81:/home}, going up from an image). */
  static final class NotInImageException extends IOException {
    private static final long serialVersionUID = 1L;

    NotInImageException(String path) {
      super(path);
    }
  }
}
