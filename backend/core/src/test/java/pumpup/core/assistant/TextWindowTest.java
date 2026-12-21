package pumpup.core.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import module java.base;

import org.junit.jupiter.api.Test;

class TextWindowTest {

  /// A whole small file: the header, then each line numbered from 1.
  @Test
  void readsASmallFileWhole() {
    var read = TextWindow.read("a.txt", "one\ntwo\n", null, null);

    assertEquals("File: a.txt\nShowing lines 1-2 of 2\n\n     1\tone\n     2\ttwo\n", read);
  }

  /// The default window stops at 2,000 lines and says how many the file has.
  @Test
  void defaultWindowIs2000Lines() {
    var text = IntStream.rangeClosed(1, 2_500).mapToObj("line %d"::formatted).collect(Collectors.joining("\n"));

    var read = TextWindow.read("big.txt", text, null, null);

    assertTrue(read.startsWith("File: big.txt\nShowing lines 1-2000 of 2500\n\n"), read.substring(0, 60));
    assertTrue(read.endsWith("  2000\tline 2000\n"));
  }

  /// offset and limit pick the lines; a window past the end stops at the last line.
  @Test
  void offsetAndLimitPickTheLines() {
    var text = "a\nb\nc\nd\ne";

    assertEquals("File: f\nShowing lines 2-3 of 5\n\n     2\tb\n     3\tc\n", TextWindow.read("f", text, 2, 2));
    assertEquals("File: f\nShowing lines 4-5 of 5\n\n     4\td\n     5\te\n", TextWindow.read("f", text, 4, 10));
    assertEquals("No lines to read. File has 5 lines, but offset was 6", TextWindow.read("f", text, 6, null));
  }

  /// A line over 2,000 characters is cut with a marker.
  @Test
  void cutsALongLine() {
    var read = TextWindow.read("f", "x".repeat(2_500), null, null);

    assertTrue(read.endsWith("\t%s... (line truncated)\n".formatted("x".repeat(2_000))));
  }

  /// An empty file says so.
  @Test
  void saysAnEmptyFileIsEmpty() {
    assertEquals("File is empty: f", TextWindow.read("f", "", null, null));
  }
}
