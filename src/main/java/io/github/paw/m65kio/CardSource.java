package io.github.paw.m65kio;

import io.github.paw.m65fs.nio.Mega65FileSystem;
import io.github.paw.m65fs.transport.Mega65Finder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/** Opens the card for one operation (a session with the MEGA65, or an image file). */
@FunctionalInterface
interface CardSource {

  /** @param write whether the operation changes the card (otherwise the session is read-only) */
  Mega65FileSystem open(boolean write) throws IOException;

  /**
   * The MAC address of the MEGA65 that {@code m65:/} (no host) found, as {@code m65://MAC/}
   * takes it; empty before an operation found it, with {@code M65_IMAGE}, or for an address not
   * derived from a MAC.
   */
  default String foundMachine() {
    return "";
  }

  /**
   * As the m65 tools: {@code M65_IMAGE} (an SD card image file), else the MEGA65
   * ({@link Machine}: {@code M65_TARGET}, the remembered address, or discovery), sharing
   * the remembered address with the tools. With a host ({@code m65://e2-7a-02-ff-86-e4/}, for
   * several MEGA65s on one network) the MEGA65 with that MAC address instead. The program on the
   * MEGA65 is paused while the session is open.
   *
   * @param host the URL's host at the time of the operation: empty, or a MAC address
   */
  static CardSource fromEnvironment(Supplier<String> host) {
    return new CardSource() {
      // not before the first operation: System.getenv() at run time; one per host ("": m65:/)
      private final Map<String, Machine> machines = new HashMap<>();

      @Override
      public Mega65FileSystem open(boolean write) throws IOException {
        var image = System.getenv("M65_IMAGE");
        if (image != null && !image.isBlank()) {
          return Mega65FileSystem.openImage(Path.of(image), options(write));
        }
        var h = host.get();
        var machine = machines.get(h);
        if (machine == null) {
          try {
            machine = new Machine(h.isEmpty() ? Machine.network(System.getenv())
                : Machine.network(h, System.getenv()));
          } catch (IllegalArgumentException e) {
            throw new MessageException("m65://" + h + "/: the host must be the MEGA65's MAC address,"
                + " e.g. m65://e2-7a-02-ff-86-e4/ (or m65:/ for the one the m65 tools use)");
          }
          machines.put(h, machine);
        }
        return machine.open(options(write));
      }

      @Override
      public String foundMachine() {
        var image = System.getenv("M65_IMAGE");
        var machine = machines.get("");
        var target = machine == null || (image != null && !image.isBlank()) ? null : machine.target();
        if (target == null) {
          return "";
        }
        try {
          return Mega65Finder.macOf(target);
        } catch (IllegalArgumentException e) {
          return "";
        }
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
