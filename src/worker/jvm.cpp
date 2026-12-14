#include "jvm.h"

#include <QElapsedTimer>
#include <QLoggingCategory>
#include <cstdlib>
#include <dlfcn.h>

Q_DECLARE_LOGGING_CATEGORY(KIO_M65)

namespace m65kio {

namespace {

Receiver *receiver(jlong ctx) { return reinterpret_cast<Receiver *>(static_cast<intptr_t>(ctx)); }

QString toQString(JNIEnv *env, jstring s) {
  if (!s) return QString();
  const jsize n = env->GetStringLength(s);
  const jchar *chars = env->GetStringChars(s, nullptr);
  QString q(reinterpret_cast<const QChar *>(chars), n);
  env->ReleaseStringChars(s, chars);
  return q;
}

// A String[] (or null: empty), each element as toQString.
QStringList toQStringList(JNIEnv *env, jobjectArray a) {
  QStringList list;
  for (jsize i = 0, n = a ? env->GetArrayLength(a) : 0; i < n; i++) {
    auto s = static_cast<jstring>(env->GetObjectArrayElement(a, i));
    list << toQString(env, s);
    env->DeleteLocalRef(s);
  }
  return list;
}

// The native methods of io.github.paw.m65kio.Callbacks.
void JNICALL native_listEntry(JNIEnv *env, jclass, jlong ctx, jstring name, jlong size, jlong mtime,
                              jlong created, jboolean isDir, jstring type, jstring mime,
                              jobjectArray extras) {
  receiver(ctx)->onListEntry(toQString(env, name), size, mtime, created, isDir, toQString(env, type), toQString(env, mime),
                             toQStringList(env, extras));
}

void JNICALL native_statEntry(JNIEnv *env, jclass, jlong ctx, jstring name, jlong size, jlong mtime,
                              jlong created, jboolean isDir, jstring type, jstring mime,
                              jobjectArray extras) {
  receiver(ctx)->onStatEntry(toQString(env, name), size, mtime, created, isDir, toQString(env, type), toQString(env, mime),
                             toQStringList(env, extras));
}

void JNICALL native_totalSize(JNIEnv *, jclass, jlong ctx, jlong size) { receiver(ctx)->onTotalSize(size); }

jboolean JNICALL native_data(JNIEnv *env, jclass, jlong ctx, jbyteArray buf, jint len) {
  QByteArray d(len, Qt::Uninitialized);
  env->GetByteArrayRegion(buf, 0, len, reinterpret_cast<jbyte *>(d.data()));
  return receiver(ctx)->onData(d) ? JNI_TRUE : JNI_FALSE;
}

jbyteArray JNICALL native_readData(JNIEnv *env, jclass, jlong ctx) {
  bool ok = true;
  const QByteArray d = receiver(ctx)->onReadData(&ok);
  if (!ok) return nullptr;
  jbyteArray a = env->NewByteArray(d.size());
  env->SetByteArrayRegion(a, 0, d.size(), reinterpret_cast<const jbyte *>(d.constData()));
  return a;
}

jboolean JNICALL native_cancelled(JNIEnv *, jclass, jlong ctx) {
  return receiver(ctx)->onCancelled() ? JNI_TRUE : JNI_FALSE;
}

void JNICALL native_error(JNIEnv *env, jclass, jlong ctx, jint code, jstring message) {
  receiver(ctx)->onError(code, toQString(env, message));
}

using CreateJavaVM = jint(JNICALL *)(JavaVM **, void **, void *);

} // namespace

namespace {
Jvm *started = nullptr;
}

Jvm *Jvm::existing() { return started; }

Jvm *Jvm::instance(QString *error, const QByteArray &protocol) {
  Jvm *&jvm = started;
  static QString startError;
  if (!jvm && startError.isEmpty()) {
    auto *j = new Jvm;
    if (j->start(&startError, protocol)) {
      jvm = j;
      std::atexit(&Jvm::releaseAtExit);
    } else {
      delete j;
    }
  }
  if (!jvm) *error = startError;
  return jvm;
}

// KIO calls exit() when the connection to the application is gone, e.g. in data() in the middle
// of a get: closes the session (else the MEGA65 waits for its watchdog, and nothing restores its
// screen). On the VM's thread, from within the callback.
void Jvm::releaseAtExit() {
  JNIEnv *env = nullptr;
  if (started->m_vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_21) != JNI_OK) return;  // another thread
  env->CallStaticIntMethod(started->m_bridge, started->m_release, jlong(0));
  if (env->ExceptionCheck()) env->ExceptionClear();
}

// The installed libm65fs.so: in m65kio/ next to this plugin (kf6/kio/m65kio/libm65fs.so), so an
// installation can be moved (the release tarball's install.sh picks the directories).
static QByteArray installedLibrary() {
  Dl_info info;
  if (dladdr(reinterpret_cast<void *>(&installedLibrary), &info) && info.dli_fname) {
    QByteArray self(info.dli_fname);
    return self.left(self.lastIndexOf('/') + 1) + "m65kio/libm65fs.so";
  }
  return "libm65fs.so";
}

// M65KIO_LIB: the library with JNI_CreateJavaVM (default: the installed libm65fs.so; HotSpot's
// libjvm.so for debugging, then M65KIO_CLASSPATH names the bridge jar and the m65fs jar).
bool Jvm::start(QString *error, const QByteArray &protocol) {
  QElapsedTimer timer;
  timer.start();
  QByteArray lib = qgetenv("M65KIO_LIB");
  if (lib.isEmpty()) lib = installedLibrary();
  void *handle = dlopen(lib.constData(), RTLD_NOW | RTLD_LOCAL);
  if (!handle) {
    *error = QStringLiteral("Cannot load %1: %2").arg(QString::fromLocal8Bit(lib), QString::fromLocal8Bit(dlerror()));
    return false;
  }
  auto create = reinterpret_cast<CreateJavaVM>(dlsym(handle, "JNI_CreateJavaVM"));
  if (!create) {
    *error = QStringLiteral("%1 has no JNI_CreateJavaVM").arg(QString::fromLocal8Bit(lib));
    return false;
  }

  QByteArray classpath = qgetenv("M65KIO_CLASSPATH");
  QByteArray cpOption = "-Djava.class.path=" + classpath;
  JavaVMOption options[1];
  JavaVMInitArgs args{};
  args.version = JNI_VERSION_21;
  args.options = options;
  args.ignoreUnrecognized = JNI_FALSE;
  if (!classpath.isEmpty()) {
    options[args.nOptions++].optionString = cpOption.data();
  }
  if (create(&m_vm, reinterpret_cast<void **>(&m_env), &args) != JNI_OK) {
    *error = QStringLiteral("JNI_CreateJavaVM failed (%1)").arg(QString::fromLocal8Bit(lib));
    return false;
  }

  auto fail = [&](const char *what) {
    if (m_env->ExceptionCheck()) {
      m_env->ExceptionDescribe();
      m_env->ExceptionClear();
    }
    *error = QStringLiteral("m65fs bridge: %1 (%2)").arg(QLatin1String(what), QString::fromLocal8Bit(lib));
    return false;
  };
  jclass bridge = m_env->FindClass("io/github/paw/m65kio/Bridge");
  jclass callbacks = m_env->FindClass("io/github/paw/m65kio/Callbacks");
  if (!bridge || !callbacks) return fail("classes not found");
  m_bridge = static_cast<jclass>(m_env->NewGlobalRef(bridge));
  m_stat = m_env->GetStaticMethodID(m_bridge, "stat", "(JLjava/lang/String;)I");
  m_listDir = m_env->GetStaticMethodID(m_bridge, "listDir", "(JLjava/lang/String;)I");
  m_get = m_env->GetStaticMethodID(m_bridge, "get", "(JLjava/lang/String;)I");
  m_put = m_env->GetStaticMethodID(m_bridge, "put", "(JLjava/lang/String;ZJ)I");
  m_copy = m_env->GetStaticMethodID(m_bridge, "copy", "(JLjava/lang/String;Ljava/lang/String;ZJ)I");
  m_mkdir = m_env->GetStaticMethodID(m_bridge, "mkdir", "(JLjava/lang/String;)I");
  m_del = m_env->GetStaticMethodID(m_bridge, "del", "(JLjava/lang/String;Z)I");
  m_rename = m_env->GetStaticMethodID(m_bridge, "rename", "(JLjava/lang/String;Ljava/lang/String;Z)I");
  m_setMtime = m_env->GetStaticMethodID(m_bridge, "setModificationTime", "(JLjava/lang/String;J)I");
  m_release = m_env->GetStaticMethodID(m_bridge, "release", "(J)I");
  m_setHost = m_env->GetStaticMethodID(m_bridge, "setHost", "(Ljava/lang/String;)V");
  m_foundMachine = m_env->GetStaticMethodID(m_bridge, "foundMachine", "()Ljava/lang/String;");
  if (!m_stat || !m_listDir || !m_get || !m_put || !m_copy || !m_mkdir || !m_del || !m_rename || !m_setMtime || !m_release
      || !m_setHost || !m_foundMachine)
    return fail("methods not found");

  const JNINativeMethod natives[] = {
    {const_cast<char *>("listEntry"), const_cast<char *>("(JLjava/lang/String;JJJZLjava/lang/String;Ljava/lang/String;[Ljava/lang/String;)V"), reinterpret_cast<void *>(native_listEntry)},
    {const_cast<char *>("statEntry"), const_cast<char *>("(JLjava/lang/String;JJJZLjava/lang/String;Ljava/lang/String;[Ljava/lang/String;)V"), reinterpret_cast<void *>(native_statEntry)},
    {const_cast<char *>("totalSize"), const_cast<char *>("(JJ)V"), reinterpret_cast<void *>(native_totalSize)},
    {const_cast<char *>("data"), const_cast<char *>("(J[BI)Z"), reinterpret_cast<void *>(native_data)},
    {const_cast<char *>("readData"), const_cast<char *>("(J)[B"), reinterpret_cast<void *>(native_readData)},
    {const_cast<char *>("cancelled"), const_cast<char *>("(J)Z"), reinterpret_cast<void *>(native_cancelled)},
    {const_cast<char *>("error"), const_cast<char *>("(JILjava/lang/String;)V"), reinterpret_cast<void *>(native_error)},
  };
  if (m_env->RegisterNatives(callbacks, natives, std::size(natives)) != JNI_OK) return fail("RegisterNatives failed");
  jmethodID setProtocol = m_env->GetStaticMethodID(m_bridge, "setProtocol", "(Ljava/lang/String;)V");
  if (!setProtocol) return fail("setProtocol not found");
  m_env->CallStaticVoidMethod(m_bridge, setProtocol, m_env->NewStringUTF(protocol.constData()));
  if (m_env->ExceptionCheck()) return fail("unknown protocol");
  qCInfo(KIO_M65) << "VM started from" << lib << "in" << timer.elapsed() << "ms";
  return true;
}

void Jvm::setHost(const QString &host) {
  m_env->PushLocalFrame(4);
  m_env->CallStaticVoidMethod(m_bridge, m_setHost, java(host));
  if (m_env->ExceptionCheck()) {
    m_env->ExceptionDescribe();
    m_env->ExceptionClear();
  }
  m_env->PopLocalFrame(nullptr);
}

QString Jvm::foundMachine() {
  m_env->PushLocalFrame(4);
  auto s = static_cast<jstring>(m_env->CallStaticObjectMethod(m_bridge, m_foundMachine));
  QString result;
  if (m_env->ExceptionCheck()) {
    m_env->ExceptionDescribe();
    m_env->ExceptionClear();
  } else if (s) {
    const jchar *chars = m_env->GetStringChars(s, nullptr);
    result = QString(reinterpret_cast<const QChar *>(chars), m_env->GetStringLength(s));
    m_env->ReleaseStringChars(s, chars);
  }
  m_env->PopLocalFrame(nullptr);
  return result;
}

// After a Bridge call: an exception escaping it is a bug (Bridge reports its errors itself).
int Jvm::finish(Receiver *r, jint rc) {
  if (m_env->ExceptionCheck()) {
    m_env->ExceptionDescribe();
    m_env->ExceptionClear();
    r->onError(INTERNAL, QStringLiteral("Uncaught exception in the m65fs bridge"));
    return INTERNAL;
  }
  return rc;
}

} // namespace m65kio
