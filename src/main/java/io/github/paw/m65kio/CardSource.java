package io.github.paw.m65kio;

import io.github.paw.m65fs.nio.Mega65FileSystem;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Opens the card for one operation (a session with the MEGA65, or an image file). */
@FunctionalInterface
interface CardSource {

  /** @param write whether the operation changes the card (otherwise the session is read-only) */
  Mega65FileSystem open(boolean write) throws IOException;

  /**
   * As the m65 tools: {@code M65_IMAGE} (an SD card image file), else the MEGA65
   * ({@link Machine}: {@code M65_TARGET}, the remembered address, or discovery), sharing
   * the remembered address with the tools. The program on the MEGA65 is paused while the session
   * is open.
   */
  static CardSource fromEnvironment() {
    return new CardSource() {
      private Machine machine;  // not before the first operation: System.getenv() at run time

      @Override
      public Mega65FileSystem open(boolean write) throws IOException {
        var image = System.getenv("M65_IMAGE");
        if (image != null && !image.isBlank()) {
          return Mega65FileSystem.openImage(Path.of(image), options(write));
        }
        if (machine == null) {
          machine = new Machine(Machine.network(System.getenv()));
        }
        return machine.open(options(write));
      }
    };
  }

  /**
   * {@code formatEmptyImages}: a new, empty {@code *.d64}/{@code *.d71}/{@code *.d81} becomes an
   * empty disk image (Dolphin's "Create New > Empty File" is always empty).
   */
  private static Map<String, Object> options(boolean write) {
    return new HashMap<>(Map.of("readOnly", !write, "formatEmptyImages", true));
  }
}
