package pumpup.domain.run;

import module java.base;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;

import pumpup.domain.common.Types;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.run.RunTypes.RunFiles;

import static org.junit.jupiter.api.Assertions.*;

/// Unit test: `Field`'s compact-ctor invariants — the only guard against a bad elicitation form, since
/// declarations are authored at runtime (agent tool calls, the seeder) with no other validation gate.
/// Also `Attachment`'s label invariant and its label-keyed union.
class FieldInvariantsTest {

  /// Compact-ctor invariant spot checks — bad declarations fail at construction, not at answer time.
  @Test
  void fieldInvariantsRejectBadDeclarations() {
    assertThrows(IllegalArgumentException.class,
        () -> new Field.Slider("s", "S", null, false, 10.0, 1.0, null));
    assertThrows(IllegalArgumentException.class,
        () -> new Field.Text("t", "T", null, false, 5, 2, null));
  }

  /// Tripwire: victools reads only the static `@JsonSubTypes` list, so an arm missing from it silently
  /// vanishes from the agent's elicitation tool schema (the reflective wire module would still work).
  @Test
  void jsonSubTypesListsEveryFieldArm() {
    var subTypes = Field.class.getAnnotation(JsonSubTypes.class).value();
    var declared = Arrays.stream(Field.class.getPermittedSubclasses()).map(Class::getSimpleName)
        .collect(Collectors.toSet());
    var listed = Arrays.stream(subTypes).map(t -> t.value().getSimpleName()).collect(Collectors.toSet());
    assertEquals(declared, listed);
    for (var t : subTypes)
      assertEquals(t.value().getSimpleName(), t.name());
  }

  /// An attachment label that isn't a plain file name is rejected at construction.
  @Test
  void aLabelThatIsNotAPlainFileNameIsRejected() {
    var id = new ObjectId();

    assertThrows(IllegalArgumentException.class, () -> new Attachment(id, "q1/report.md"));
    assertThrows(IllegalArgumentException.class, () -> new Attachment(id, ".."));
  }

  /// The union keeps existing order and appends new labels; a repeated entry dedups, and a same label — from
  /// either list, or twice in one batch — keeps the last and reports each displaced upload for release.
  @Test
  void mkUnionIsLabelKeyedAndReportsTheDisplaced() {
    var a = new Attachment(new ObjectId(), "a.txt");
    var b = new Attachment(new ObjectId(), "b.txt");
    var bNew = new Attachment(new ObjectId(), "b.txt");
    var c = new Attachment(new ObjectId(), "c.txt");
    var dFirst = new Attachment(new ObjectId(), "d.txt");
    var dLast = new Attachment(new ObjectId(), "d.txt");

    var union = Types.Attachment.mkUnion(List.of(a, b), List.of(bNew, c, c, dFirst, dLast));

    assertEquals(List.of(a, bNew, c, dLast), union.first());
    assertEquals(List.of(b.uploadId(), dFirst.uploadId()), union.second());
  }

  /// A file added to one area leaves the other, moved or replaced; a same-label file in its own area is
  /// replaced; untouched files stay where they are.
  @Test
  void runFilesKeepALabelInOneArea() {
    var notes = new Attachment(new ObjectId(), "notes.md");
    var report = new Attachment(new ObjectId(), "report.md");
    var chart = new Attachment(new ObjectId(), "chart.png");
    var chartNew = new Attachment(new ObjectId(), "chart.png");
    var summary = new Attachment(new ObjectId(), "summary.md");
    var summaryDraft = new Attachment(new ObjectId(), "summary.md");
    var before = new RunFiles(List.of(notes, report), List.of(chart, summary));

    // report is published as it is, chart is replaced in place, summary goes back to working as a new draft
    var after = before.addFiles(new RunFiles(List.of(summaryDraft), List.of(report, chartNew)));

    assertEquals(List.of(notes, summaryDraft), after.working());
    assertEquals(List.of(chartNew, report), after.output());
    assertFalse(after.uploadIds().contains(chart.uploadId()), "the replaced upload is on the run no longer");
  }
}
