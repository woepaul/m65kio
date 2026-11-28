/* Smoke test for libm65fs.so (tools/build-native.sh): create an isolate, call m65kio_smoke. */
#include <stdio.h>
#include "libm65fs.h"

int main(void) {
  graal_isolate_t *isolate = NULL;
  graal_isolatethread_t *thread = NULL;
  if (graal_create_isolate(NULL, &isolate, &thread) != 0) {
    fprintf(stderr, "graal_create_isolate failed\n");
    return 1;
  }
  int ok = m65kio_smoke(thread);
  graal_tear_down_isolate(thread);
  if (!ok) {
    fprintf(stderr, "m65fs provider not found in libm65fs.so\n");
    return 1;
  }
  printf("libm65fs.so: m65fs provider found\n");
  return 0;
}
