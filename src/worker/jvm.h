// The bridge into m65fs: starts the VM in libm65fs.so (or HotSpot's libjvm.so) through the JNI
// Invocation API, binds the callbacks, calls the operations of io.github.paw.m65kio.Bridge.
#pragma once

#include <QByteArray>
#include <QString>
#include <jni.h>

namespace m65kio {

// The result codes of Bridge.java.
enum Code {
  OK = 0,
  DOES_NOT_EXIST = 1,
  IS_DIRECTORY = 2,
  IS_FILE = 3,
  ACCESS_DENIED = 4,
  CANNOT_CONNECT = 5,
  CANNOT_READ = 6,
  INTERNAL = 7,
  FILE_ALREADY_EXISTS = 8,
  DIR_ALREADY_EXISTS = 9,
  DIR_NOT_EMPTY = 10,
  DISK_FULL = 11,
  CANCELLED = 12,
  READ_ONLY = 13,
  UNSUPPORTED = 14,
  NOT_IN_IMAGE = 15,
  MESSAGE = 16,  // shown as it is (ERR_WORKER_DEFINED, the default below)
};

// Receives the callbacks of one operation (the worker). Times in seconds since the epoch.
class Receiver {
public:
  virtual ~Receiver() = default;
  // type: the CBM file type inside disk images ("PRG", "SEQ<", "PRG*"), else empty; created: the
  // position in the directory inside disk images (1, 2, …), else negative; extras: the protocol's
  // extra fields (m65.json "ExtraNames", UDS_EXTRA + i), e.g. disk name and blocks free of an image
  virtual void onListEntry(const QString &name, qint64 size, qint64 mtime, qint64 created, bool isDir, const QString &type,
                           const QString &mime, const QStringList &extras) = 0;
  virtual void onStatEntry(const QString &name, qint64 size, qint64 mtime, qint64 created, bool isDir, const QString &type,
                           const QString &mime, const QStringList &extras) = 0;
  virtual void onTotalSize(qint64 size) = 0;
  // A block of a get; returns false if the job was cancelled.
  virtual bool onData(const QByteArray &data) = 0;
  // The next block of a put: empty at the end; *ok false if the job was cancelled or failed.
  virtual QByteArray onReadData(bool *ok) = 0;
  // Whether the job was cancelled (asked during copies within the card).
  virtual bool onCancelled() = 0;
  virtual void onError(int code, const QString &message) = 0;
};

class Jvm {
public:
  // The VM of this process, started on first use for `protocol` (m65, d64, ... d82: the bridge
  // serves one per process); nullptr (and *error set) if that failed.
  static Jvm *instance(QString *error, const QByteArray &protocol);

  int stat(Receiver *r, const QString &path) { return call(m_stat, r, path); }
  int listDir(Receiver *r, const QString &path) { return call(m_listDir, r, path); }
  int get(Receiver *r, const QString &path) { return call(m_get, r, path); }
  int put(Receiver *r, const QString &path, bool overwrite, qint64 mtime) {
    return call(m_put, r, path, overwrite, mtime);
  }
  int copy(Receiver *r, const QString &from, const QString &to, bool overwrite, qint64 mtime) {
    return call(m_copy, r, from, to, overwrite, mtime);
  }
  int mkdir(Receiver *r, const QString &path) { return call(m_mkdir, r, path); }
  int del(Receiver *r, const QString &path, bool isFile) { return call(m_del, r, path, isFile); }
  int rename(Receiver *r, const QString &from, const QString &to, bool overwrite) {
    return call(m_rename, r, from, to, overwrite);
  }
  int setModificationTime(Receiver *r, const QString &path, qint64 mtime) {
    return call(m_setMtime, r, path, mtime);
  }
  // Closes the session the operations keep open (Bridge.release).
  int release(Receiver *r) { return call(m_release, r); }
  // The host of the next operations' URLs, m65://HOST/ (Bridge.setHost): "" or a MAC address.
  void setHost(const QString &host);
  // The MAC address of the MEGA65 m65:/ found (Bridge.foundMachine), or empty.
  QString foundMachine();

  // The VM if it was started already (no start), else nullptr.
  static Jvm *existing();

private:
  Jvm() = default;
  bool start(QString *error, const QByteArray &protocol);

  // Calls a static Bridge method (ctx, args...) -> int; QString arguments become Java strings.
  template <typename... Args>
  int call(jmethodID method, Receiver *r, const Args &...args) {
    m_env->PushLocalFrame(16);
    jint rc = m_env->CallStaticIntMethod(m_bridge, method, static_cast<jlong>(reinterpret_cast<intptr_t>(r)),
                                         java(args)...);
    rc = finish(r, rc);
    m_env->PopLocalFrame(nullptr);
    return rc;
  }

  jstring java(const QString &s) { return m_env->NewString(reinterpret_cast<const jchar *>(s.utf16()), s.size()); }
  static jboolean java(bool b) { return b ? JNI_TRUE : JNI_FALSE; }
  static jlong java(qint64 v) { return v; }
  int finish(Receiver *r, jint rc);
  static void releaseAtExit();

  JavaVM *m_vm = nullptr;
  JNIEnv *m_env = nullptr;
  jclass m_bridge = nullptr;
  jmethodID m_stat = nullptr;
  jmethodID m_listDir = nullptr;
  jmethodID m_get = nullptr;
  jmethodID m_put = nullptr;
  jmethodID m_copy = nullptr;
  jmethodID m_mkdir = nullptr;
  jmethodID m_del = nullptr;
  jmethodID m_rename = nullptr;
  jmethodID m_setMtime = nullptr;
  jmethodID m_release = nullptr;
  jmethodID m_setHost = nullptr;
  jmethodID m_foundMachine = nullptr;
};

} // namespace m65kio
