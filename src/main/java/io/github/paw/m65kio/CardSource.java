package io.github.paw.m65kio;

import io.github.paw.m65fs.nio.Mega65FileSystem;
import io.github.paw.m65fs.remotesd.Mega65BusyException;
import io.github.paw.m65fs.remotesd.Mega65Finder;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/** Opens the card for one operation (one session with the MEGA65's helper, or an image file). */
@FunctionalInterface
interface CardSource {

  /** @param write whether the operation changes the card (otherwise the session is read-only) */
  Mega65FileSystem open(boolean write) throws IOException;

  /**
   * As the m65 tools: {@code M65_IMAGE} (an SD card image file), else the MEGA65 that
   * {@link Mega65Finder} finds ({@code M65_TARGET}, the remembered address, or discovery),
   * sharing the remembered address with the tools. The helper keeps running after the
   * operation (next session about 40 ms).
   */
  static CardSource fromEnvironment() {
    return write -> {
      var image = System.getenv("M65_IMAGE");
      if (image != null && !image.isBlank()) {
        return Mega65FileSystem.openImage(Path.of(image), options(write));
      }
      return Machine.open(System.getenv(), write);
    };
  }

  /**
   * {@code formatEmptyImages}: a new, empty {@code *.d64}/{@code *.d71}/{@code *.d81} becomes an
   * empty disk image (Dolphin's "Create New > Empty File" is always empty).
   */
  private static Map<String, Object> options(boolean write) {
    return new HashMap<>(Map.of("readOnly", !write, "quitOnClose", false, "formatEmptyImages", true));
  }

  /**
   * The MEGA65's address, found once per worker process: the first operation checks the
   * remembered address (a few ms) or discovers (up to 3 s), later ones use it directly. If
   * opening fails at that address (the MEGA65 got a new one, or another interface), it is
   * discovered again, once. While another session of this computer runs (an m65 tool, another
   * worker: "busy 1"), opening waits for it, up to {@link #BUSY_WAIT}.
   */
  final class Machine {
    static final Duration BUSY_WAIT = Duration.ofSeconds(10);
    private static final long BUSY_RETRY_MS = 100;
    private static String target;

    private Machine() {}

    static synchronized Mega65FileSystem open(Map<String, String> env, boolean write) throws IOException {
      boolean fresh = target == null;
      if (fresh) {
        target = Mega65Finder.find(env);
      }
      try {
        return openWaiting(target, write);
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
        return openWaiting(target, write);
      }
    }

    private static Mega65FileSystem openWaiting(String target, boolean write) throws IOException {
      long deadline = System.nanoTime() + BUSY_WAIT.toNanos();
      while (true) {
        try {
          var env = options(write);
          env.put("target", target);
          return (Mega65FileSystem) FileSystems.newFileSystem(URI.create("mega65://auto/"), env);
        } catch (Mega65BusyException e) {
          if (e.status() != 1 || System.nanoTime() > deadline) {
            throw e;
          }
          try {
            Thread.sleep(BUSY_RETRY_MS);
          } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw e;
          }
        }
      }
    }
  }
}
