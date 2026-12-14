package io.github.paw.m65kio;

import io.github.paw.m65fs.cbm.BasicLister;
import io.github.paw.m65fs.cbm.BasicLister.Dialect;
import io.github.paw.m65fs.cbm.BasicTokenizer;
import io.github.paw.m65fs.cbm.Petscii;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

/**
 * A BASIC program as text ({@link View.Basic}): {@code hello.__BASIC__} next to {@code hello} (unlisted) is its listing,
 * as {@code m65.cat -b} prints it (keywords in capitals, petcat's {@code {clr}} names); writing it
 * tokenizes the text back into {@code hello}, with the program's load address and dialect. The
 * right-click entry "m65: Edit as BASIC text" opens it in the text editor.
 */
final class BasicView {

  /** Appended to a program's name: {@code hello.__BASIC__}. */
  static final String SUFFIX = ".__BASIC__";

  /** The MIME type m65kio gives BASIC programs in disk images (m65kio-mime.xml). */
  static final String MIME = "application/x-cbm-basic";

  /** As after power-on: keywords in capitals, as on the screen and in {@code m65.cat -b}. */
  private static final Petscii.Charset CHARSET = Petscii.Charset.UPPER;

  private BasicView() {}

  /** The dialect of {@code prg} if it is a BASIC program (a usual load address, lines that list). */
  static Optional<Dialect> dialect(byte[] prg) {
    if (prg.length < 4) {
      return Optional.empty();
    }
    var dialect = Dialect.forLoadAddress(loadAddress(prg));
    try {
      if (dialect.isPresent()) {
        BasicLister.list(prg, dialect.get(), CHARSET);
      }
      return dialect;
    } catch (BasicLister.NotBasicException e) {
      return Optional.empty();
    }
  }

  /**
   * Whether a program whose first bytes are {@code head} ({@code size} bytes in all) looks like
   * BASIC, without reading the rest: a usual load address and a chain of line links that holds as
   * far as {@code head} goes (each link forward, the line before it ending in 0), or ends. The
   * whole file in {@code head}: as {@link #dialect}.
   */
  static boolean looksLikeBasic(byte[] head, long size) {
    if (head.length >= size) {
      return dialect(head).isPresent();
    }
    if (head.length < 4 || Dialect.forLoadAddress(loadAddress(head)).isEmpty()) {
      return false;
    }
    int load = loadAddress(head);
    int pos = 2;                                  // the first line's link
    int lines = 0;
    while (pos + 4 <= head.length) {
      int link = (head[pos] & 0xff) | (head[pos + 1] & 0xff) << 8;
      if (link == 0) {
        return true;                              // the end of the program
      }
      int next = link - load + 2;
      if (next <= pos + 4 || next > size) {
        return false;
      }
      if (next - 1 < head.length && head[next - 1] != 0) {
        return false;                             // a line ends in 0
      }
      pos = next;
      lines++;
    }
    return lines > 0;
  }

  /** The listing of {@code prg}, one line per BASIC line (UTF-8). */
  static byte[] text(byte[] prg, String name) throws IOException {
    var dialect = dialect(prg).orElseThrow(() -> new NotBasicException(name));
    try {
      var lines = BasicLister.list(prg, dialect, CHARSET);
      return (String.join("\n", lines) + (lines.isEmpty() ? "" : "\n")).getBytes(StandardCharsets.UTF_8);
    } catch (BasicLister.NotBasicException e) {
      throw new NotBasicException(name);
    }
  }

  /** {@code text} tokenized like {@code original} (its dialect and load address). */
  static byte[] tokenize(byte[] text, byte[] original, String name) throws IOException {
    var dialect = dialect(original).orElseThrow(() -> new NotBasicException(name));
    var lines = List.of(new String(text, StandardCharsets.UTF_8).split("\r?\n"));
    try {
      return BasicTokenizer.tokenize(lines.stream().filter(l -> !l.isBlank()).toList(), dialect, CHARSET,
          loadAddress(original));
    } catch (BasicTokenizer.SyntaxException e) {
      throw new MessageException(name + ": not saved, " + e.getMessage());
    }
  }

  private static int loadAddress(byte[] prg) {
    return (prg[0] & 0xff) | (prg[1] & 0xff) << 8;
  }

  /** The file is no BASIC program (machine code, data, or damaged). */
  static final class NotBasicException extends MessageException {
    private static final long serialVersionUID = 1L;

    NotBasicException(String name) {
      super(name + " is not a BASIC program");
    }
  }
}
