package pumpup.domain.run;

import module java.base;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.pumpup.jrpc.api.RpcUnion;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.annotation.Immutable;

import pumpup.domain.common.Types;
import pumpup.domain.common.Types.Attachment;

/// Structured HITL value types shared by the approval / elicitation [Event.Payload] arms. They travel on
/// the SPA RPC wire and in the assistant tools directly — no DTO mirror; camelCase fields and UPPER_SNAKE enum values
/// are
/// the shared default, persisted independently by Spring Data. [Field] alone carries explicit polymorphism
/// annotations for the agent tool schemas. Named `RunTypes` to avoid shadowing [pumpup.domain.common.Types].
public final class RunTypes {
  private RunTypes() {
  }

  /// A run's files in its two writable areas. A label is in one area at a time.
  public record RunFiles(List<Attachment> working, List<Attachment> output) {

    /// Add `added` area by area: a same-label file is replaced, and a file added to one area leaves the other.
    public RunFiles addFiles(RunFiles added) {
      var workingKept = filesWithoutLabels(working, added.output());
      var outputKept = filesWithoutLabels(output, added.working());
      var working1 = Types.Attachment.mkUnion(workingKept, added.working()).first();
      var output1 = Types.Attachment.mkUnion(outputKept, added.output()).first();
      return new RunFiles(working1, output1);
    }

    /// These files minus the output files labelled `labels`.
    public RunFiles removeOutputFiles(List<String> labels) {
      var kept = output.stream().filter(a -> !labels.contains(a.label())).toList();
      return new RunFiles(working, kept);
    }

    /// `files` minus every file whose label is in `labelled`.
    private static List<Attachment> filesWithoutLabels(List<Attachment> files, List<Attachment> labelled) {
      var labels = labelled.stream().map(Types.Attachment::label).collect(Collectors.toSet());
      return files.stream().filter(a -> !labels.contains(a.label())).toList();
    }

    /// The upload ids of both areas.
    public Set<ObjectId> uploadIds() {
      return Stream.concat(working.stream(), output.stream()).map(Types.Attachment::uploadId)
          .collect(Collectors.toSet());
    }
  }

  /// What a run was started with, and what it publishes. Same shape on purpose: a sub-agent call passes one
  /// to the other.
  ///
  /// @param data Key-value case fields.
  /// @param files Named files, keyed by label.
  /// @param text Free text (markdown): the starter's request on input, the result on output; `""` = none.
  public record RunData(Document data, List<Attachment> files, String text) {
    public static RunData empty() {
      return new RunData(new Document(), List.of(), "");
    }

    /// Keys and sizes only: case data is customer PII, and Spring Data puts this into exception messages.
    @Override
    public String toString() {
      return "RunData[data=%s, files=%d, text=%d chars]".formatted(data.keySet(), files.size(), text.length());
    }
  }

  /// The agent's own state on a run. No text.
  ///
  /// @param data Key-value working data.
  /// @param files Named files, keyed by label.
  public record Working(Document data, List<Attachment> files) {
    public static Working empty() {
      return new Working(new Document(), List.of());
    }

    /// Keys and sizes only, like [RunData#toString].
    @Override
    public String toString() {
      return "Working[data=%s, files=%d]".formatted(data.keySet(), files.size());
    }
  }

  /// One checklist item on a run — a label snapshot compiled from its step's template when the run
  /// first enters that step; template edits never touch an entered entry, so a tick's (stepId, index)
  /// is a stable reference. Advisory: never consulted by transitions.
  ///
  /// @param label Display text, snapshotted at entry.
  /// @param checked Current tick state; checking is one-way — there is no untick.
  /// @param checkedBy Who ticked it (the ticking event's source); null while unchecked.
  /// @param checkedAt When it was ticked; null while unchecked.
  public record RunChecklistItem(String label, boolean checked,
      Types.@Nullable Actor checkedBy, @Nullable Instant checkedAt) {
  }

  /// Fixed approval-decision vocabulary; same shape for a human's response and an agent's recommendation.
  public enum OutcomeType {
    APPROVE,
    REJECT,
    EDIT_AND_APPROVE,
    ESCALATE,
    REQUEST_MORE_INFO
  }

  /// Flat approval outcome. Compact ctor enforces: note required for edit_and_approve / escalate /
  /// request_more_info; reasonCode only meaningful for reject.
  public record Outcome(OutcomeType type, @Nullable String note, @Nullable String reasonCode) {
    public Outcome {
      var noteRequired = switch (type) {
        case EDIT_AND_APPROVE, ESCALATE, REQUEST_MORE_INFO -> true;
        case APPROVE, REJECT -> false;
      };
      if (noteRequired && (note == null || note.isBlank()))
        throw new IllegalArgumentException("note required for outcome %s".formatted(type));
      if (reasonCode != null && type != OutcomeType.REJECT)
        throw new IllegalArgumentException("reasonCode only valid for a reject outcome");
    }
  }

  /// Agent's approval lean — one outcome bid with global confidence / rationale.
  public record ApprovalRecommendation(Outcome outcome,
      @DecimalMin("0.0") @DecimalMax("1.0") @Nullable Double confidence,
      @Nullable String rationale) {
  }

  // its tool schema is ~10k chars, a third of the agent's tool payload (cached after a turn's first round); if that ever
  // bites, take the fields as opaque JSON in requestElicitation and bind them to this type there
  /// One field of a per-request elicitation form — a sealed sum over input kinds, each arm carrying its own
  /// parameters, validated by its compact ctor and checked against answers in `HumanInputService.validateAnswer`.
  /// The arm name is the wire `type` discriminator, declared explicitly (not synthesised) so victools emits
  /// the arms `anyOf`-style for agent tool schemas and Spring AI's mapper can bind a `Field` tool argument.
  @RpcUnion
  @Immutable
  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
  @JsonSubTypes({
      @JsonSubTypes.Type(value = Field.Text.class, name = "Text"),
      @JsonSubTypes.Type(value = Field.TextArea.class, name = "TextArea"),
      @JsonSubTypes.Type(value = Field.Number.class, name = "Number"),
      @JsonSubTypes.Type(value = Field.Slider.class, name = "Slider"),
      @JsonSubTypes.Type(value = Field.Select.class, name = "Select"),
      @JsonSubTypes.Type(value = Field.Multiselect.class, name = "Multiselect"),
      @JsonSubTypes.Type(value = Field.DateField.class, name = "DateField"),
      @JsonSubTypes.Type(value = Field.Time.class, name = "Time"),
      @JsonSubTypes.Type(value = Field.DateTime.class, name = "DateTime"),
      @JsonSubTypes.Type(value = Field.Switch.class, name = "Switch"),
      @JsonSubTypes.Type(value = Field.FileField.class, name = "FileField") })
  public sealed interface Field {

    /// The machine key answers are submitted under.
    String id();

    /// The human prompt shown beside the input.
    String label();

    /// Optional help text shown with the prompt.
    @Nullable
    String description();

    /// Whether an answer must be present (for [Multiselect] / [FileField], present and non-empty).
    boolean required();

    /// Format hint for a single-line [Text] field; null on the field = plain text.
    enum TextFormat {
      EMAIL,
      PHONE,
      URL
    }

    /// Single-line text; optional length bounds and format hint.
    record Text(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required,
        @Nullable Integer minLength, @Nullable Integer maxLength, @Nullable TextFormat format) implements Field {
      public Text {
        checkLengths(id, minLength, maxLength);
      }
    }

    /// Multi-line text; optional length bounds.
    record TextArea(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required,
        @Nullable Integer minLength, @Nullable Integer maxLength) implements Field {
      public TextArea {
        checkLengths(id, minLength, maxLength);
      }
    }

    /// Numeric input; optional inclusive bounds, `integerOnly` rejects fractional answers.
    record Number(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required,
        @Nullable Double min, @Nullable Double max, boolean integerOnly) implements Field {
      public Number {
        checkBounds(id, min, max);
      }
    }

    /// Bounded numeric slider; bounds are required (a slider is meaningless without them), step optional.
    record Slider(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required,
        double min, double max, @Nullable Double step) implements Field {
      public Slider {
        if (min >= max)
          throw new IllegalArgumentException("slider field %s must satisfy min < max".formatted(id));
        if (step != null && step <= 0)
          throw new IllegalArgumentException("slider field %s step must be > 0".formatted(id));
      }
    }

    /// Single choice from a non-empty options list.
    record Select(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required,
        @NotEmpty SequencedSet<String> options) implements Field {
    }

    /// Multiple choices from a non-empty options list; the answer is a list of selected options.
    record Multiselect(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required,
        @NotEmpty SequencedSet<String> options) implements Field {
    }

    /// Calendar date (zone-naive); optional inclusive bounds. Named `DateField` (not `Date`) so the
    /// generated TS unions don't collide with the JS `Date` builtin on the `type` discriminator.
    record DateField(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required,
        @Nullable LocalDate min, @Nullable LocalDate max) implements Field {
      public DateField {
        checkBounds(id, min, max);
      }
    }

    /// Wall-clock time of day (zone-naive); optional inclusive bounds, overnight ranges unsupported.
    record Time(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required,
        @Nullable LocalTime min, @Nullable LocalTime max) implements Field {
      public Time {
        checkBounds(id, min, max);
      }
    }

    /// Date + time (zone-naive); optional inclusive bounds.
    record DateTime(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required,
        @Nullable LocalDateTime min, @Nullable LocalDateTime max) implements Field {
      public DateTime {
        checkBounds(id, min, max);
      }
    }

    /// Boolean toggle; no extra parameters.
    record Switch(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required)
        implements
          Field {
    }

    /// Uploaded file(s); the answer is `[{uploadId, label}]`, claimed onto the run on provide. Named
    /// `FileField` (not `File`) so the generated TS type doesn't shadow the DOM `File` the upload control uses.
    record FileField(@NotBlank String id, @NotBlank String label, @Nullable String description, boolean required,
        boolean multiple) implements Field {
    }

    /// Throws unless `min <= max` (either side may be absent).
    private static <T extends Comparable<T>> void checkBounds(String id, @Nullable T min, @Nullable T max) {
      if (min != null && max != null && min.compareTo(max) > 0)
        throw new IllegalArgumentException("field %s bounds must satisfy min <= max".formatted(id));
    }

    /// Throws unless `0 <= minLength <= maxLength` (either side may be absent).
    private static void checkLengths(String id, @Nullable Integer minLength, @Nullable Integer maxLength) {
      if (minLength != null && minLength < 0)
        throw new IllegalArgumentException("field %s minLength must be >= 0".formatted(id));
      checkBounds(id, minLength, maxLength);
    }
  }

  /// Agent's per-field elicitation lean; `value` doubles as the pre-fill. One entry per field the agent leans on.
  public record FieldBid(String fieldId, Object value,
      @DecimalMin("0.0") @DecimalMax("1.0") @Nullable Double confidence,
      @Nullable String rationale) {
  }
}
