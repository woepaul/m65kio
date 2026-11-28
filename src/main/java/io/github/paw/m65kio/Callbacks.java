package io.github.paw.m65kio;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;

import static java.lang.foreign.ValueLayout.ADDRESS;

/**
 * The worker's callbacks: a table of C function pointers handed over by the C++ side, called
 * through FFM downcalls. Each call passes back the worker's context pointer (its WorkerBase*).
 *
 * <p>Table layout (C, see {@code src/test/c/smoke.c}): {@code data}, {@code list_entry},
 * {@code finished}, {@code tick}, in that order. Every signature used here must be listed under
 * {@code foreign.downcalls} in the bridge's reachability-metadata.json.
 */
final class Callbacks {

  private static final Linker LINKER = Linker.nativeLinker();
  private static final MemoryLayout SIZE_T = LINKER.canonicalLayouts().get("size_t");
  private static final MemoryLayout LONG_LONG = LINKER.canonicalLayouts().get("long long");
  private static final MemoryLayout INT = LINKER.canonicalLayouts().get("int");

  /** void data(void *ctx, const void *buf, size_t len) */
  private static final FunctionDescriptor DATA = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, SIZE_T);
  /** void list_entry(void *ctx, const char *name, long long size, int is_dir) */
  private static final FunctionDescriptor LIST_ENTRY =
      FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, LONG_LONG, INT);
  /** void finished(void *ctx), void tick(void *ctx) */
  private static final FunctionDescriptor CTX_ONLY = FunctionDescriptor.ofVoid(ADDRESS);

  private static final int ENTRIES = 4;

  // Address-less handles (the function pointer is their first argument): one per signature,
  // created once, whatever table they are used with. In the native image a call costs about
  // 2.7 us (HotSpot: 10 ns), the same with handles bound to the address; irrelevant next to the
  // network. (Initializing this class at build time to make them constants fails: downcall
  // handles can't go into the image heap.)
  private static final MethodHandle DATA_H = LINKER.downcallHandle(DATA);
  private static final MethodHandle LIST_ENTRY_H = LINKER.downcallHandle(LIST_ENTRY);
  private static final MethodHandle CTX_ONLY_H = LINKER.downcallHandle(CTX_ONLY);

  private final MemorySegment ctx;
  private final MemorySegment data;
  private final MemorySegment listEntry;
  private final MemorySegment finished;
  private final MemorySegment tick;

  Callbacks(long table, long ctx) {
    MemorySegment t = MemorySegment.ofAddress(table).reinterpret(ENTRIES * ADDRESS.byteSize());
    this.ctx = MemorySegment.ofAddress(ctx);
    this.data = fn(t, 0);
    this.listEntry = fn(t, 1);
    this.finished = fn(t, 2);
    this.tick = fn(t, 3);
  }

  private static MemorySegment fn(MemorySegment table, int i) {
    return table.getAtIndex(ADDRESS, i);
  }

  void data(byte[] bytes, int len) {
    try (Arena arena = Arena.ofConfined()) {
      MemorySegment buf = arena.allocate(len);
      MemorySegment.copy(bytes, 0, buf, java.lang.foreign.ValueLayout.JAVA_BYTE, 0, len);
      DATA_H.invokeExact(data, ctx, buf, (long) len);
    } catch (Throwable e) {
      throw rethrow(e);
    }
  }

  void listEntry(String name, long size, boolean isDir) {
    try (Arena arena = Arena.ofConfined()) {
      MemorySegment cName = arena.allocateFrom(name, StandardCharsets.UTF_8);
      LIST_ENTRY_H.invokeExact(listEntry, ctx, cName, size, isDir ? 1 : 0);
    } catch (Throwable e) {
      throw rethrow(e);
    }
  }

  void finished() {
    try {
      CTX_ONLY_H.invokeExact(finished, ctx);
    } catch (Throwable e) {
      throw rethrow(e);
    }
  }

  void tick() {
    try {
      CTX_ONLY_H.invokeExact(tick, ctx);
    } catch (Throwable e) {
      throw rethrow(e);
    }
  }

  private static RuntimeException rethrow(Throwable e) {
    if (e instanceof RuntimeException r) {
      return r;
    }
    if (e instanceof Error err) {
      throw err;
    }
    return new IllegalStateException(e);
  }
}
