/**
 * Java side of the m65: KIO worker: m65fs behind a native-image shared library (libm65fs.so).
 */
module io.github.paw.m65kio {
  requires io.github.paw.m65fs;

  exports io.github.paw.m65kio;
}
