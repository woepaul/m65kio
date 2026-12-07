/* Smoke test for the bridge (tools/build-native.sh), the way the worker uses it:
 *   C -> Java: JNI Invocation API (JNI_CreateJavaVM, FindClass, CallStaticIntMethod)
 *   Java -> C: native methods of Callbacks, bound with RegisterNatives
 * The same code runs against libm65fs.so (native image) and HotSpot's libjvm.so; for HotSpot set
 * M65KIO_CLASSPATH to the bridge jar and m65fs jar.
 *
 *   M65_IMAGE=card.img smoke FILE SIZE
 * card.img: a FAT32 image with /FILE of SIZE bytes in its root. */
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

typedef struct {
  int entries, stats, error;
  char name[256];
  long long size, total, received;
  char message[512];
} worker;

static worker *W(jlong ctx) { return (worker *) (intptr_t) ctx; }

static void JNICALL list_entry(JNIEnv *env, jclass c, jlong ctx, jstring name, jlong size,
                               jlong mtime, jlong created, jboolean is_dir, jstring type, jstring mime, jobjectArray extras) {
  const char *s = (*env)->GetStringUTFChars(env, name, NULL);
  printf("  %s %-12s %10lld  mtime %lld\n", is_dir ? "d" : "-", s, (long long) size, (long long) mtime);
  (*env)->ReleaseStringUTFChars(env, name, s);
  W(ctx)->entries++;
}

static void JNICALL stat_entry(JNIEnv *env, jclass c, jlong ctx, jstring name, jlong size,
                               jlong mtime, jlong created, jboolean is_dir, jstring type, jstring mime, jobjectArray extras) {
  const char *s = (*env)->GetStringUTFChars(env, name, NULL);
  snprintf(W(ctx)->name, sizeof W(ctx)->name, "%s", s);
  (*env)->ReleaseStringUTFChars(env, name, s);
  W(ctx)->size = size;
  W(ctx)->stats++;
}

static void JNICALL total_size(JNIEnv *env, jclass c, jlong ctx, jlong size) { W(ctx)->total = size; }

static jboolean JNICALL data(JNIEnv *env, jclass c, jlong ctx, jbyteArray buf, jint len) {
  W(ctx)->received += len;
  return JNI_TRUE;
}

static void JNICALL error(JNIEnv *env, jclass c, jlong ctx, jint code, jstring message) {
  const char *s = (*env)->GetStringUTFChars(env, message, NULL);
  snprintf(W(ctx)->message, sizeof W(ctx)->message, "%s", s);
  (*env)->ReleaseStringUTFChars(env, message, s);
  W(ctx)->error = code;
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

/* Calls Bridge.<method>(ctx, path), returns its result code. */
static jint call(JNIEnv *env, jclass bridge, jmethodID m, worker *w, const char *path) {
  memset(w, 0, sizeof *w);
  jstring jpath = (*env)->NewStringUTF(env, path);
  jint rc = (*env)->CallStaticIntMethod(env, bridge, m, (jlong) (intptr_t) w, jpath);
  (*env)->DeleteLocalRef(env, jpath);
  return (*env)->ExceptionCheck(env) ? -1 : rc;
}

int main(int argc, char **argv) {
  if (argc != 3 || !getenv("M65_IMAGE")) {
    fprintf(stderr, "usage: M65_IMAGE=card.img smoke FILE SIZE\n");
    return 2;
  }
  char path[300];
  snprintf(path, sizeof path, "/%s", argv[1]);
  long long expected = atoll(argv[2]);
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
  jclass callbacks = (*env)->FindClass(env, "io/github/paw/m65kio/Callbacks");
  if (!bridge || !callbacks) return fail(env, "FindClass (JNI metadata?)");
  jmethodID installed = (*env)->GetStaticMethodID(env, bridge, "m65fsInstalled", "()Z");
  jmethodID stat = (*env)->GetStaticMethodID(env, bridge, "stat", "(JLjava/lang/String;)I");
  jmethodID list = (*env)->GetStaticMethodID(env, bridge, "listDir", "(JLjava/lang/String;)I");
  jmethodID get = (*env)->GetStaticMethodID(env, bridge, "get", "(JLjava/lang/String;)I");
  if (!installed || !stat || !list || !get) return fail(env, "GetStaticMethodID (JNI metadata?)");
  JNINativeMethod natives[] = {
    { "listEntry", "(JLjava/lang/String;JJJZLjava/lang/String;Ljava/lang/String;[Ljava/lang/String;)V", (void *) list_entry },
    { "statEntry", "(JLjava/lang/String;JJJZLjava/lang/String;Ljava/lang/String;[Ljava/lang/String;)V", (void *) stat_entry },
    { "totalSize", "(JJ)V", (void *) total_size },
    { "data", "(J[BI)Z", (void *) data },
    { "error", "(JILjava/lang/String;)V", (void *) error },
  };
  if ((*env)->RegisterNatives(env, callbacks, natives, 5) != JNI_OK) return fail(env, "RegisterNatives");

  if (!(*env)->CallStaticBooleanMethod(env, bridge, installed)) return fail(env, "m65fs provider");
  printf("m65fs provider found\n");

  worker w;
  clock_gettime(CLOCK_MONOTONIC, &t0);
  if (call(env, bridge, list, &w, "/") != 0 || w.entries < 1) return fail(env, "listDir /");
  printf("listDir /: %d entries, %.1f ms\n", w.entries, ms_since(&t0));

  clock_gettime(CLOCK_MONOTONIC, &t0);
  if (call(env, bridge, stat, &w, path) != 0 || w.stats != 1 || w.size != expected)
    return fail(env, "stat FILE");
  printf("stat %s: %s, %lld bytes, %.1f ms\n", path, w.name, w.size, ms_since(&t0));

  clock_gettime(CLOCK_MONOTONIC, &t0);
  if (call(env, bridge, get, &w, path) != 0 || w.total != expected || w.received != expected)
    return fail(env, "get FILE");
  printf("get %s: %lld bytes, %.1f ms\n", path, w.received, ms_since(&t0));

  if (call(env, bridge, get, &w, "/NO/SUCH/FILE") != 1) return fail(env, "get missing: DOES_NOT_EXIST");
  printf("get /NO/SUCH/FILE: error %d (%s)\n", w.error, w.message);

  (*vm)->DestroyJavaVM(vm);
  printf("OK\n");
  return 0;
}
