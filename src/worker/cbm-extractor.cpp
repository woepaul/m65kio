// The disk name, ID, DOS type and blocks free of Commodore disk images (D64, D71, D81, D80, D82)
// for KDE's file metadata: Dolphin's tooltips and Information panel, Baloo's search. Reads the
// header and the BAM straight from the file (the layouts as m65fs's cbm formats; the name as
// m65fs's Petscii.toName in the lower/upper case set, as the m65kio worker shows names).
//   Title:   my games | mg | 3d
//   Description: 3160 blocks free
// Only local files: Dolphin runs extractors for those only (images on the card: the worker).
#include <KFileMetaData/ExtractionResult>
#include <KFileMetaData/ExtractorPlugin>
#include <QFile>
#include <optional>

using namespace KFileMetaData;

namespace {

// m65fs's Petscii.toName, lower/upper case set, one code point per PETSCII byte (generated)
const char32_t PETSCII[256] = {
    0xe000, 0xe001, 0xe002, 0xe003, 0xe004, 0xe005, 0xe006, 0xe007,
    0xe008, 0xe009, 0xe00a, 0xe00b, 0xe00c, 0xe00d, 0xe00e, 0xe00f,
    0xe010, 0xe011, 0xe012, 0xe013, 0xe014, 0xe015, 0xe016, 0xe017,
    0xe018, 0xe019, 0xe01a, 0xe01b, 0xe01c, 0xe01d, 0xe01e, 0xe01f,
    0x0020, 0x0021, 0x0022, 0x0023, 0x0024, 0x0025, 0x0026, 0x0027,
    0x0028, 0x0029, 0x002a, 0x002b, 0x002c, 0x002d, 0x002e, 0x2215,
    0x0030, 0x0031, 0x0032, 0x0033, 0x0034, 0x0035, 0x0036, 0x0037,
    0x0038, 0x0039, 0x003a, 0x003b, 0x003c, 0x003d, 0x003e, 0x003f,
    0x0040, 0x0061, 0x0062, 0x0063, 0x0064, 0x0065, 0x0066, 0x0067,
    0x0068, 0x0069, 0x006a, 0x006b, 0x006c, 0x006d, 0x006e, 0x006f,
    0x0070, 0x0071, 0x0072, 0x0073, 0x0074, 0x0075, 0x0076, 0x0077,
    0x0078, 0x0079, 0x007a, 0x005b, 0x00a3, 0x005d, 0x2191, 0x2190,
    0xe060, 0xe061, 0xe062, 0xe063, 0xe064, 0xe065, 0xe066, 0xe067,
    0xe068, 0xe069, 0xe06a, 0xe06b, 0xe06c, 0xe06d, 0xe06e, 0xe06f,
    0xe070, 0xe071, 0xe072, 0xe073, 0xe074, 0xe075, 0xe076, 0xe077,
    0xe078, 0xe079, 0xe07a, 0xe07b, 0xe07c, 0xe07d, 0xe07e, 0xe07f,
    0xe080, 0xe081, 0xe082, 0xe083, 0xe084, 0xe085, 0xe086, 0xe087,
    0xe088, 0xe089, 0xe08a, 0xe08b, 0xe08c, 0xe08d, 0xe08e, 0xe08f,
    0xe090, 0xe091, 0xe092, 0xe093, 0xe094, 0xe095, 0xe096, 0xe097,
    0xe098, 0xe099, 0xe09a, 0xe09b, 0xe09c, 0xe09d, 0xe09e, 0xe09f,
    0x00a0, 0x258c, 0x2584, 0x2594, 0x2581, 0x258f, 0x2592, 0x2595,
    0x1fb8f, 0x1fb99, 0x1fb87, 0x251c, 0x2597, 0x2514, 0x2510, 0x2582,
    0x250c, 0x2534, 0x252c, 0x2524, 0x258e, 0x258d, 0x1fb88, 0x1fb82,
    0x1fb83, 0x2583, 0x2713, 0x2596, 0x259d, 0x2518, 0x2598, 0x259a,
    0x2500, 0x0041, 0x0042, 0x0043, 0x0044, 0x0045, 0x0046, 0x0047,
    0x0048, 0x0049, 0x004a, 0x004b, 0x004c, 0x004d, 0x004e, 0x004f,
    0x0050, 0x0051, 0x0052, 0x0053, 0x0054, 0x0055, 0x0056, 0x0057,
    0x0058, 0x0059, 0x005a, 0x253c, 0x1fb8c, 0x2502, 0x1fb96, 0x1fb98,
    0xe0e0, 0xe0e1, 0xe0e2, 0xe0e3, 0xe0e4, 0xe0e5, 0xe0e6, 0xe0e7,
    0xe0e8, 0xe0e9, 0xe0ea, 0xe0eb, 0xe0ec, 0xe0ed, 0xe0ee, 0xe0ef,
    0xe0f0, 0xe0f1, 0xe0f2, 0xe0f3, 0xe0f4, 0xe0f5, 0xe0f6, 0xe0f7,
    0xe0f8, 0xe0f9, 0xe0fa, 0xe0fb, 0xe0fc, 0xe0fd, 0xe0fe, 0xe0ff
};

int sectors1541(int track) {
  return track <= 17 ? 21 : track <= 24 ? 19 : track <= 30 ? 18 : 17;
}

int sectors8050(int track) {
  return track <= 39 ? 29 : track <= 53 ? 27 : track <= 64 ? 25 : 23;
}

/** A format: its sectors per track, header, where the name is, and how to count free blocks. */
struct Format {
  enum Kind { D64, D71, D81, D80, D82 } kind;
  int tracks;

  int sectors(int track) const {
    switch (kind) {
    case D64: return sectors1541(track);
    case D71: return sectors1541(track <= 35 ? track : track - 35);
    case D81: return 40;
    case D80: return sectors8050(track);
    case D82: return sectors8050(track <= 77 ? track : track - 77);
    }
    return 0;
  }

  qint64 offset(int track, int sector) const {
    qint64 o = 0;
    for (int t = 1; t < track; t++) {
      o += sectors(t);
    }
    return (o + sector) * 256;
  }

  long long size() const {
    return offset(tracks + 1, 0);
  }

  int headerTrack() const { return kind == D81 ? 40 : kind == D80 || kind == D82 ? 39 : 18; }
  int nameOffset() const { return kind == D81 ? 0x04 : kind == D80 || kind == D82 ? 0x06 : 0x90; }
  int idOffset() const { return nameOffset() + 0x12; }
  int dosTypeOffset() const { return nameOffset() + 0x15; }
  bool countsAsFree(int track) const {  // as DIR: not the directory track (a 1571: nor track 53)
    return track != headerTrack() && !(kind == D71 && track == 53);
  }
};

/** The format of an image of {@code size} bytes (also with an error block: a byte per sector). */
std::optional<Format> probe(qint64 size) {
  for (Format f : {Format{Format::D64, 35}, Format{Format::D64, 40}, Format{Format::D64, 42},
                   Format{Format::D71, 70}, Format{Format::D81, 80}, Format{Format::D80, 77},
                   Format{Format::D82, 154}}) {
    if (size == f.size() || size == f.size() + f.size() / 256) {
      return f;
    }
  }
  return std::nullopt;
}

QString name(const QByteArray &sector, int offset, int length) {
  QString s;
  for (int i = 0; i < length; i++) {
    auto b = quint8(sector[offset + i]);
    if (b == 0xa0) {  // shifted space: the padding
      break;
    }
    char32_t cp = PETSCII[b];
    s += QString::fromUcs4(&cp, 1);
  }
  return s;
}

}  // namespace

class CbmDiskExtractor : public ExtractorPlugin {
  Q_OBJECT
  Q_PLUGIN_METADATA(IID kfilemetadata_extractor_iid FILE "cbm-extractor.json")
  Q_INTERFACES(KFileMetaData::ExtractorPlugin)

 public:
  explicit CbmDiskExtractor(QObject *parent = nullptr) : ExtractorPlugin(parent) {}

  QStringList mimetypes() const override {
    return {QStringLiteral("application/x-commodore-d64-disk"), QStringLiteral("application/x-commodore-d71-disk"),
            QStringLiteral("application/x-commodore-d81-disk"), QStringLiteral("application/x-commodore-d80-disk"),
            QStringLiteral("application/x-commodore-d82-disk")};
  }

  void extract(ExtractionResult *result) override {
    QFile file(result->inputUrl());
    if (!file.open(QIODevice::ReadOnly)) {
      return;
    }
    auto format = probe(file.size());
    if (!format) {
      return;  // not a disk image of a known size
    }
    auto read = [&](int track, int sector) {
      file.seek(format->offset(track, sector));
      return file.read(256);
    };
    QByteArray header = read(format->headerTrack(), 0);
    if (header.size() != 256) {
      return;
    }
    if (!result->inputFlags().testFlag(ExtractionResult::ExtractMetaData)) {
      return;
    }
    const QString title = name(header, format->nameOffset(), 16) + QStringLiteral(" | ")
                          + name(header, format->idOffset(), 2) + QStringLiteral(" | ")
                          + name(header, format->dosTypeOffset(), 2);
    result->add(Property::Title, title);
    long free = 0;
    switch (format->kind) {
    case Format::D64:  // tracks 1-35 in the header (a stock drive counts no more)
    case Format::D71:
      for (int t = 1; t <= 35; t++) {
        free += format->countsAsFree(t) ? quint8(header[4 + 4 * (t - 1)]) : 0;
      }
      if (format->kind == Format::D71) {  // the second side's counts: header $DD-$FF
        for (int t = 36; t <= 70; t++) {
          free += format->countsAsFree(t) ? quint8(header[0xdd + t - 36]) : 0;
        }
      }
      break;
    case Format::D81: {  // 40/1: tracks 1-40, 40/2: 41-80, 6 bytes each from $10
      QByteArray bam[2] = {read(40, 1), read(40, 2)};
      for (int t = 1; t <= 80; t++) {
        const QByteArray &b = bam[t <= 40 ? 0 : 1];
        if (b.size() == 256 && format->countsAsFree(t)) {
          free += quint8(b[0x10 + 6 * ((t - 1) % 40)]);
        }
      }
      break;
    }
    case Format::D80:
    case Format::D82: {  // 50 tracks per BAM sector (38/0, 38/3, …), 5 bytes each from 6
      for (int t = 1; t <= format->tracks; t++) {
        if ((t - 1) % 50 == 0) {
          header = read(38, 3 * ((t - 1) / 50));
        }
        if (header.size() == 256 && format->countsAsFree(t)) {
          free += quint8(header[6 + 5 * ((t - 1) % 50)]);
        }
      }
      break;
    }
    }
    result->add(Property::Description, QStringLiteral("%1 blocks free").arg(free));  // (KDE hides Comment by default)
  }
};

#include "cbm-extractor.moc"
