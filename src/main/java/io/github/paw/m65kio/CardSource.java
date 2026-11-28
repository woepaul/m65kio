package io.github.paw.m65kio;

import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Opens the card for one operation (one session with the MEGA65's helper, or an image file). */
@FunctionalInterface
interface CardSource {

  Mega65FileSystem open() throws IOException;

  /**
   * As the m65 tools: {@code M65_IMAGE} (an SD card image file), else the MEGA65 at
   * {@code M65_TARGET} or the address the tools remember ({@code ~/.cache/m65fs/target}).
   * Read-only; the helper keeps running after the operation (next session about 40 ms).
   */
  static CardSource fromEnvironment() {
    return () -> {
      Map<String, Object> env = new HashMap<>();
      env.put("readOnly", true);
      env.put("quitOnClose", false);
      String image = System.getenv("M65_IMAGE");
      if (image != null && !image.isBlank()) {
        return Mega65FileSystem.openImage(Path.of(image), env);
      }
      // TODO: m65fs library API for finding the MEGA65 (NOTES.md, "Needed from m65fs"):
      // check the remembered address, discover and remember.
      String target = System.getenv("M65_TARGET");
      if (target == null || target.isBlank()) {
        target = rememberedTarget();
      }
      if (target == null) {
        throw new IOException("no known MEGA65 address: run m65.discover once, or set M65_TARGET");
      }
      env.put("target", target);
      return (Mega65FileSystem) FileSystems.newFileSystem(URI.create("mega65://auto/"), env);
    };
  }

  private static String rememberedTarget() throws IOException {
    String xdg = System.getenv("XDG_CACHE_HOME");
    Path cache = (xdg == null || xdg.isBlank()
        ? Path.of(System.getProperty("user.home"), ".cache") : Path.of(xdg))
        .resolve("m65fs").resolve("target");
    if (!Files.isRegularFile(cache)) {
      return null;
    }
    String t = Files.readString(cache).strip();
    return t.isEmpty() ? null : t;
  }
}
