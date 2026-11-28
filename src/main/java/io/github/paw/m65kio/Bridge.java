package io.github.paw.m65kio;

import java.nio.file.spi.FileSystemProvider;

/**
 * Entry into m65fs for the KIO worker. For now only what the build setup checks: that m65fs is
 * linked in and its NIO provider is found. The real entry ({@code m65Call}) comes with the spike
 * (PLAN.md).
 */
public final class Bridge {

  /** The URI scheme of m65fs's NIO provider. */
  public static final String SCHEME = "mega65";

  private Bridge() {}

  /** Whether m65fs's file system provider is installed (in the JVM and in the native library). */
  public static boolean m65fsInstalled() {
    return FileSystemProvider.installedProviders().stream()
        .anyMatch(p -> SCHEME.equals(p.getScheme()));
  }
}
