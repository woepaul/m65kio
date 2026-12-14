package io.github.paw.m65kio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.paw.m65fs.launch.RemoteMode;
import io.github.paw.m65fs.nio.Mega65FileSystem;
import io.github.paw.m65fs.transport.Mega65BusyException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MachineTest {

  /** A MEGA65 at "a", reachable while remote mode is {@code on}. */
  private static final class FakeNet implements Machine.Net {
    final List<String> log = new ArrayList<>();
    String explicit;
    String remembered = "a";
    boolean on = true;
    boolean dip2 = true;
    boolean noTrap;
    IOException openFails;
    long now;

    @Override public String explicit() { return explicit; }
    @Override public Optional<String> remembered() { return Optional.ofNullable(remembered); }
    @Override public boolean answers(String t) { log.add("answers"); return on && !noTrap; }
    @Override public long nanoTime() { return now; }
    @Override public void awaitStart() { log.add("wait"); }

    @Override public String discover() throws IOException {
      log.add("discover");
      if (!on) {
        throw new IOException("No MEGA65 found");
      }
      return remembered = "a";
    }

    @Override public RemoteMode.Result switchOn(String t) {
      log.add("switchOn");
      if (on) {
        return RemoteMode.Result.WAS_ON;
      }
      on = dip2;
      return on ? RemoteMode.Result.SWITCHED_ON : RemoteMode.Result.OFF;
    }

    @Override public Mega65FileSystem open(String t, Map<String, Object> o) throws IOException {
      log.add("open " + t);
      if (openFails != null) {
        throw openFails;
      }
      if (!on || noTrap) {
        throw new IOException("no answer");
      }
      return null;
    }

    List<String> take() {
      var l = List.copyOf(log);
      log.clear();
      return l;
    }
  }

  private final FakeNet net = new FakeNet();
  private final Machine machine = new Machine(net);

  private void open() throws IOException {
    assertNull(machine.open(new HashMap<>()));
  }

  @Test
  void remoteModeOn() throws IOException {
    open();
    open();
    assertEquals(List.of("answers", "open a", "open a"), net.take());
  }

  @Test
  void switchedOnAtTheFirstOperation() throws IOException {
    net.on = false;
    open();
    assertEquals(List.of("answers", "switchOn", "wait", "discover", "open a"), net.take());
  }

  @Test
  void switchedOnAfterAReset() throws IOException {
    open();
    net.take();
    net.on = false;
    open();
    assertEquals(List.of("open a", "switchOn", "wait", "discover", "open a"), net.take());
  }

  @Test
  void switchedOffMega65IsNotTypedOnAllTheTime() {
    net.on = false;
    net.dip2 = false;
    assertThrows(IOException.class, this::open);
    assertEquals(List.of("answers", "switchOn", "discover"), net.take());
    assertThrows(IOException.class, this::open);
    assertEquals(List.of("answers", "discover"), net.take());
    net.now += Machine.RETRY.toNanos();
    assertThrows(IOException.class, this::open);
    assertEquals(List.of("answers", "switchOn", "discover"), net.take());
  }

  @Test
  void neverFoundBefore() throws IOException {
    net.remembered = null;
    open();
    assertEquals(List.of("discover", "open a"), net.take());
  }

  @Test
  void explicitTargetIsOnlyOpened() {
    net.explicit = "x";
    net.on = false;
    assertThrows(IOException.class, this::open);
    assertEquals(List.of("open x"), net.take());
  }

  @Test
  void busyIsNotSearchedFor() {
    net.openFails = new Mega65BusyException("busy");
    assertThrows(Mega65BusyException.class, this::open);
    assertEquals(List.of("answers", "open a"), net.take());
  }

  @Test
  void hostMustBeAMacAddress() {
    assertThrows(IllegalArgumentException.class, () -> Machine.network("desk", Map.of()));
    var net = Machine.network("e2-7a-02-ff-86-e4", Map.of("M65_TARGET", "fe80::1%eth9"));
    assertNull(net.explicit(), "M65_TARGET is for m65:/ only");
    assertTrue(net.remembered().isEmpty(), "not the tools' remembered address");
  }

  @Test
  void eachMega65HasItsOwnUri() {
    var uri = Machine.uri("fe80::e07a:2ff:feff:86e4%enp14s0");
    assertEquals("mega65://[fe80::e07a:2ff:feff:86e4%25enp14s0]/", uri.toString());
    assertEquals("[fe80::e07a:2ff:feff:86e4%25enp14s0]", uri.getRawAuthority());
  }
}
