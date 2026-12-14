// kio_m65: the KIO worker for m65:/ URLs, the MEGA65's SD card. All file system logic is in
// Java (m65fs and the bridge, io.github.paw.m65kio.Bridge); this is the thin shim.

#include "jvm.h"

#include <KIO/WorkerBase>
#include <QCoreApplication>
#include <QDateTime>
#include <QElapsedTimer>
#include <QLoggingCategory>
#include <QMimeDatabase>
#include <QUrl>
#include <sys/stat.h>

Q_LOGGING_CATEGORY(KIO_M65, "kf.kio.workers.m65")

using KIO::WorkerResult;

class M65Worker : public KIO::WorkerBase, private m65kio::Receiver {
public:
  // protocol: m65 (the card), or d64, d71, d81, d80, d82, hdd (disk images on this computer)
  M65Worker(const QByteArray &protocol, const QByteArray &pool, const QByteArray &app)
      : WorkerBase(protocol, pool, app), m_protocol(protocol) {}

  WorkerResult stat(const QUrl &url) override {
    bool redirected = false;
    return run("stat", url, [&](m65kio::Jvm *j) { return j->stat(this, path(url)); }, [&] {
      redirected = redirectToMachine(url);
      if (!redirected) statEntry(m_stat);
    });
  }

  WorkerResult listDir(const QUrl &url) override {
    if (isAuto(url)) {  // find the MEGA65 first (a stat), then perhaps redirect
      bool redirected = false;
      WorkerResult r = run("stat", url, [&](m65kio::Jvm *j) { return j->stat(this, path(url)); },
                           [&] { redirected = redirectToMachine(url); });
      if (!r.success() || redirected) return r;
    }
    return run("listDir", url, [&](m65kio::Jvm *j) { return j->listDir(this, path(url)); });
  }

  WorkerResult get(const QUrl &url) override {
    m_name = url.fileName();
    m_mimeSent = false;
    m_processed = 0;
    return run("get", url, [&](m65kio::Jvm *j) { return j->get(this, path(url)); }, [&] {
      if (!m_mimeSent) mimeType(QMimeDatabase().mimeTypeForFile(m_name, QMimeDatabase::MatchExtension).name());
      data(QByteArray());
    });
  }

  // Streamed to the card as the data arrives (m65fs), so KIO's progress, which follows the data
  // handed over, shows the real transfer. Resume is not supported (no canResume()).
  WorkerResult put(const QUrl &url, int, KIO::JobFlags flags) override {
    const QDateTime modified = QDateTime::fromString(metaData(QStringLiteral("modified")), Qt::ISODate);
    const qint64 mtime = modified.isValid() ? modified.toSecsSinceEpoch() : -1;
    m_putTimer.start();
    m_firstData = -1;
    m_received = 0;
    WorkerResult result = run("put", url, [&](m65kio::Jvm *j) {
      return j->put(this, path(url), flags & KIO::Overwrite, mtime);
    });
    const qint64 ms = m_putTimer.elapsed();
    qCDebug(KIO_M65) << "put" << url.path() << m_received << "bytes: first data after" << m_firstData << "ms, all in"
                     << ms << "ms," << (ms > m_firstData && m_firstData >= 0 ? m_received / (ms - m_firstData) : 0) << "KB/s";
    return result;
  }

  // Copies within m65: are done here: through KIO they would need two m65: workers at once (one
  // reading, one writing), and the protocol allows one per host (the MEGA65 serves one session).
  WorkerResult copy(const QUrl &src, const QUrl &dest, int, KIO::JobFlags flags) override {
    if (src.host() != dest.host()) return otherMachine();
    const QDateTime modified = QDateTime::fromString(metaData(QStringLiteral("modified")), Qt::ISODate);
    const qint64 mtime = modified.isValid() ? modified.toSecsSinceEpoch() : -1;
    return run("copy", dest, [&](m65kio::Jvm *j) {
      return j->copy(this, path(src), path(dest), flags & KIO::Overwrite, mtime);
    });
  }

  // FAT and CBM disk images have no Unix permissions: accepted and ignored (KIO sends a chmod
  // after copies to carry the source's permissions over).
  WorkerResult chmod(const QUrl &, int) override { return WorkerResult::pass(); }

  WorkerResult mkdir(const QUrl &url, int) override {
    return run("mkdir", url, [&](m65kio::Jvm *j) { return j->mkdir(this, path(url)); });
  }

  WorkerResult del(const QUrl &url, bool isFile) override {
    return run("del", url, [&](m65kio::Jvm *j) { return j->del(this, path(url), isFile); });
  }

  WorkerResult rename(const QUrl &src, const QUrl &dest, KIO::JobFlags flags) override {
    if (src.host() != dest.host()) return otherMachine();
    return run("rename", dest, [&](m65kio::Jvm *j) {
      return j->rename(this, path(src), path(dest), flags & KIO::Overwrite);
    });
  }

  WorkerResult setModificationTime(const QUrl &url, const QDateTime &mtime) override {
    return run("setModificationTime", url, [&](m65kio::Jvm *j) {
      return j->setModificationTime(this, path(url), mtime.toSecsSinceEpoch());
    });
  }

  // After a second without commands (KIO's timeout special command, set after each operation)
  // the session is closed, so the m65 tools can use the MEGA65 again.
  WorkerResult special(const QByteArray &data) override {
    if (data == "release") release();
    return WorkerResult::pass();
  }

  void closeConnection() override { release(); }

  // m65://e2-7a-02-ff-86-e4/: the MEGA65 with that MAC address (several on one network); m65:/
  // has none. KIO starts one worker per host, and may give an idle one another host.
  void setHost(const QString &host, quint16, const QString &, const QString &) override {
    qCDebug(KIO_M65) << "host" << host;
    m_host = host;
  }

  void release() {
    if (m65kio::Jvm *jvm = m65kio::Jvm::existing()) {
      jvm->release(this);
      qCDebug(KIO_M65) << "session released";
    }
  }

private:
  static constexpr int RELEASE_AFTER_SECONDS = 1;

  // m65:/PATH, the MEGA65 found on the network (no host).
  bool isAuto(const QUrl &url) const { return m_protocol == "m65" && url.host().isEmpty(); }

  // Browsing m65:/PATH (stat, listDir) goes on at m65://MAC/PATH once the MEGA65 is found, so
  // what Dolphin shows, bookmarks and remembers names that one MEGA65. Not with M65_IMAGE, nor
  // for other operations (a put cannot be redirected). The session is closed first: the
  // worker for m65://MAC/ opens its own.
  bool redirectToMachine(const QUrl &url) {
    if (!isAuto(url)) return false;
    m65kio::Jvm *jvm = m65kio::Jvm::existing();
    const QString mac = jvm ? jvm->foundMachine() : QString();
    if (mac.isEmpty()) return false;
    release();
    QUrl to(url);
    to.setHost(mac);
    if (to.path().isEmpty()) to.setPath(QStringLiteral("/"));
    qCDebug(KIO_M65) << "redirect" << url << "to" << to;
    redirection(to);
    return true;
  }

  // Between two MEGA65s: KIO then copies through this computer (a get and a put).
  static WorkerResult otherMachine() { return WorkerResult::fail(KIO::ERR_UNSUPPORTED_ACTION, QString()); }

  static QString path(const QUrl &url) {
    const QString p = url.path();
    return p.isEmpty() ? QStringLiteral("/") : p;
  }

  // Runs one operation in Java; on success finishes it with done(), else maps the error (texts
  // that name a file name `url`).
  template <typename Op, typename Done = void (*)()>
  WorkerResult run(const char *name, const QUrl &url, Op op, Done done = [] {}) {
    QElapsedTimer timer;
    timer.start();
    QString startError;
    m65kio::Jvm *jvm = m65kio::Jvm::instance(&startError, m_protocol);
    if (!jvm) return WorkerResult::fail(KIO::ERR_WORKER_DEFINED, startError);
    if (m_protocol == "m65") jvm->setHost(m_host);
    m_errorCode = m65kio::OK;
    m_errorText.clear();
    const int rc = op(jvm);
    setTimeoutSpecialCommand(RELEASE_AFTER_SECONDS, QByteArrayLiteral("release"));
    qCDebug(KIO_M65) << name << url.path() << "rc" << rc << timer.elapsed() << "ms";
    if (rc == m65kio::OK) {
      done();
      return WorkerResult::pass();
    }
    if (rc == m65kio::NOT_IN_IMAGE) {
      // d81:/home/paul (e.g. going up from an image): the local folder, as KDE's archive workers do
      redirection(QUrl::fromLocalFile(url.path()));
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
    case m65kio::FILE_ALREADY_EXISTS: return WorkerResult::fail(KIO::ERR_FILE_ALREADY_EXIST, where);
    case m65kio::DIR_ALREADY_EXISTS: return WorkerResult::fail(KIO::ERR_DIR_ALREADY_EXIST, where);
    case m65kio::DIR_NOT_EMPTY: return WorkerResult::fail(KIO::ERR_CANNOT_RMDIR, where);
    case m65kio::DISK_FULL: return WorkerResult::fail(KIO::ERR_DISK_FULL, where);
    case m65kio::CANCELLED: return WorkerResult::fail(KIO::ERR_USER_CANCELED, where);
    case m65kio::READ_ONLY: return WorkerResult::fail(KIO::ERR_WRITE_ACCESS_DENIED, where);
    case m65kio::UNSUPPORTED: return WorkerResult::fail(KIO::ERR_UNSUPPORTED_ACTION, m_errorText);
    case m65kio::INTERNAL: return WorkerResult::fail(KIO::ERR_INTERNAL, m_errorText);
    default: return WorkerResult::fail(KIO::ERR_WORKER_DEFINED, m_errorText);  // texts written for users
    }
  }

  static KIO::UDSEntry entry(const QString &name, qint64 size, qint64 mtime, qint64 created, bool isDir, const QString &type,
                             const QString &mime, const QStringList &extras = {}) {
    KIO::UDSEntry e;
    e.reserveStrings(3);
    if (!mime.isEmpty()) {
      // e.g. application/x-cbm-basic: BASIC programs in disk images get "m65: Edit as BASIC text"
      e.fastInsert(KIO::UDSEntry::UDS_MIME_TYPE, mime);
    }
    if (!type.isEmpty()) {
      // shown in Dolphin's "Type" column instead of the MIME type's description (CBM names have
      // no extension to derive one from)
      e.fastInsert(KIO::UDSEntry::UDS_DISPLAY_TYPE, type);
    }
    e.reserveNumbers(5);
    e.fastInsert(KIO::UDSEntry::UDS_NAME, name);
    e.fastInsert(KIO::UDSEntry::UDS_FILE_TYPE, isDir ? S_IFDIR : S_IFREG);
    e.fastInsert(KIO::UDSEntry::UDS_SIZE, size);
    e.fastInsert(KIO::UDSEntry::UDS_MODIFICATION_TIME, mtime);
    if (created >= 0) {
      // in disk images the directory position (1, 2, …; CBM DOS has no times): "Sort By → Created"
      e.fastInsert(KIO::UDSEntry::UDS_CREATION_TIME, created);
    }
    e.fastInsert(KIO::UDSEntry::UDS_ACCESS, isDir ? 0755 : 0644);
    for (int i = 0; i < extras.size(); i++) {
      // m65.json "ExtraNames" (Disk, Blocks free): Dolphin's tooltips and Information panel
      e.fastInsert(KIO::UDSEntry::UDS_EXTRA + i, extras[i]);
    }
    return e;
  }

  // m65kio::Receiver
  void onListEntry(const QString &name, qint64 size, qint64 mtime, qint64 created, bool isDir, const QString &type,
                   const QString &mime, const QStringList &extras) override {
    listEntry(entry(name, size, mtime, created, isDir, type, mime, extras));
  }

  void onStatEntry(const QString &name, qint64 size, qint64 mtime, qint64 created, bool isDir, const QString &type,
                   const QString &mime, const QStringList &extras) override {
    m_stat = entry(name, size, mtime, created, isDir, type, mime, extras);
  }

  void onTotalSize(qint64 size) override { totalSize(size); }

  // False if the job was cancelled: KIO sends SIGTERM and kills the worker 5 s later, so the get
  // must end by itself for the session to be closed.
  bool onData(const QByteArray &d) override {
    if (wasKilled()) return false;
    if (!m_mimeSent) {
      mimeType(QMimeDatabase().mimeTypeForFileNameAndData(m_name, d).name());
      m_mimeSent = true;
    }
    data(d);
    m_processed += d.size();
    processedSize(m_processed);
    return !wasKilled();
  }

  QByteArray onReadData(bool *ok) override {
    if (m_firstData < 0) m_firstData = m_putTimer.elapsed();
    dataReq();
    QByteArray buffer;
    const int n = readData(buffer);
    *ok = n >= 0 && !wasKilled();
    if (*ok) m_received += buffer.size();
    return *ok ? buffer : QByteArray();
  }

  bool onCancelled() override { return wasKilled(); }

  void onError(int code, const QString &message) override {
    m_errorCode = code;
    m_errorText = message;
  }

  const QByteArray m_protocol;
  QString m_host;
  QElapsedTimer m_putTimer;
  qint64 m_firstData = -1;
  qint64 m_received = 0;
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
  M65Worker worker(argv[1], argv[2], argv[3]);
  worker.dispatchLoop();
  worker.release();
  return 0;
}

#include "worker.moc"
