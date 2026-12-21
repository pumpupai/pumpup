package pumpup.core.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import org.apache.commons.validator.routines.EmailValidator;
import org.apache.commons.validator.routines.UrlValidator;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.ObjectMapper;

import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.common.Types;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.AuthoritySnapshot;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.EventRepository;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.data.FormRepository;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin.FormOrigin;
import pumpup.domain.run.RunService;

import static pumpup.common.Utils.*;

/// The write path for what people submit: replies to requests, as `approval_decided` / `elicitation_provided` /
/// `elicitation_declined` events
/// through the same atomic ingest as agents use, and filled-in forms, as new runs. Throws the domain exceptions the
/// RPC-boundary translator maps to 4xx (`AuthConfig.rpcExceptionTranslator`).
@Service
@RequiredArgsConstructor
public class HumanInputService {

  /// The loose shape a phone answer must have.
  private static final Pattern PHONE_PATTERN = Pattern.compile("\\+?[\\d\\s()\\-]{7,}");

  private final EventIngestService eventIngestService;
  private final EventRepository eventRepository;
  private final AgentRepository agentRepository;
  private final FormRepository formRepository;
  private final ObjectMapper objectMapper;
  private final Clock clock;

  /// Record the human's approval decision — the response event is self-contained for audit.
  public Event recordApprovalResponse(ObjectId requestId, Outcome outcome, @Nullable String transitionsTo,
      ObjectId deciderId) {
    var reqEvent = loadValidateRequest(requestId, EventType.APPROVAL_REQUESTED);
    var reqPayload = (Payload.ApprovalRequested) reqEvent.payload();
    // snapshot authority (subject only) + the request's recommendation, so the decision event is self-contained
    var authority = new AuthoritySnapshot(deciderId, Set.of());
    var respPayload = new Payload.ApprovalDecided(outcome, authority, reqPayload.recommendation());
    return saveResponse(reqEvent, respPayload, transitionsTo);
  }

  /// Record the human's elicitation answers, validated against the request's declared form.
  public Event recordInfoResponse(ObjectId requestId, Map<String, Object> answers, @Nullable String transitionsTo,
      ObjectId deciderId) {
    var reqEvent = loadValidateRequest(requestId, EventType.ELICITATION_REQUESTED);
    var reqPayload = (Payload.ElicitationRequested) reqEvent.payload();
    validateAnswers(reqPayload.fields(), answers);
    // file answers are parsed + validated here too, and ride as the event's contributed attachments
    var fileAnswers = extractFileAnswers(reqPayload.fields(), answers);
    var attachments = fileAnswers.values().stream().flatMap(List::stream).toList();
    var respPayload = new Payload.ElicitationProvided(answers, deciderId, attachments);
    return saveResponse(reqEvent, respPayload, transitionsTo);
  }

  /// Close an elicitation without answering it; the run stays on its step and the agent reads the `note`.
  public Event recordInfoDecline(ObjectId requestId, @Nullable String note, ObjectId deciderId) {
    var reqEvent = loadValidateRequest(requestId, EventType.ELICITATION_REQUESTED);
    return saveResponse(reqEvent, new Payload.ElicitationDeclined(note, deciderId), null);
  }

  /// The input data key of a form's free-text notes, kept apart from field ids by its leading underscore.
  public static final String EXTRA_NOTES = "_extra_notes";

  /// Start a run of the form's agent from its answers: input data holds every answer under its field id (a file
  /// answer as its file names) and `notes` under [#EXTRA_NOTES] (`""` = none), input files the answered files.
  /// `publicLink` marks a submit through the form's public link.
  public Run submitForm(ObjectId formId, Map<String, Object> answers, String notes, boolean publicLink) {
    var form = formRepository.findByIdThrow(formId);
    var agent = agentRepository.findByIdThrow(form.agentId());
    validateAnswers(form.fields(), answers);
    var fileAnswers = extractFileAnswers(form.fields(), answers);
    // an explicit null is an unanswered optional field, so it is left out
    var data = new Document();
    answers.forEach((id, value) -> {
      if (value != null)
        data.put(id, value);
    });
    // a file answer's upload ids give way to its file names; the files themselves are the input files
    fileAnswers.forEach((id, files) -> data.put(id, files.stream().map(Types.Attachment::label).toList()));
    // notes are data, not input text: the agent follows input text as an instruction
    if (!notes.isBlank())
      data.put(EXTRA_NOTES, notes);
    var files = fileAnswers.values().stream().flatMap(List::stream).toList();
    var name = RunService.mkTimedName(form.name(), clock.instant(), ZoneOffset.UTC);
    var input = new RunData(data, files, "");
    return eventIngestService.createRun(agent, name, input, new FormOrigin(form.id(), publicLink));
  }

  /// The `Attachment`s of each answered [Field.FileField], by field id in field order. File answers are parsed once,
  /// here, so this is also where they're validated — [validateAnswer] only checks their wire type.
  private Map<String, List<Attachment>> extractFileAnswers(List<Field> fields, Map<String, Object> answers) {
    var fileAnswers = new LinkedHashMap<String, List<Attachment>>();
    for (var field : fields)
      if (field instanceof Field.FileField ff && answers.get(ff.id()) instanceof Object v)
        fileAnswers.put(ff.id(), mkFileAnswer(ff, v));
    return fileAnswers;
  }

  /// One file answer's `[{uploadId, label}]` wire value as `Attachment`s; validates shape and counts,
  /// naming the field on failure.
  private List<Attachment> mkFileAnswer(Field.FileField field, Object value) {
    List<Attachment> files;
    try {
      // Jackson + the compact ctor own the element shape (24-hex id, non-blank label)
      files = objectMapper.convertValue(value, new TypeReference<List<Attachment>>() {
      });
    } catch (DatabindException e) {
      throw new ValidationException(
          "Answer %s is not a list of {uploadId, label}: %s".formatted(field.id(), e.getMessage()));
    }
    // fileOk checks only the counts — shape is already enforced above
    if (!fileOk(field, files))
      throw new ValidationException("Answer %s is not a valid FileField value".formatted(field.id()));
    return files;
  }

  /// Load a request event by id (type-gated in the query) and validate it's still unanswered — v1 is one
  /// decision per request.
  private Event loadValidateRequest(ObjectId requestId, EventType requestType) {
    var reqEvent = eventRepository.findByIdAndEventType(requestId, requestType)
        .orElseThrow(notFound("Unknown %s request: %s".formatted(requestType, requestId)));
    // not redundant with answerRequest's in-txn waitingSince guard: only this check catches answering
    // an old request while a different one holds the wait
    if (eventRepository.existsByInResponseTo(requestId))
      throw new ConflictException("Request %s already answered".formatted(requestId));
    return reqEvent;
  }

  /// Emit the response through the retry-wrapped answer op — the optional transition applies
  /// atomically. Decisions carry no metadata patch, so the agent owns governed state.
  private Event saveResponse(Event reqEvent, Payload respPayload, @Nullable String transitionsTo) {
    var agent = agentRepository.findByIdThrow(reqEvent.agentId());
    return eventIngestService.answerRequest(agent, reqEvent, respPayload, transitionsTo);
  }

  /// Validate provided answers against the declared form.
  private void validateAnswers(List<Field> fields, Map<String, Object> answers) {
    var byId = fields.stream().collect(Collectors.toMap(Field::id, f -> f));
    // no answer may name an id outside the declared form
    var unknown = answers.keySet().stream().filter(id -> !byId.containsKey(id)).toList();
    if (!unknown.isEmpty())
      throw new ValidationException("Unknown answer ids: " + unknown);
    // every required field must have an answer
    var missing = fields.stream()
        .filter(Field::required)
        .filter(f -> answers.get(f.id()) == null)
        .map(Field::id).toList();
    if (!missing.isEmpty())
      throw new ValidationException("Missing required answers: " + missing);
    // light per-arm check: wire type, bounds, option membership, text format
    answers.forEach((id, value) -> {
      if (value == null) // explicit null on an optional field = unanswered (required nulls rejected above)
        return;
      var field = byId.get(id); // unknown ids rejected above
      validateAnswer(field, value);
    });
  }

  /// One answer against its field arm: a wire-type check plus light bounds / membership / format rules.
  private void validateAnswer(Field field, Object value) {
    // no coercion — temporal answers stay ISO strings, validated by parsing; file answers get only the
    // wire-type check here, the rest happens in extractAnswerAttachments
    var ok = switch (field) {
      case Field.Text t -> value instanceof String s && textOk(t, s);
      case Field.TextArea t -> value instanceof String s && lengthOk(s, t.minLength(), t.maxLength());
      case Field.Number n -> value instanceof Number v && numberOk(v, n.min(), n.max(), n.integerOnly());
      case Field.Slider sl -> value instanceof Number v && numberOk(v, sl.min(), sl.max(), false);
      case Field.Select se -> value instanceof String s && se.options().contains(s);
      case Field.Multiselect m -> value instanceof List<?> l && multiselectOk(m, l);
      case Field.DateField d -> value instanceof String s && temporalOk(s, LocalDate::parse, d.min(), d.max());
      case Field.Time t -> value instanceof String s && temporalOk(s, LocalTime::parse, t.min(), t.max());
      case Field.DateTime dt -> value instanceof String s && temporalOk(s, LocalDateTime::parse, dt.min(), dt.max());
      case Field.Switch _ -> value instanceof Boolean;
      case Field.FileField _ -> value instanceof List<?>;
    };
    if (!ok)
      throw new ValidationException(
          "Answer %s is not a valid %s value".formatted(field.id(), field.getClass().getSimpleName()));
  }

  /// Text answer: length bounds plus the declared format, if any.
  private boolean textOk(Field.Text field, String s) {
    var lengths = lengthOk(s, field.minLength(), field.maxLength());
    return lengths && switch (field.format()) {
      case null -> true;
      case EMAIL -> EmailValidator.getInstance().isValid(s);
      case URL -> UrlValidator.getInstance().isValid(s);
      case PHONE -> PHONE_PATTERN.matcher(s).matches(); // light sanity gate; libphonenumber is overkill v1
    };
  }

  /// String length within optional inclusive bounds.
  private boolean lengthOk(String s, @Nullable Integer min, @Nullable Integer max) {
    return (min == null || s.length() >= min) && (max == null || s.length() <= max);
  }

  /// Numeric answer within optional inclusive bounds; `integerOnly` rejects a fractional part.
  private boolean numberOk(Number value, @Nullable Double min, @Nullable Double max, boolean integerOnly) {
    var d = value.doubleValue();
    if (integerOnly && d != Math.floor(d))
      return false;
    return (min == null || d >= min) && (max == null || d <= max);
  }

  /// Multiselect answer: every element a declared option; required ⇒ non-empty selection.
  private boolean multiselectOk(Field.Multiselect field, List<?> selection) {
    if (field.required() && selection.isEmpty())
      return false;
    return selection.stream().allMatch(e -> e instanceof String s && field.options().contains(s));
  }

  /// File answer counts: required ⇒ non-empty, single-file ⇒ at most one. Whether each upload exists and
  /// is claimable is the claim's check inside the ingest transaction.
  private boolean fileOk(Field.FileField field, List<Attachment> files) {
    return !(field.required() && files.isEmpty()) && (field.multiple() || files.size() <= 1);
  }

  /// Temporal answer: an ISO-8601 string parsed by `parse`, within optional inclusive bounds.
  private <T extends Comparable<T>> boolean temporalOk(String s, Function<String, T> parse,
      @Nullable T min, @Nullable T max) {
    try {
      var v = parse.apply(s);
      return (min == null || v.compareTo(min) >= 0) && (max == null || v.compareTo(max) <= 0);
    } catch (DateTimeParseException e) {
      return false;
    }
  }
}
