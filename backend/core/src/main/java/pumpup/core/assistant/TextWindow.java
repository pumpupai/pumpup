package pumpup.core.assistant;

import module java.base;
import org.jspecify.annotations.Nullable;

/// A window of numbered lines over a text file for the chats' file reads, in agent-utils `FileSystemTools.read`'s
/// format.
final class TextWindow {

  static final int DEFAULT_LIMIT = 2_000;
  static final int MAX_LINE_CHARS = 2_000;

  private TextWindow() {
  }

  /// Lines `offset` (1-based, default 1) to `offset + limit - 1` (default 2,000 lines) of `text`, each prefixed by
  /// its number; a line over [#MAX_LINE_CHARS] characters is cut.
  static String read(String name, String text, @Nullable Integer offset, @Nullable Integer limit) {
    var lines = text.lines().toList();
    var start = Math.max(1, Objects.requireNonNullElse(offset, 1));
    var count = Objects.requireNonNullElse(limit, DEFAULT_LIMIT);
    return switch (lines.size()) {
      case 0 -> "File is empty: %s".formatted(name);
      case int n when start > n -> "No lines to read. File has %d lines, but offset was %d".formatted(n, start);
      case int _ -> mkWindow(name, lines, start, count);
    };
  }

  /// The header, then up to `count` of `lines` from line `start`, each with its number.
  private static String mkWindow(String name, List<String> lines, int start, int count) {
    var window = lines.subList(start - 1, Math.min(lines.size(), start - 1 + count));
    var out = new StringBuilder();
    out.append("File: %s\n".formatted(name));
    out.append("Showing lines %d-%d of %d\n\n".formatted(start, start + window.size() - 1, lines.size()));
    for (var i = 0; i < window.size(); i++)
      out.append("%6d\t%s\n".formatted(start + i, mkLine(window.get(i))));
    return out.toString();
  }

  /// `line`, cut to [#MAX_LINE_CHARS] characters with a marker saying so.
  private static String mkLine(String line) {
    return line.length() <= MAX_LINE_CHARS ? line
        : "%s... (line truncated)".formatted(line.substring(0, MAX_LINE_CHARS));
  }
}
