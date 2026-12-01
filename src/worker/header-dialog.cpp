// m65kio-header URL: "m65: Edit disk name and ID" (m65kio-open-image --header). A dialog with the
// disk name, disk ID and DOS type of a disk image, read from and written to its __HEADER__
// (three lines; m65fs's CbmFileSystem) through KIO, so on the card and locally alike.
//   m65kio-header m65:/GAMES/x.d81:/__HEADER__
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
    fprintf(stderr, "usage: m65kio-header URL-OF-__HEADER__\n");
    return 2;
  }
  QUrl url(QString::fromLocal8Bit(argv[1]), QUrl::TolerantMode);
  auto *get = KIO::storedGet(url, KIO::NoReload, KIO::HideProgressInfo);
  if (!get->exec()) {
    QMessageBox::critical(nullptr, QStringLiteral("m65: Disk name and ID"), get->errorString());
    return 1;
  }
  HeaderDialog dialog(url, QString::fromUtf8(get->data()).split(u'\n'));
  return dialog.exec() == QDialog::Accepted ? 0 : 1;
}
