package io.github.paw.m65kio;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class BridgeTest {

  @Test
  void m65fsProviderIsInstalled() {
    assertTrue(Bridge.m65fsInstalled());
  }
}
