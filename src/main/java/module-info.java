/**
 * Java side of the m65: KIO worker: m65fs behind a native-image shared library (libm65fs.so).
 */
module io.github.paw.m65kio {
  requires io.github.paw.m65fs;
  requires static org.graalvm.nativeimage; // only used inside the native library

  exports io.github.paw.m65kio;
}
