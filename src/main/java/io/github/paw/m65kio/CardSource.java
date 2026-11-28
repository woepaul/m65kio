package io.github.paw.m65kio;

import io.github.paw.m65fs.nio.Mega65FileSystem;
import io.github.paw.m65fs.remotesd.Mega65BusyException;
import io.github.paw.m65fs.remotesd.Mega65Finder;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Opens the card for one operation (one session with the MEGA65's helper, or an image file). */
@FunctionalInterface
interface CardSource {

  Mega65FileSystem open() throws IOException;

  /**
   * As the m65 tools: {@code M65_IMAGE} (an SD card image file), else the MEGA65 that
   * {@link Mega65Finder} finds ({@code M65_TARGET}, the remembered address, or discovery),
   * sharing the remembered address with the tools. Read-only; the helper keeps running after
   * the operation (next session about 40 ms).
   */
  static CardSource fromEnvironment() {
    return () -> {
      var image = System.getenv("M65_IMAGE");
      if (image != null && !image.isBlank()) {
        return Mega65FileSystem.openImage(Path.of(image), options());
      }
      return Machine.open(System.getenv());
    };
  }

  private static Map<String, Object> options() {
    return new HashMap<>(Map.of("readOnly", true, "quitOnClose", false));
  }

  /**
   * The MEGA65's address, found once per worker process: the first operation checks the
   * remembered address (a few ms) or discovers (up to 3 s), later ones use it directly. If
   * opening fails at that address (the MEGA65 got a new one, or another interface), it is
   * discovered again, once.
   */
  final class Machine {
    private static String target;

    private Machine() {}

    static synchronized Mega65FileSystem open(Map<String, String> env) throws IOException {
      boolean fresh = target == null;
      if (fresh) {
        target = Mega65Finder.find(env);
      }
      try {
        return open(target);
      } catch (Mega65BusyException e) {
        throw e;  // it is there, just busy
      } catch (IOException e) {
        if (Mega65Finder.isExplicit(env)) {
          throw e;
        }
        var found = Mega65Finder.discoverAndRemember(env);
        if (fresh && found.equals(target)) {
          throw e;  // just found there: no point in trying again
        }
        target = found;
        return open(target);
      }
    }

    private static Mega65FileSystem open(String target) throws IOException {
      var env = options();
      env.put("target", target);
      return (Mega65FileSystem) FileSystems.newFileSystem(URI.create("mega65://auto/"), env);
    }
  }
}
