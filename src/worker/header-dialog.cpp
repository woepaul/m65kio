// m65kio-header FOLDER-URL: "m65: Edit disk name and ID" (m65kio-image-folder.desktop, inside an
// opened disk image). A dialog with the disk name, disk ID and DOS type of the image the folder is
// in, read from and written to its __HEADER__ (three lines; m65fs's CbmFileSystem) through KIO, so
// on the card and locally alike. The header is in the image's top folder: from a D81 subfolder
// the dialog looks for it upwards.
//   m65kio-header m65:/GAMES/x.d81:        m65kio-header d81:/home/you/x.d81/sub
// Checked here: name up to 16 characters, ID and DOS type exactly 2 (in characters: PETSCII
// glyphs may be outside the BMP). Whether each character has a PETSCII equivalent only the
// worker knows: its error is shown and the dialog stays open.
#include <KIO/StoredTransferJob>
#include <QApplication>
#include <QDialog>
#include <QDialogButtonBox>
#include <QFormLayout>
#include <QIcon>
#include <QLabel>
#include <QLineEdit>
#include <QMessageBox>
#include <QPushButton>
#include <QUrl>

namespace {

qsizetype chars(const QString &s) {
  return s.toUcs4().size();
}

class HeaderDialog : public QDialog {
 public:
  HeaderDialog(const QUrl &url, const QStringList &lines) : url_(url) {
    QString image = url.adjusted(QUrl::RemoveFilename | QUrl::StripTrailingSlash).fileName();
    if (image.endsWith(QLatin1Char(':'))) {
      image.chop(1);  // m65:/GAMES/x.d81:/__HEADER__
    }
    setWindowTitle(QStringLiteral("m65: Disk name and ID — %1").arg(image));
    name_ = field(lines.value(0), QStringLiteral("up to 16 characters"));
    id_ = field(lines.value(1), QStringLiteral("2 characters"));
    dos_ = field(lines.value(2), QStringLiteral("2 characters (\"3d\" on a D81, \"2a\" on a D64)"));
    error_ = new QLabel;
    error_->setWordWrap(true);
    error_->setStyleSheet(QStringLiteral("color: palette(highlight)"));
    error_->hide();
    buttons_ = new QDialogButtonBox(QDialogButtonBox::Ok | QDialogButtonBox::Cancel);
    connect(buttons_, &QDialogButtonBox::accepted, this, &HeaderDialog::save);
    connect(buttons_, &QDialogButtonBox::rejected, this, &QDialog::reject);
    auto *form = new QFormLayout(this);
    form->addRow(QStringLiteral("Disk &name:"), name_);
    form->addRow(QStringLiteral("Disk &ID:"), id_);
    form->addRow(QStringLiteral("&DOS type:"), dos_);
    form->addRow(error_);
    form->addRow(buttons_);
    for (auto *e : {name_, id_, dos_}) {
      connect(e, &QLineEdit::textChanged, this, &HeaderDialog::check);
    }
    check();
    setMinimumWidth(420);
  }

 private:
  QLineEdit *field(const QString &text, const QString &hint) {
    auto *e = new QLineEdit(text);
    e->setPlaceholderText(hint);
    e->setToolTip(hint);
    return e;
  }

  void check() {
    QString problem;
    if (chars(name_->text()) > 16) {
      problem = QStringLiteral("The disk name has %1 characters, at most 16 fit.").arg(chars(name_->text()));
    } else if (chars(id_->text()) != 2) {
      problem = QStringLiteral("The disk ID has 2 characters (spaces count).");
    } else if (chars(dos_->text()) != 2) {
      problem = QStringLiteral("The DOS type has 2 characters.");
    }
    showProblem(problem);
    buttons_->button(QDialogButtonBox::Ok)->setEnabled(problem.isEmpty());
  }

  void showProblem(const QString &problem) {
    error_->setText(problem);
    error_->setVisible(!problem.isEmpty());
  }

  void save() {
    QByteArray text = (name_->text() + u'\n' + id_->text() + u'\n' + dos_->text() + u'\n').toUtf8();
    auto *job = KIO::storedPut(text, url_, -1, KIO::Overwrite | KIO::HideProgressInfo);
    setEnabled(false);
    bool ok = job->exec();
    setEnabled(true);
    if (ok) {
      accept();
    } else {
      showProblem(job->errorString());  // e.g. "the disk name has characters without a PETSCII equivalent: …"
    }
  }

  QUrl url_;
  QLineEdit *name_, *id_, *dos_;
  QLabel *error_;
  QDialogButtonBox *buttons_;
};

}  // namespace

int main(int argc, char **argv) {
  QApplication app(argc, argv);
  app.setApplicationName(QStringLiteral("m65kio-header"));
  app.setWindowIcon(QIcon::fromTheme(QStringLiteral("media-floppy")));
  if (argc != 2) {
    fprintf(stderr, "usage: m65kio-header FOLDER-URL\n");
    return 2;
  }
  // the folder's __HEADER__, else its parents' (a D81 subfolder: the image's top folder has it),
  // up to the image (m65:/…/x.d81: on the card; locally the worker refuses above the image)
  QUrl folder(QString::fromLocal8Bit(argv[1]), QUrl::TolerantMode);
  QUrl url;
  QString error;
  QByteArray data;
  for (int depth = 0; depth < 16; depth++) {
    QString path = folder.path();
    url = folder;
    url.setPath((path.endsWith(u'/') ? path : path + u'/') + QStringLiteral("__HEADER__"));
    auto *get = KIO::storedGet(url, KIO::NoReload, KIO::HideProgressInfo);
    if (get->exec()) {
      data = get->data();
      error.clear();
      break;
    }
    if (error.isEmpty()) {
      error = get->errorString();  // the first one: about the folder given
    }
    QString trimmed = path.endsWith(u'/') ? path.chopped(1) : path;
    if (trimmed.isEmpty() || trimmed.endsWith(u':')) {
      break;  // the root, or an image's top folder on the card: no further up
    }
    folder = folder.adjusted(QUrl::StripTrailingSlash).adjusted(QUrl::RemoveFilename);
  }
  if (!error.isEmpty()) {
    QMessageBox::critical(nullptr, QStringLiteral("m65: Disk name and ID"), error);
    return 1;
  }
  if (qEnvironmentVariableIsSet("M65KIO_DRY_RUN")) {  // tests: what would be edited
    printf("%s\n%s", qPrintable(url.toDisplayString()), data.constData());
    return 0;
  }
  HeaderDialog dialog(url, QString::fromUtf8(data).split(u'\n'));
  return dialog.exec() == QDialog::Accepted ? 0 : 1;
}
