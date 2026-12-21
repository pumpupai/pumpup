package pumpup.infra.ai;

import module java.base;

import com.google.genai.types.FinishReason;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.messages.part.MessagePart;
import org.springframework.ai.chat.messages.part.OpaquePayload;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.messages.part.TextPart;
import org.springframework.ai.chat.messages.part.ToolCallPart;
import org.springframework.ai.content.Media;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.EventType;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.compaction.CompactionBoundary;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.util.MimeType;

import pumpup.BaseIntegrationTest;
import pumpup.domain.data.Upload;
import pumpup.domain.data.Upload.Owner.Assistant;
import pumpup.domain.data.UploadClaimService;

import static org.junit.jupiter.api.Assertions.*;

/// SPI contract of the Mongo repository against the slot DB: shell upsert, insert-if-absent, expiry sweep, idempotent
/// append, count-checked batch append with a compaction boundary, and Gemini-shaped messages round-tripping.
class MongoSessionRepositoryTest extends BaseIntegrationTest {

  private static final String USER = new ObjectId().toString();

  @Autowired
  MongoSessionRepository repo;
  @Autowired
  UploadClaimService uploadClaimService;
  @Autowired
  MongoTemplate mongoTemplate;

  /// Save upserts the shell fields but keeps the original `createdAt`; the events, the version and both metadata
  /// lookups survive it.
  @Test
  void saveUpsertsTheShellAndKeepsEventsAndVersion() {
    var session = mkSession();
    repo.appendEvent(mkUser(session.id(), "e1", "one"));
    var renamed = Session.builder().id(session.id()).createdAt(session.createdAt().plusSeconds(60))
        .expiresAt(session.expiresAt()).metadata(SessionAttributes.PRINCIPAL_NAME, USER).metadata("k", "v").build();
    repo.save(renamed);

    var found = Objects.requireNonNull(repo.findById(session.id()));
    assertEquals(Map.of(SessionAttributes.PRINCIPAL_NAME, USER, "k", "v"), found.metadata());
    assertEquals(session.createdAt().truncatedTo(ChronoUnit.MILLIS), found.createdAt());
    assertEquals(1, repo.getEventVersion(session.id()));
    assertEquals(List.of("e1"), mkIds(repo.findEvents(session.id(), EventFilter.all())));
    assertEquals(List.of(session.id()), mkSessionIds(repo.findByMetadata(SessionAttributes.PRINCIPAL_NAME, USER)));
    assertTrue(mkSessionIds(repo.findByMetadata("k", "v")).contains(session.id()));

    repo.delete(session.id());
    assertNull(repo.findById(session.id()));
    assertEquals(0, repo.getEventVersion(session.id()));
    assertTrue(repo.findEvents(session.id(), EventFilter.all()).isEmpty());
  }

  /// The first insert wins; a second one for the same id reports false and leaves the session as it was.
  @Test
  void saveIfAbsentInsertsOnceAndLeavesTheExistingSession() {
    var id = new ObjectId().toString();
    var other = new ObjectId().toString();

    assertTrue(repo.saveIfAbsent(Session.builder().id(id).metadata(SessionAttributes.PRINCIPAL_NAME, USER).build()));
    assertFalse(repo.saveIfAbsent(Session.builder().id(id).metadata(SessionAttributes.PRINCIPAL_NAME, other).build()));

    assertEquals(USER, SessionAttributes.principalName(Objects.requireNonNull(repo.findById(id))));
  }

  /// The sweep removes a session, with its events, only once the cut-off is past its `expiresAt`.
  @Test
  void deleteExpiredSessionsRemovesOnlyPastTtl() {
    var session = mkSession();
    repo.appendEvent(mkUser(session.id(), "e1", "one"));
    // Mongo stores millis; the sweep's `lt` is strict, so a cut-off at the stored TTL keeps the session
    var expiresAt = Objects.requireNonNull(session.expiresAt()).truncatedTo(ChronoUnit.MILLIS);

    repo.deleteExpiredSessions(expiresAt);
    assertNotNull(repo.findById(session.id()));

    assertTrue(repo.deleteExpiredSessions(expiresAt.plusMillis(1)) >= 1);
    assertNull(repo.findById(session.id()));
    assertTrue(repo.findEvents(session.id(), EventFilter.all()).isEmpty());
  }

  /// A re-appended event id is a no-op, not a duplicate; appending against an unknown session id rejects.
  @Test
  void appendIsIdempotentByIdAndRejectsUnknownSession() {
    var session = mkSession();
    assertEquals(0, repo.getEventVersion(session.id()));

    repo.appendEvent(mkUser(session.id(), "e1", "one"));
    repo.appendEvent(mkUser(session.id(), "e1", "one again"));
    repo.appendEvent(mkUser(session.id(), "e2", "two"));

    assertEquals(2, repo.getEventVersion(session.id()));
    var texts = repo.findEvents(session.id(), EventFilter.all()).stream().map(e -> e.getMessage().getText()).toList();
    assertEquals(List.of("one", "two"), texts);
    var missing = new ObjectId().toString();
    assertThrows(IllegalArgumentException.class, () -> repo.appendEvent(mkUser(missing, "e1", "x")));
  }

  /// A nested metadata value is stored as a sub-document, and the newest message that carries the key is the one read.
  @Test
  void theNewestMetadataUnderAKeyIsFound() {
    var session = mkSession();
    var id = session.id();
    assertTrue(repo.findLastMetadata(id, "cursor").isEmpty());

    for (var turn : List.of(1, 2)) {
      var cursor = Map.<String, Object> of("cursor", Map.of("turn", turn, "lastEventSeen", "e%d".formatted(turn)));
      var user = UserMessage.builder().text("go").metadata(cursor).build();
      repo.appendEvent(mkEvent(id, "u%d".formatted(turn), user));
      repo.appendEvent(mkEvent(id, "a%d".formatted(turn), new AssistantMessage("ok")));
    }

    var found = repo.findLastMetadata(id, "cursor").orElseThrow();
    assertEquals(2, found.getInteger("turn"));
    assertEquals("e2", found.getString("lastEventSeen"));
    assertTrue(repo.findLastMetadata(id, "other").isEmpty());
  }

  /// A batch append lands only on the event count read, keeps log order with single appends around it, and a boundary
  /// in it sets the active view: summary, then preserved, then later events.
  @Test
  void appendEventsChecksTheVersionAndABoundarySetsTheActiveView() {
    var session = mkSession();
    var id = session.id();
    List.of("e1", "e2", "e3").forEach(e -> repo.appendEvent(mkUser(id, e, e)));
    var version = repo.getEventVersion(id);
    var batch = List.of(mkBoundary(id, "b1", List.of("s1"), List.of("e3")), mkSummary(id, "s1"));

    assertFalse(repo.appendEvents(id, batch, version - 1), "stale version");
    assertEquals(version, repo.getEventVersion(id));
    assertTrue(repo.appendEvents(id, batch, version));
    assertEquals(version + 2, repo.getEventVersion(id));
    repo.appendEvent(mkUser(id, "e4", "four"));

    var all = repo.findEvents(id, EventFilter.all());
    assertEquals(List.of("e1", "e2", "e3", "b1", "s1", "e4"), mkIds(all));
    assertEquals(EventType.COMPACTION, all.get(3).getType());
    assertEquals(List.of("e3"), CompactionBoundary.from(all.get(3)).preservedEventIds());
    assertTrue(all.get(4).isSynthetic());
    assertEquals(List.of("s1", "e3", "e4"), mkIds(repo.findEvents(id, EventFilter.active())));

    var missing = new ObjectId().toString();
    assertThrows(IllegalArgumentException.class, () -> repo.appendEvents(missing, batch, 0));
  }

  /// A `lastN` filter slices the newest events, and an unknown session reads back empty.
  @Test
  void findEventsSlicesLastNAndIsEmptyForUnknownSession() {
    var session = mkSession();
    List.of("e1", "e2", "e3").forEach(id -> repo.appendEvent(mkUser(session.id(), id, id)));

    // every event is a turn start, so the window is not extended back
    assertEquals(List.of("e2", "e3"), mkIds(repo.findEvents(session.id(), EventFilter.lastN(2))));
    assertTrue(repo.findEvents(new ObjectId().toString(), EventFilter.all()).isEmpty());
  }

  /// A Gemini reply (thinking, text, a tool call with its thought signature, the model's metadata) and its tool
  /// response read back equal; the payload is stored as a sub-document.
  @Test
  void aGeminiReplyRoundTripsItsPartsAndSignature() {
    var session = mkSession();
    var id = session.id();
    var signature = new OpaquePayload("google", "thought_signature", "c2lnbmF0dXJl");
    List<MessagePart> parts = List.of(new ReasoningPart("**Planning** the lookup", null, null, Map.of()),
        TextPart.of("calling"),
        new ToolCallPart(new ToolCall("", "function", "listRunEvents", "{\"limit\":5}"), signature, Map.of()));
    var reply = AssistantMessage.builder()
        .parts(parts)
        .properties(Map.of("finishReason", new FinishReason(FinishReason.Known.STOP), "candidateIndex", 0))
        .build();
    var tool = ToolResponseMessage.builder()
        .responses(List.of(new ToolResponse("", "listRunEvents", "[{\"x\":1}]")))
        .build();
    repo.appendEvent(mkUser(id, "u1", "hello"));
    repo.appendEvent(mkEvent(id, "a1", reply));
    repo.appendEvent(mkEvent(id, "t1", tool));

    var back = repo.findEvents(id, EventFilter.all()).stream().map(SessionEvent::getMessage).toList();
    assertEquals(List.of(MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL),
        back.stream().map(Message::getMessageType).toList());
    var a1 = (AssistantMessage) back.get(1);
    assertEquals(parts, a1.getParts());
    assertEquals("STOP", a1.getMetadata().get("finishReason"));
    assertEquals(tool.getResponses(), ((ToolResponseMessage) back.get(2)).getResponses());

    var query = Query.query(Criteria.where("sessionId").is(new ObjectId(id)).and("eventId").is("a1"));
    var stored = Objects.requireNonNull(mongoTemplate.findOne(query, Document.class, MongoSessionRepository.EVENTS));
    assertInstanceOf(Document.class, stored.get("payload"));
  }

  /// An assistant message keeps its attachment (URI, upload id, name), its token estimate and its author.
  @Test
  void anAssistantMessageRoundTripsItsAttachmentTokensAndAuthor() {
    var session = mkSession();
    var uploadId = new ObjectId().toString();
    var authorId = new ObjectId().toString();
    var media = Media.builder().mimeType(MimeType.valueOf("text/plain")).data(URI.create("gs://bucket/t/spec"))
        .id(uploadId).name("spec.md").build();
    var metadata = Map.<String, Object> of(MongoSessionRepository.ATTACHED_TOKENS, 25,
        MongoSessionRepository.AUTHOR_ID, authorId, MongoSessionRepository.AUTHOR_NAME, "Ada");
    var message = UserMessage.builder().text("Read this").media(media).metadata(metadata).build();
    repo.appendEvent(mkEvent(session.id(), "u1", message));

    var back = (UserMessage) repo.findEvents(session.id(), EventFilter.all()).getFirst().getMessage();

    assertEquals("Read this", back.getText());
    var persisted = back.getMedia().getFirst();
    assertEquals("gs://bucket/t/spec", persisted.getData(), "the URI as a string, never bytes");
    assertEquals(uploadId, persisted.getId());
    assertEquals("spec.md", persisted.getName());
    assertEquals(25, back.getMetadata().get(MongoSessionRepository.ATTACHED_TOKENS));
    assertEquals(authorId, back.getMetadata().get(MongoSessionRepository.AUTHOR_ID));
    assertEquals("Ada", back.getMetadata().get(MongoSessionRepository.AUTHOR_NAME));
  }

  /// A boundary releases the attachments of the events it leaves out, and deleting the session those still active;
  /// media with no upload id (a run's `readAttachment`) is never released.
  @Test
  void aBoundaryAndDeletingReleaseOnlyAttachments() {
    var tenant = authAsAgent();
    var session = mkSession();
    var id = session.id();
    var owner = new Assistant(new ObjectId());
    var covered = seedUpload(tenant.id());
    var active = seedUpload(tenant.id());
    var runFile = seedUpload(tenant.id());
    List.of(covered, active, runFile).forEach(u -> uploadClaimService.claim(u.id(), owner));
    repo.appendEvent(mkEvent(id, "e1", mkAttached(covered)));
    repo.appendEvent(mkEvent(id, "e2", mkAttached(active)));
    var runMedia = Media.builder().mimeType(MimeType.valueOf("image/png")).data(URI.create("gs://bucket/t/run.png"))
        .build();
    repo.appendEvent(mkEvent(id, "e3", UserMessage.builder().text("run").media(runMedia).build()));

    var boundary = mkBoundary(id, "b1", List.of(), List.of("e2", "e3"));
    assertTrue(repo.appendEvents(id, List.of(boundary), repo.getEventVersion(id)));

    assertNull(uploadRepository.findByIdThrow(covered.id()).owner());
    assertEquals(owner, uploadRepository.findByIdThrow(active.id()).owner());

    repo.delete(id);

    assertNull(uploadRepository.findByIdThrow(active.id()).owner());
    assertEquals(owner, uploadRepository.findByIdThrow(runFile.id()).owner());
  }

  /// A USER message attaching `upload` as an assistant attachment.
  private static UserMessage mkAttached(Upload upload) {
    var media = Media.builder().mimeType(MimeType.valueOf("image/png")).data(URI.create("gs://bucket/t/x"))
        .id(upload.id().toString()).name("x.png").build();
    return UserMessage.builder().text("see").media(media).build();
  }

  /// A saved session keyed like a run, owned by [#USER], with a TTL.
  private Session mkSession() {
    var session = Session.builder().id(new ObjectId().toString()).expiresAt(Instant.now().plus(Duration.ofDays(1)))
        .metadata(SessionAttributes.PRINCIPAL_NAME, USER).build();
    return repo.save(session);
  }

  /// A COMPACTION event whose view is `summary`, then `preserved`.
  private static SessionEvent mkBoundary(String sessionId, String id, List<String> summary, List<String> preserved) {
    var boundary = new CompactionBoundary(id, List.of(), summary, preserved, 1, 0, "test");
    return SessionEvent.builder().id(id).sessionId(sessionId).type(EventType.COMPACTION)
        .payload(boundary.toPayload()).build();
  }

  /// A synthetic summary event.
  private static SessionEvent mkSummary(String sessionId, String id) {
    return SessionEvent.builder().id(id).sessionId(sessionId).message(new AssistantMessage("summary"))
        .metadata(SessionEvent.METADATA_SYNTHETIC, true).build();
  }

  /// A USER event carrying plain `text`.
  private static SessionEvent mkUser(String sessionId, String id, String text) {
    return mkEvent(sessionId, id, new UserMessage(text));
  }

  /// A session event wrapping `message` under `id`.
  private static SessionEvent mkEvent(String sessionId, String id, Message message) {
    return SessionEvent.builder().id(id).sessionId(sessionId).message(message).build();
  }

  /// Event ids in log order — the shape most assertions compare.
  private static List<String> mkIds(List<SessionEvent> events) {
    return events.stream().map(SessionEvent::getId).toList();
  }

  /// Session ids, in the order found.
  private static List<String> mkSessionIds(List<Session> sessions) {
    return sessions.stream().map(Session::id).toList();
  }
}
