// kio_m65: the KIO worker for m65:/ URLs, the MEGA65's SD card. All file system logic is in
// Java (m65fs and the bridge, io.github.paw.m65kio.Bridge); this is the thin shim.

#include "jvm.h"

#include <KIO/WorkerBase>
#include <QCoreApplication>
#include <QElapsedTimer>
#include <QLoggingCategory>
#include <QMimeDatabase>
#include <QUrl>
#include <sys/stat.h>

Q_LOGGING_CATEGORY(KIO_M65, "kf.kio.workers.m65")

using KIO::WorkerResult;

class M65Worker : public KIO::WorkerBase, private m65kio::Receiver {
public:
  M65Worker(const QByteArray &pool, const QByteArray &app) : WorkerBase("m65", pool, app) {}

  WorkerResult stat(const QUrl &url) override {
    return run("stat", url, [&](m65kio::Jvm *j) { return j->stat(this, url.path()); }, [&] {
      statEntry(m_stat);
    });
  }

  WorkerResult listDir(const QUrl &url) override {
    return run("listDir", url, [&](m65kio::Jvm *j) { return j->listDir(this, url.path()); }, [] {});
  }

  WorkerResult get(const QUrl &url) override {
    m_name = url.fileName();
    m_mimeSent = false;
    m_processed = 0;
    return run("get", url, [&](m65kio::Jvm *j) { return j->get(this, url.path()); }, [&] {
      if (!m_mimeSent) mimeType(QMimeDatabase().mimeTypeForFile(m_name, QMimeDatabase::MatchExtension).name());
      data(QByteArray());
    });
  }

private:
  // Runs one operation in Java; on success finishes it with done(), else maps the error.
  template <typename Op, typename Done>
  WorkerResult run(const char *name, const QUrl &url, Op op, Done done) {
    QElapsedTimer timer;
    timer.start();
    QString startError;
    m65kio::Jvm *jvm = m65kio::Jvm::instance(&startError);
    if (!jvm) return WorkerResult::fail(KIO::ERR_WORKER_DEFINED, startError);
    m_errorCode = m65kio::OK;
    m_errorText.clear();
    const int rc = op(jvm);
    qCDebug(KIO_M65) << name << url.path() << "rc" << rc << timer.elapsed() << "ms";
    if (rc == m65kio::OK) {
      done();
      return WorkerResult::pass();
    }
    return failure(url);
  }

  WorkerResult failure(const QUrl &url) const {
    const QString where = url.toDisplayString();
    switch (m_errorCode) {
    case m65kio::DOES_NOT_EXIST: return WorkerResult::fail(KIO::ERR_DOES_NOT_EXIST, where);
    case m65kio::IS_DIRECTORY: return WorkerResult::fail(KIO::ERR_IS_DIRECTORY, where);
    case m65kio::IS_FILE: return WorkerResult::fail(KIO::ERR_IS_FILE, where);
    case m65kio::ACCESS_DENIED: return WorkerResult::fail(KIO::ERR_ACCESS_DENIED, where);
    case m65kio::INTERNAL: return WorkerResult::fail(KIO::ERR_INTERNAL, m_errorText);
    default: return WorkerResult::fail(KIO::ERR_WORKER_DEFINED, m_errorText);  // texts written for users
    }
  }

  static KIO::UDSEntry entry(const QString &name, qint64 size, qint64 mtime, bool isDir) {
    KIO::UDSEntry e;
    e.reserveStrings(1);
    e.reserveNumbers(4);
    e.fastInsert(KIO::UDSEntry::UDS_NAME, name);
    e.fastInsert(KIO::UDSEntry::UDS_FILE_TYPE, isDir ? S_IFDIR : S_IFREG);
    e.fastInsert(KIO::UDSEntry::UDS_SIZE, size);
    e.fastInsert(KIO::UDSEntry::UDS_MODIFICATION_TIME, mtime);
    e.fastInsert(KIO::UDSEntry::UDS_ACCESS, isDir ? 0555 : 0444);  // read-only for now
    return e;
  }

  // m65kio::Receiver
  void onListEntry(const QString &name, qint64 size, qint64 mtime, bool isDir) override {
    listEntry(entry(name, size, mtime, isDir));
  }

  void onStatEntry(const QString &name, qint64 size, qint64 mtime, bool isDir) override {
    m_stat = entry(name, size, mtime, isDir);
  }

  void onTotalSize(qint64 size) override { totalSize(size); }

  void onData(const QByteArray &d) override {
    if (!m_mimeSent) {
      mimeType(QMimeDatabase().mimeTypeForFileNameAndData(m_name, d).name());
      m_mimeSent = true;
    }
    data(d);
    m_processed += d.size();
    processedSize(m_processed);
  }

  void onError(int code, const QString &message) override {
    m_errorCode = code;
    m_errorText = message;
  }

  KIO::UDSEntry m_stat;
  QString m_name;
  bool m_mimeSent = false;
  qint64 m_processed = 0;
  int m_errorCode = m65kio::OK;
  QString m_errorText;
};

// The plugin's metadata (protocols); kioworker loads the plugin and calls kdemain.
class KIOPluginForMetaData : public QObject {
  Q_OBJECT
  Q_PLUGIN_METADATA(IID "org.kde.kio.worker.m65" FILE "m65.json")
};

extern "C" Q_DECL_EXPORT int kdemain(int argc, char **argv) {
  QCoreApplication app(argc, argv);
  app.setApplicationName(QStringLiteral("kio_m65"));
  if (argc != 4) {
    fprintf(stderr, "Usage: kio_m65 protocol domain-socket1 domain-socket2\n");
    return -1;
  }
  M65Worker worker(argv[2], argv[3]);
  worker.dispatchLoop();
  return 0;
}

#include "worker.moc"
