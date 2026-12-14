package io.github.paw.m65kio;

import io.github.paw.m65fs.cbm.Petscii;
import io.github.paw.m65fs.cbm.PetsciiText;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * A file shown as editable text: {@code hello.__BASIC__}, {@code notes.__TEXT__} or
 * {@code notes.__TEXT_UPPER__} next to the file (unlisted) is its text; writing it converts the text
 * back into the file. The right-click entries "m65: Edit as BASIC text" and "m65: Edit as
 * PETSCII text" open them in the text editor.
 */
sealed interface View {

  /** Appended to the file's name. */
  String suffix();

  /** The file's content as text (UTF-8). */
  byte[] show(byte[] content, String name) throws IOException;

  /** {@code text} converted back, for the file whose content is {@code original}. */
  byte[] store(byte[] text, byte[] original, String name) throws IOException;

  View[] ALL = {new Basic(), new Text(Petscii.Charset.LOWER, ".__TEXT__"),
      new Text(Petscii.Charset.UPPER, ".__TEXT_UPPER__")};

  /** A view's path split into the view and the file's path ({@code /a/hello.__BASIC__} -> {@code /a/hello}). */
  record Found(View view, String file) {}

  static Optional<Found> of(String path) {
    for (var v : ALL) {
      String s = v.suffix();
      if (path.endsWith(s) && path.length() > s.length() && !path.endsWith("/" + s)) {
        return Optional.of(new Found(v, path.substring(0, path.length() - s.length())));
      }
    }
    return Optional.empty();
  }

  /** A BASIC program as its listing ({@link BasicView}). */
  record Basic() implements View {
    @Override
    public String suffix() {
      return BasicView.SUFFIX;
    }

    @Override
    public byte[] show(byte[] content, String name) throws IOException {
      return BasicView.text(content, name);
    }

    @Override
    public byte[] store(byte[] text, byte[] original, String name) throws IOException {
      return BasicView.tokenize(text, original, name);
    }
  }

  /** PETSCII text in one of the two character sets ({@link PetsciiText}). */
  record Text(Petscii.Charset charset, String suffix) implements View {

    /**
     * The MIME type m65kio gives SEQ files in disk images, card files without an extension that
     * look like PETSCII text ({@link #looksLikePetscii}); {@code *.seq} elsewhere by name.
     */
    static final String MIME = "application/x-cbm-seq";

    /**
     * Whether {@code head} (a file's first bytes) looks like PETSCII text, such as a file for
     * the MEGA65's {@code TYPE}: CR line ends, no LF (a PC text) and no $00 (data), and at least
     * 90 % printable PETSCII ($20-$7F, $A0-$FF) or CR.
     */
    static boolean looksLikePetscii(byte[] head) {
      int printable = 0;
      boolean cr = false;
      for (byte b : head) {
        int c = b & 0xff;
        if (c == 0x00 || c == 0x0a) {
          return false;
        }
        if (c == 0x0d) {
          cr = true;
          printable++;
        } else if (c >= 0x20 && c <= 0x7f || c >= 0xa0) {
          printable++;
        }
      }
      return cr && printable * 10 >= head.length * 9;
    }

    @Override
    public byte[] show(byte[] content, String name) {
      return PetsciiText.decode(content, charset).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public byte[] store(byte[] text, byte[] original, String name) throws IOException {
      try {
        // duplicate glyphs (capitals at $61-$7A in an ASCII-converted text) in the form the original uses
        return PetsciiText.encode(new String(text, StandardCharsets.UTF_8), charset, original);
      } catch (PetsciiText.EncodingException e) {
        throw new MessageException(name + ": not saved, " + e.getMessage());
      }
    }
  }
}
