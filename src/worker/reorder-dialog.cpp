// m65kio-reorder FOLDER-URL: "m65: Reorder entries" (m65kio-reorder.desktop, on folders in disk
// images). A dialog with the folder's entries in directory order, to put in another order by drag
// and drop or with the keyboard; OK writes the new order to the folder's __ENTRY_SEQUENCE__
// (m65fs: the names one per line) through KIO, so on the card and locally alike, then tells every
// KIO client (Dolphin) that this folder changed (the URL as Dolphin gave it), so its views reload
// it as with F5.
//   m65kio-reorder m65:/GAMES/x.d81:/        m65kio-reorder d81:/home/you/x.d81/sub
#include <KDirNotify>
#include <KIO/StoredTransferJob>
#include <QAbstractItemView>
#include <QApplication>
#include <QDialog>
#include <QDialogButtonBox>
#include <QFontDatabase>
#include <QGridLayout>
#include <QIcon>
#include <QLabel>
#include <QListWidget>
#include <QMessageBox>
#include <QPushButton>
#include <QShortcut>
#include <QUrl>
#include <QVBoxLayout>

namespace {

class ReorderDialog : public QDialog {
 public:
  ReorderDialog(const QUrl &folder, const QUrl &url, const QStringList &names) : folder_(folder), url_(url) {
    QString dir = folder.adjusted(QUrl::StripTrailingSlash).fileName();
    if (dir.endsWith(QLatin1Char(':'))) {
      dir.chop(1);  // m65:/GAMES/x.d81:/
    }
    setWindowTitle(QStringLiteral("m65: Order of entries — %1").arg(dir));
    auto *hint = new QLabel(QStringLiteral(
        "Drag entries to their place, or move the selected ones with Ctrl+Up / Ctrl+Down "
        "(Ctrl+Home / Ctrl+End: to the top / bottom)."));
    hint->setWordWrap(true);
    list_ = new QListWidget;
    list_->addItems(names);
    list_->setSelectionMode(QAbstractItemView::ExtendedSelection);
    list_->setDragDropMode(QAbstractItemView::InternalMove);
    list_->setDefaultDropAction(Qt::MoveAction);
    list_->setCurrentRow(0);
    list_->setFont(QFontDatabase::systemFont(QFontDatabase::FixedFont));  // as DIR: one column of names
    auto *up = button(QStringLiteral("go-up"), QStringLiteral("Move &up"), QKeySequence(Qt::CTRL | Qt::Key_Up),
                      [this] { move(-1); });
    auto *down = button(QStringLiteral("go-down"), QStringLiteral("Move &down"), QKeySequence(Qt::CTRL | Qt::Key_Down),
                        [this] { move(1); });
    auto *top = button(QStringLiteral("go-top"), QStringLiteral("To the &top"), QKeySequence(Qt::CTRL | Qt::Key_Home),
                       [this] { toEnd(true); });
    auto *bottom = button(QStringLiteral("go-bottom"), QStringLiteral("To the &bottom"),
                          QKeySequence(Qt::CTRL | Qt::Key_End), [this] { toEnd(false); });
    error_ = new QLabel;
    error_->setWordWrap(true);
    error_->hide();
    buttons_ = new QDialogButtonBox(QDialogButtonBox::Ok | QDialogButtonBox::Cancel);
    connect(buttons_, &QDialogButtonBox::accepted, this, &ReorderDialog::save);
    connect(buttons_, &QDialogButtonBox::rejected, this, &QDialog::reject);
    auto *side = new QVBoxLayout;
    for (auto *b : {up, down, top, bottom}) {
      side->addWidget(b);
    }
    side->addStretch();
    auto *grid = new QGridLayout(this);
    grid->addWidget(hint, 0, 0, 1, 2);
    grid->addWidget(list_, 1, 0);
    grid->addLayout(side, 1, 1);
    grid->addWidget(error_, 2, 0, 1, 2);
    grid->addWidget(buttons_, 3, 0, 1, 2);
    resize(420, 480);
  }

 private:
  template <typename F>
  QPushButton *button(const QString &icon, const QString &text, const QKeySequence &key, F action) {
    auto *b = new QPushButton(QIcon::fromTheme(icon), text);
    b->setToolTip(key.toString(QKeySequence::NativeText));
    connect(b, &QPushButton::clicked, this, action);
    // also while the list has the focus (it would take Ctrl+Up/Down for moving the cursor)
    auto *s = new QShortcut(key, this);
    s->setContext(Qt::WindowShortcut);
    connect(s, &QShortcut::activated, this, action);
    return b;
  }

  /** The selected rows, in order. */
  QList<int> selectedRows() const {
    QList<int> rows;
    for (int i = 0; i < list_->count(); i++) {
      if (list_->item(i)->isSelected()) {
        rows << i;
      }
    }
    return rows;
  }

  /** Takes the entries at {@code rows} (ascending) out of the list. */
  QList<QListWidgetItem *> take(const QList<int> &rows) {
    QList<QListWidgetItem *> items;
    for (int i = rows.size() - 1; i >= 0; i--) {
      items.prepend(list_->takeItem(rows[i]));
    }
    return items;
  }

  void select(const QList<QListWidgetItem *> &items, QListWidgetItem *current) {
    list_->clearSelection();
    for (auto *item : items) {
      item->setSelected(true);
    }
    list_->setCurrentItem(current, QItemSelectionModel::NoUpdate);
    list_->scrollToItem(current);
  }

  /** Moves the selected entries one row up ({@code by} -1) or down (1), as a block with its gaps. */
  void move(int by) {
    auto rows = selectedRows();
    if (rows.isEmpty() || (by < 0 && rows.first() == 0) || (by > 0 && rows.last() == list_->count() - 1)) {
      return;
    }
    auto items = take(rows);
    for (int i = 0; i < items.size(); i++) {  // ascending: each row is its final place
      list_->insertItem(rows[i] + by, items[i]);
    }
    select(items, by < 0 ? items.first() : items.last());
  }

  /** Moves the selected entries to the top or the bottom, together, in their order. */
  void toEnd(bool top) {
    auto rows = selectedRows();
    if (rows.isEmpty()) {
      return;
    }
    auto items = take(rows);
    for (int i = 0; i < items.size(); i++) {
      list_->insertItem(top ? i : list_->count(), items[i]);
    }
    select(items, top ? items.first() : items.last());
  }

  void save() {
    QStringList names;
    for (int i = 0; i < list_->count(); i++) {
      names << list_->item(i)->text();
    }
    auto *job = KIO::storedPut((names.join(u'\n') + u'\n').toUtf8(), url_, -1, KIO::Overwrite | KIO::HideProgressInfo);
    setEnabled(false);
    bool ok = job->exec();
    setEnabled(true);
    if (!ok) {
      error_->setText(job->errorString());
      error_->show();
      return;
    }
    // Dolphin reloads the folder (as F5): the entries' positions ("Sort By → Created") changed
    org::kde::KDirNotify::emitFilesAdded(folder_);
    accept();
  }

  QUrl folder_, url_;
  QListWidget *list_;
  QLabel *error_;
  QDialogButtonBox *buttons_;
};

}  // namespace

int main(int argc, char **argv) {
  QApplication app(argc, argv);
  app.setApplicationName(QStringLiteral("m65kio-reorder"));
  app.setWindowIcon(QIcon::fromTheme(QStringLiteral("view-sort")));
  if (argc != 2) {
    fprintf(stderr, "usage: m65kio-reorder FOLDER-URL\n");
    return 2;
  }
  QUrl folder(QString::fromLocal8Bit(argv[1]), QUrl::TolerantMode);
  QUrl url = folder;
  QString path = folder.path();
  if (!path.endsWith(u'/')) {
    path += u'/';
  }
  url.setPath(path + QStringLiteral("__ENTRY_SEQUENCE__"));
  auto *get = KIO::storedGet(url, KIO::NoReload, KIO::HideProgressInfo);
  if (!get->exec()) {
    QMessageBox::critical(nullptr, QStringLiteral("m65: Order of entries"), get->errorString());
    return 1;
  }
  QStringList names = QString::fromUtf8(get->data()).split(u'\n');
  while (!names.isEmpty() && names.last().isEmpty()) {
    names.removeLast();
  }
  if (qEnvironmentVariableIsSet("M65KIO_DRY_RUN")) {  // tests: what would be edited
    printf("%s\n%s\n", qPrintable(url.toDisplayString()), qPrintable(names.join(u'\n')));
    return 0;
  }
  ReorderDialog dialog(folder, url, names);
  return dialog.exec() == QDialog::Accepted ? 0 : 1;
}
