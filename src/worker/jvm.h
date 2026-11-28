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
};

// Receives the callbacks of one operation (the worker). Times in seconds since the epoch.
class Receiver {
public:
  virtual ~Receiver() = default;
  virtual void onListEntry(const QString &name, qint64 size, qint64 mtime, bool isDir) = 0;
  virtual void onStatEntry(const QString &name, qint64 size, qint64 mtime, bool isDir) = 0;
  virtual void onTotalSize(qint64 size) = 0;
  virtual void onData(const QByteArray &data) = 0;
  virtual void onError(int code, const QString &message) = 0;
};

class Jvm {
public:
  // The VM of this process, started on first use; nullptr (and *error set) if that failed.
  static Jvm *instance(QString *error);

  int stat(Receiver *r, const QString &path) { return call(m_stat, r, path); }
  int listDir(Receiver *r, const QString &path) { return call(m_listDir, r, path); }
  int get(Receiver *r, const QString &path) { return call(m_get, r, path); }

private:
  Jvm() = default;
  bool start(QString *error);
  int call(jmethodID method, Receiver *r, const QString &path);

  JavaVM *m_vm = nullptr;
  JNIEnv *m_env = nullptr;
  jclass m_bridge = nullptr;
  jmethodID m_stat = nullptr;
  jmethodID m_listDir = nullptr;
  jmethodID m_get = nullptr;
};

} // namespace m65kio
