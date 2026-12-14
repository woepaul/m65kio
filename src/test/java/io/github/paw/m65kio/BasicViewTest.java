package io.github.paw.m65kio;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.paw.m65fs.cbm.BasicLister.Dialect;
import io.github.paw.m65fs.cbm.BasicTokenizer;
import io.github.paw.m65fs.cbm.Petscii;
import java.util.ArrayList;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** {@link BasicView#looksLikeBasic}: BASIC on the card by its first sector. */
class BasicViewTest {

  private static byte[] program(int lines) throws Exception {
    var text = new ArrayList<String>();
    for (int i = 1; i <= lines; i++) {
      text.add(i * 10 + " PRINT \"LINE NUMBER " + i + " OF A PROGRAM THAT IS LONGER THAN A SECTOR\"");
    }
    return BasicTokenizer.tokenize(text, Dialect.BASIC_65, Petscii.Charset.UPPER, 0x2001);
  }

  @Test
  void aWholeSmallProgram() throws Exception {
    var prg = program(3);
    assertTrue(BasicView.looksLikeBasic(prg, prg.length));
  }

  @Test
  void theFirstSectorOfALongProgram() throws Exception {
    var prg = program(40);
    assertTrue(prg.length > 512);
    assertTrue(BasicView.looksLikeBasic(Arrays.copyOf(prg, 512), prg.length));
  }

  @Test
  void machineCodeAndBrokenLinks() throws Exception {
    byte[] mc = new byte[600];
    mc[0] = 0x00;
    mc[1] = (byte) 0xc0;                          // $C000: no BASIC load address
    assertFalse(BasicView.looksLikeBasic(Arrays.copyOf(mc, 512), mc.length));
    var prg = program(40);
    prg[2] = 0x01;                                // the first link points backwards
    prg[3] = 0x20;
    assertFalse(BasicView.looksLikeBasic(Arrays.copyOf(prg, 512), prg.length));
    var noZero = program(40);
    int second = ((noZero[2] & 0xff) | (noZero[3] & 0xff) << 8) - 0x2001 + 2;
    noZero[second - 1] = 'X';                     // the first line does not end in 0
    assertFalse(BasicView.looksLikeBasic(Arrays.copyOf(noZero, 512), noZero.length));
  }

  @Test
  void petsciiTextWithoutAnExtension() {
    // as m65:/TYPEME was: capitals at $61-$7A, small letters at $41-$5A, CR line ends
    byte[] typeme = {0x23, 0x20, 0x6d, 0x65, 0x67, 0x61, 0x36, 0x35, 0x20, 0x71, 0x55, 0x49, 0x43, 0x4b, 0x20,
        0x74, 0x49, 0x50, 0x53, 0x0d, (byte) 0xc1, 0x0d};
    assertTrue(View.Text.looksLikePetscii(typeme));
    assertFalse(View.Text.looksLikePetscii("a PC text\r\nwith CR LF\r\n".getBytes()), "LF: a PC text");
    assertFalse(View.Text.looksLikePetscii("no line end at all".getBytes()), "no CR");
    assertFalse(View.Text.looksLikePetscii(new byte[] {0x41, 0x0d, 0x00, 0x42}), "$00: data");
    byte[] noise = new byte[100];
    java.util.Arrays.fill(noise, (byte) 0x05);   // control codes
    noise[0] = 0x0d;
    assertFalse(View.Text.looksLikePetscii(noise), "mostly control codes");
  }
}
