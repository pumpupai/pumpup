package pumpup.core.agent;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.EventType;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.compaction.CompactionBoundary;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.core.agent.RunTranscriptService.Turn;
import pumpup.infra.ai.MongoSessionRepository;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/// A run's session read back as turns: split at each turn prompt, compacted turns read whole, long tool results
/// stubbed.
class RunTranscriptServiceTest extends BaseIntegrationTest {

  static final JsonMapper JSON = JsonMapper.shared();
  static final String LONG = "line of output\n".repeat(200);

  @Autowired
  RunTranscriptService service;
  @Autowired
  MongoSessionRepository repo;

  /// A continuation stays in its turn; only a message starting with the turn prompt head starts a new one.
  @Test
  void splitsAtEachTurnPrompt() {
    var runId = mkSession();
    append(runId, "u1", new UserMessage("Current time: Monday\n# Run: Case 1"));
    append(runId, "a1", mkCall("c1", "requestApproval"));
    append(runId, "t1", mkResult("c1", "requestApproval", "refused"));
    append(runId, "u2", new UserMessage("requestApproval failed (1) — see its result."));
    append(runId, "a2", AssistantMessage.builder().content("Done for now").build());
    append(runId, "u3", new UserMessage("Current time: Tuesday\n# Run: Case 1"));
    append(runId, "a3", mkCall("c2", "Bash"));

    var turns = service.readTurns(runId);

    assertEquals(List.of(1, 2), turns.stream().map(Turn::number).toList());
    assertEquals(List.of("u1", "a1", "t1", "u2", "a2"), mkIds(turns.get(0)));
    assertEquals(List.of("u3", "a3"), mkIds(turns.get(1)));
    assertAll(
        () -> assertTrue(turns.get(0).callsGateTool()),
        () -> assertFalse(turns.get(1).callsGateTool()),
        () -> assertEquals(1, turns.get(1).countToolCalls()));
  }

  /// Compacted turns are still read whole; the boundary and its summary are left out.
  @Test
  void readsCompactedTurnsAndSkipsTheSummary() {
    var runId = mkSession();
    var id = runId.toString();
    append(runId, "u1", new UserMessage("Current time: Monday"));
    append(runId, "a1", AssistantMessage.builder().content("one").build());
    append(runId, "u2", new UserMessage("Current time: Tuesday"));
    var boundary = new CompactionBoundary("b1", List.of(), List.of("s1"), List.of("u2"), 2, 0, "test");
    var summary = SessionEvent.builder().id("s1").sessionId(id).message(new AssistantMessage("summary"))
        .metadata(SessionEvent.METADATA_SYNTHETIC, true).build();
    var batch = List.of(SessionEvent.builder().id("b1").sessionId(id).type(EventType.COMPACTION)
        .payload(boundary.toPayload()).build(), summary);
    assertTrue(repo.appendEvents(id, batch, repo.getEventVersion(id)));
    append(runId, "a2", AssistantMessage.builder().content("two").build());

    var turns = service.readTurns(runId);

    assertEquals(List.of(List.of("u1", "a1"), List.of("u2", "a2")), turns.stream().map(t -> mkIds(t)).toList());
  }

  /// Long Bash keeps both ends, other long text its head; WebFetch and short results stay whole.
  @Test
  void stubsLongTextResults() {
    var runId = mkSession();
    append(runId, "u1", new UserMessage("Current time: Monday"));
    append(runId, "t1", mkResult("c1", "Bash", LONG));
    append(runId, "t2", mkResult("c2", "Read", LONG));
    append(runId, "t3", mkResult("c3", "WebFetch", LONG));
    append(runId, "t4", mkResult("c4", "Read", "short"));

    var events = service.readTurns(runId).getFirst().events();

    var bash = JSON.readTree(mkResultData(events.get(1)));
    var read = JSON.readTree(mkResultData(events.get(2)));
    assertAll(
        () -> assertTrue(bash.path(RunTranscriptService.TRIMMED).asBoolean()),
        () -> assertEquals(LONG.length(), bash.path("chars").asInt()),
        () -> assertEquals(RunTranscriptService.BASH_KEEP_CHARS, bash.path("head").asString().length()),
        () -> assertEquals(RunTranscriptService.BASH_KEEP_CHARS, bash.path("tail").asString().length()),
        () -> assertEquals(RunTranscriptService.KEEP_CHARS, read.path("head").asString().length()),
        () -> assertTrue(read.path("tail").isMissingNode(), "only Bash keeps its tail"),
        () -> assertEquals(LONG, mkResultData(events.get(3))),
        () -> assertEquals("short", mkResultData(events.get(4))));
  }

  /// A saved result's preview loses its sample record but keeps the path, count and keys; other JSON becomes a short
  /// preview.
  @Test
  void stubsLongJsonResultsKeepingTheirShape() {
    var runId = mkSession();
    var first = Map.of("title", LONG, "state", "open");
    var mcp = Map.of("path", "results/linear_list_1.json", "records", 30, "keys", List.of("state", "title"),
        "first", first, "truncated", false);
    append(runId, "u1", new UserMessage("Current time: Monday"));
    append(runId, "t1", mkResult("c1", "linear_list", JSON.writeValueAsString(mcp)));
    append(runId, "t2", mkResult("c2", "WebSearch", JSON.writeValueAsString(List.of(first, first, first))));

    var events = service.readTurns(runId).getFirst().events();

    var stub = JSON.readTree(mkResultData(events.get(1)));
    var preview = JSON.readTree(mkResultData(events.get(2)));
    assertAll(
        () -> assertEquals("results/linear_list_1.json", stub.path("path").asString()),
        () -> assertEquals(30, stub.path("records").asInt()),
        () -> assertEquals(2, stub.path("keys").size()),
        () -> assertTrue(stub.path("first").isMissingNode()),
        () -> assertTrue(stub.path(RunTranscriptService.TRIMMED).asBoolean()),
        () -> assertEquals(3, preview.path("records").asInt()),
        () -> assertTrue(preview.path("truncated").asBoolean()),
        () -> assertEquals(RunTranscriptService.KEEP_CHARS, preview.path("first").asString().length()),
        () -> assertTrue(preview.path(RunTranscriptService.TRIMMED).asBoolean()));
  }

  /// A long saved whole result trims like a saved preview: the path, count and keys stay.
  @Test
  void stubsLongWholeResultsAsTheirPreview() {
    var runId = mkSession();
    var row = Map.of("title", LONG, "state", "open");
    var whole = Map.of("path", "results/findRows_1.json", "result", List.of(row, row, row));
    append(runId, "u1", new UserMessage("Current time: Monday"));
    append(runId, "t1", mkResult("c1", "findRows", JSON.writeValueAsString(whole)));

    var events = service.readTurns(runId).getFirst().events();

    var stub = JSON.readTree(mkResultData(events.get(1)));
    assertAll(
        () -> assertEquals("results/findRows_1.json", stub.path("path").asString()),
        () -> assertEquals(3, stub.path("records").asInt()),
        () -> assertEquals(2, stub.path("keys").size()),
        () -> assertTrue(stub.path("result").isMissingNode()),
        () -> assertTrue(stub.path("first").isMissingNode()),
        () -> assertTrue(stub.path(RunTranscriptService.TRIMMED).asBoolean()));
  }

  /// A run whose agent has not started has no session and no turns.
  @Test
  void noSessionIsNoTurns() {
    assertEquals(List.of(), service.readTurns(new ObjectId()));
  }

  /// A fresh session; its id stands in for the run id.
  private ObjectId mkSession() {
    var id = new ObjectId();
    repo.save(Session.builder().id(id.toString()).metadata(SessionAttributes.PRINCIPAL_NAME, new ObjectId().toString())
        .build());
    return id;
  }

  private void append(ObjectId runId, String id, Message message) {
    repo.appendEvent(SessionEvent.builder().id(id).sessionId(runId.toString()).message(message).build());
  }

  private static AssistantMessage mkCall(String id, String name) {
    var call = new ToolCall(id, "function", name, "{}");
    return AssistantMessage.builder().content("").toolCalls(List.of(call)).build();
  }

  private static ToolResponseMessage mkResult(String id, String name, String data) {
    return ToolResponseMessage.builder().responses(List.of(new ToolResponse(id, name, data))).build();
  }

  /// The data of a TOOL event's one result.
  private static String mkResultData(SessionEvent event) {
    var tool = (ToolResponseMessage) event.getMessage();
    return tool.getResponses().getFirst().responseData();
  }

  private static List<String> mkIds(Turn turn) {
    return turn.events().stream().map(SessionEvent::getId).toList();
  }
}
