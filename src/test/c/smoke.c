/* Smoke test for the bridge, both directions (tools/build-native.sh):
 *   C -> Java: JNI Invocation API (JNI_CreateJavaVM, FindClass, CallStatic...Method)
 *   Java -> C: JNI too: native methods of Callbacks, bound to the C functions below with
 *              RegisterNatives (no FFM)
 * The same code runs against libm65fs.so (native image) and HotSpot's libjvm.so; for HotSpot set
 * M65KIO_CLASSPATH to the bridge jar and m65fs jar.
 *
 *   smoke [DIR]     DIR: a local directory to list through the callbacks (default ".") */
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

typedef struct {
  int entries, dirs, finished;
  long long bytes_listed;
  char data[64];
  long ticks;
} worker;

/* The native methods of io.github.paw.m65kio.Callbacks; ctx is the worker pointer. */
static void JNICALL cb_data(JNIEnv *env, jclass c, jlong ctx, jbyteArray buf, jint len) {
  worker *w = (worker *) (intptr_t) ctx;
  jint n = len < (jint) sizeof w->data - 1 ? len : (jint) sizeof w->data - 1;
  (*env)->GetByteArrayRegion(env, buf, 0, n, (jbyte *) w->data);
  w->data[n] = 0;
}

static void JNICALL cb_list_entry(JNIEnv *env, jclass c, jlong ctx, jstring name, jlong size,
                                  jboolean is_dir) {
  worker *w = (worker *) (intptr_t) ctx;
  w->entries++;
  w->dirs += is_dir;
  w->bytes_listed += size;
  if (w->entries <= 3) {
    /* (modified UTF-8; the C++ worker takes GetStringChars, UTF-16, straight into a QString) */
    const char *s = (*env)->GetStringUTFChars(env, name, NULL);
    printf("  %s %s (%lld bytes)\n", is_dir ? "d" : "-", s, (long long) size);
    (*env)->ReleaseStringUTFChars(env, name, s);
  }
}

static void JNICALL cb_finished(JNIEnv *env, jclass c, jlong ctx) {
  ((worker *) (intptr_t) ctx)->finished = 1;
}

static void JNICALL cb_tick(JNIEnv *env, jclass c, jlong ctx) {
  ((worker *) (intptr_t) ctx)->ticks++;
}

static double ms_since(struct timespec *t0) {
  struct timespec t1;
  clock_gettime(CLOCK_MONOTONIC, &t1);
  return (t1.tv_sec - t0->tv_sec) * 1e3 + (t1.tv_nsec - t0->tv_nsec) / 1e6;
}

static int fail(JNIEnv *env, const char *what) {
  if (env && (*env)->ExceptionCheck(env)) (*env)->ExceptionDescribe(env);
  fprintf(stderr, "FAILED: %s\n", what);
  return 1;
}

int main(int argc, char **argv) {
  const char *dir = argc > 1 ? argv[1] : ".";
  struct timespec t0;

  /* HotSpot needs the class path; the native image has it built in. */
  JavaVMOption opts[1];
  int nopts = 0;
  char cp[4096];
  const char *classpath = getenv("M65KIO_CLASSPATH");
  if (classpath) {
    snprintf(cp, sizeof cp, "-Djava.class.path=%s", classpath);
    opts[nopts++].optionString = cp;
  }
  JavaVMInitArgs args = { .version = JNI_VERSION_21, .nOptions = nopts, .options = opts,
                          .ignoreUnrecognized = JNI_FALSE };

  JavaVM *vm;
  JNIEnv *env;
  clock_gettime(CLOCK_MONOTONIC, &t0);
  if (JNI_CreateJavaVM(&vm, (void **) &env, &args) != JNI_OK) return fail(NULL, "JNI_CreateJavaVM");
  printf("JNI_CreateJavaVM: %.1f ms\n", ms_since(&t0));

  jclass bridge = (*env)->FindClass(env, "io/github/paw/m65kio/Bridge");
  if (!bridge) return fail(env, "FindClass Bridge (JNI metadata?)");
  jmethodID installed = (*env)->GetStaticMethodID(env, bridge, "m65fsInstalled", "()Z");
  jmethodID list = (*env)->GetStaticMethodID(env, bridge, "spikeList", "(JLjava/lang/String;)I");
  jmethodID ticks = (*env)->GetStaticMethodID(env, bridge, "spikeTicks", "(JI)J");
  if (!installed || !list || !ticks) return fail(env, "GetStaticMethodID (JNI metadata?)");

  jclass callbacks = (*env)->FindClass(env, "io/github/paw/m65kio/Callbacks");
  if (!callbacks) return fail(env, "FindClass Callbacks (JNI metadata?)");
  JNINativeMethod natives[] = {
    { "data", "(J[BI)V", (void *) cb_data },
    { "listEntry", "(JLjava/lang/String;JZ)V", (void *) cb_list_entry },
    { "finished", "(J)V", (void *) cb_finished },
    { "tick", "(J)V", (void *) cb_tick },
  };
  if ((*env)->RegisterNatives(env, callbacks, natives, 4) != JNI_OK) return fail(env, "RegisterNatives");

  /* C -> Java */
  if (!(*env)->CallStaticBooleanMethod(env, bridge, installed)) return fail(env, "m65fs provider");
  printf("m65fs provider found (JNI)\n");

  /* Java -> C */
  worker w = { 0 };
  jstring jdir = (*env)->NewStringUTF(env, dir);
  clock_gettime(CLOCK_MONOTONIC, &t0);
  jint rc = (*env)->CallStaticIntMethod(env, bridge, list, (jlong) (intptr_t) &w, jdir);
  double first = ms_since(&t0);
  if ((*env)->ExceptionCheck(env) || rc != 0) return fail(env, "spikeList");
  if (w.entries == 0 || !w.finished || strcmp(w.data, "hello from Java") != 0)
    return fail(NULL, "callbacks not called as expected");
  printf("callbacks (JNI natives): %d entries (%d dirs, %lld bytes), data \"%s\", finished; first call %.1f ms\n",
         w.entries, w.dirs, w.bytes_listed, w.data, first);

  clock_gettime(CLOCK_MONOTONIC, &t0);
  (*env)->CallStaticIntMethod(env, bridge, list, (jlong) (intptr_t) &w, jdir);
  printf("second call: %.2f ms\n", ms_since(&t0));

  const int n = 1000000;
  jlong ns = (*env)->CallStaticLongMethod(env, bridge, ticks, (jlong) (intptr_t) &w, n);
  if ((*env)->ExceptionCheck(env) || w.ticks != n) return fail(env, "spikeTicks");
  printf("%d empty callbacks: %.1f ns each\n", n, (double) ns / n);

  (*vm)->DestroyJavaVM(vm);
  printf("OK\n");
  return 0;
}
