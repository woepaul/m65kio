package io.github.paw.m65kio;

import io.github.paw.m65fs.hyppo.HyppoSession;
import io.github.paw.m65fs.launch.RemoteMode;
import io.github.paw.m65fs.nio.Mega65FileSystem;
import io.github.paw.m65fs.transport.Mega65BusyException;
import io.github.paw.m65fs.transport.Mega65Finder;
import io.github.paw.m65fs.transport.Mega65Locator;
import io.github.paw.m65fs.transport.Target;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.file.FileSystems;
import java.nio.file.StandardOpenOption;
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
 * <p>Searching switches the MEGA65's remote mode on if no beacon is heard, as {@code m65.listen}
 * does (SHIFT+£, needs DIP switch 2 on and an address remembered from before). Not with {@code
 * M65_TARGET}.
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

    /** Switches remote mode on unless it is; one process at a time, since SHIFT+£ is a toggle. */
    RemoteMode.Result switchOn(String target) throws IOException;

    /** Waits until a MEGA65 that has only just been switched on has started. */
    void awaitStart() throws IOException;

    Mega65FileSystem open(String target, Map<String, Object> options) throws IOException;

    long nanoTime();
  }

  /** After SHIFT+£ had no effect (the MEGA65 is off?): not typed again for so long. */
  static final Duration RETRY = Duration.ofSeconds(30);

  private final Net net;
  private String target;
  private boolean gaveUp;
  private long gaveUpAt;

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
      var found = search();
      if (fresh && found.equals(target)) {
        throw e;  // just found there: no point in trying again
      }
      target = found;
      return net.open(target, options);
    }
  }

  private String find() throws IOException {
    var remembered = net.remembered();
    return remembered.isPresent() && net.answers(remembered.get()) ? remembered.get() : search();
  }

  private String search() throws IOException {
    var known = net.remembered();
    if (known.isPresent() && !(gaveUp && net.nanoTime() - gaveUpAt < RETRY.toNanos())) {
      var result = net.switchOn(known.get());
      gaveUp = result == RemoteMode.Result.OFF;
      gaveUpAt = net.nanoTime();
      if (result == RemoteMode.Result.SWITCHED_ON) {
        net.awaitStart();
      }
    }
    return net.discover();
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
    public RemoteMode.Result switchOn(String target) throws IOException {
      var lockFile = Mega65Finder.cacheFile(env).orElseThrow().resolveSibling("listen.lock");
      try (var ch = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
          var _ = ch.lock()) {
        // (inside the lock it listens for the beacon first: another process may have typed it)
        return RemoteMode.switchOn(Target.parse(target), 2);
      } catch (InterruptedIOException e) {
        throw e;
      } catch (IOException | IllegalArgumentException _) {
        return RemoteMode.Result.OFF;  // e.g. the remembered interface is gone: discovery reports it
      }
    }

    @Override
    public void awaitStart() throws IOException {
      try {
        Thread.sleep(5000);  // a trigger while the core starts may hang the MEGA65
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new InterruptedIOException("Interrupted");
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
