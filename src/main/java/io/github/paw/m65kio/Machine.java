package io.github.paw.m65kio;

import io.github.paw.m65fs.hyppo.HyppoSession;
import io.github.paw.m65fs.nio.Mega65FileSystem;
import io.github.paw.m65fs.transport.Mega65BusyException;
import io.github.paw.m65fs.transport.Mega65Finder;
import io.github.paw.m65fs.transport.Mega65Locator;
import io.github.paw.m65fs.transport.Target;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystems;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * The MEGA65, found once per worker process: the first operation checks the remembered address
 * (a few ms) or discovers it, later ones use it directly. If opening fails at that address (remote
 * mode is off, the MEGA65 got a new address, or another interface), it is searched for again, once.
 * While another session of this computer runs (an m65 tool, another worker), m65fs makes opening
 * wait for it (up to 10 s).
 *
 * <p>Remote mode is never switched on from here: SHIFT+£ over the network reaches every MEGA65 on
 * it and toggles each one, so waking one would switch the others off. With DIP switch 2 on,
 * press SHIFT+£ on the machine or run {@code m65.listen}, after every reset.
 */
final class Machine {

  /** The network side, replaced in tests. */
  interface Net {
    /** {@code M65_TARGET}, or null. */
    String explicit();

    /** The remembered address, not checked. */
    Optional<String> remembered();

    /** Whether the MEGA65 answers at a remembered address. */
    boolean answers(String target) throws IOException;

    /** Waits for the beacon and remembers the address. */
    String discover() throws IOException;

    Mega65FileSystem open(String target, Map<String, Object> options) throws IOException;

    long nanoTime();
  }

  private final Net net;
  private String target;

  Machine(Net net) {
    this.net = net;
  }

  /** The MEGA65's address ({@code fe80::…%if}) once an operation found it, else null. */
  synchronized String target() {
    return target;
  }

  synchronized Mega65FileSystem open(Map<String, Object> options) throws IOException {
    boolean explicit = net.explicit() != null;
    boolean fresh = target == null;
    if (fresh) {
      target = explicit ? net.explicit() : find();
    }
    try {
      return net.open(target, options);
    } catch (Mega65BusyException e) {
      throw e;  // it is there: no point in searching
    } catch (IOException e) {
      if (explicit) {
        throw e;
      }
      var found = net.discover();
      if (fresh && found.equals(target)) {
        throw e;  // just found there: no point in trying again
      }
      target = found;
      return net.open(target, options);
    }
  }

  private String find() throws IOException {
    var remembered = net.remembered();
    return remembered.isPresent() && net.answers(remembered.get()) ? remembered.get() : net.discover();
  }

  /** The real network: the MEGA65 the m65 tools use ({@code m65:/}). */
  static Net network(Map<String, String> env) {
    return new RealNet(env) {
      @Override
      public String explicit() {
        return Mega65Finder.isExplicit(env) ? Mega65Finder.known(env).orElseThrow() : null;
      }

      @Override
      public Optional<String> remembered() {
        return Mega65Finder.remembered(env);
      }

      @Override
      public String discover() throws IOException {
        return Mega65Finder.discoverAndRemember(env);
      }
    };
  }

  /**
   * The real network: the MEGA65 with this MAC address ({@code m65://e2-7a-02-ff-86-e4/}), for
   * several on one network. {@code M65_TARGET} and the tools' remembered address do not count; its
   * address is remembered in this process only.
   *
   * @throws IllegalArgumentException if {@code mac} is not a MAC address
   */
  static Net network(String mac, Map<String, String> env) {
    Mega65Finder.parseMac(mac);
    return new RealNet(env) {
      private String found;

      @Override
      public String explicit() {
        return null;
      }

      @Override
      public Optional<String> remembered() {
        return Optional.ofNullable(found);
      }

      @Override
      public String discover() throws IOException {
        found = Mega65Finder.findMachine(mac);
        return found;
      }
    };
  }

  /** {@code mega65://[fe80::…%25if]/} for {@code fe80::…%if}. */
  static URI uri(String target) {
    return URI.create("mega65://[" + target.replace("%", "%25") + "]/");
  }

  /** What both kinds of real network share. */
  private abstract static class RealNet implements Net {
    final Map<String, String> env;

    RealNet(Map<String, String> env) {
      this.env = env;
    }

    @Override
    public boolean answers(String target) throws IOException {
      try {
        var t = Target.parse(target);
        return t.networkInterface() != null && !Mega65Locator.isWireless(t.networkInterface())
            && HyppoSession.answers(t, Duration.ofMillis(150));
      } catch (Mega65BusyException e) {
        throw e;
      } catch (IOException | IllegalArgumentException _) {
        return false;
      }
    }



    @Override
    public Mega65FileSystem open(String target, Map<String, Object> options) throws IOException {
      // the address as the URI's host (RFC 6874: % as %25): the provider registers each open
      // file system under it, so several MEGA65s can be open in one process
      return (Mega65FileSystem) FileSystems.newFileSystem(uri(target), options);
    }

    @Override
    public long nanoTime() {
      return System.nanoTime();
    }
  }
}
