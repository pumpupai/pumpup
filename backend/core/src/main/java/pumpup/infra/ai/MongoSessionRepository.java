package pumpup.infra.ai;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.content.Media;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.EventType;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionRepository;
import org.springframework.ai.session.support.SessionEventCodec;
import org.springframework.ai.session.support.SessionEventCodec.EncodedEvent;
import org.springframework.data.annotation.Id;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import pumpup.common.Utils;
import pumpup.domain.data.UploadClaimService;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static pumpup.common.Utils.mkPath;

/// Spring AI `SessionRepository` on Mongo: `agent_session` shells, their logs in `agent_session_event`; an assistant
/// attachment's upload is released once its message leaves the active view. Not a `PUDocument`; indexes: `_0028`.
@RequiredArgsConstructor
@Component
public class MongoSessionRepository implements SessionRepository {

  public static final String COLLECTION = "agent_session";
  public static final String EVENTS = "agent_session_event";
  /// A user-metadata key persisted: the token estimate of an assistant message's attachments.
  public static final String ATTACHED_TOKENS = "attachedTokens";
  /// A user-metadata key persisted: the user id (hex) of an assistant message's author.
  public static final String AUTHOR_ID = "authorId";
  /// A user-metadata key persisted: the name of an assistant message's author.
  public static final String AUTHOR_NAME = "authorName";

  private final MongoTemplate mongoTemplate;
  private final UploadClaimService uploadClaimService;
  /// With the plain mapper, as Spring AI's JDBC store has it.
  private final SessionEventCodec codec = new SessionEventCodec();

  /// Session shell: `id` = run id or, for an assistant, project id; `userId` = the principal name (the tenant id), an
  /// indexed copy of the one in `metadata`.
  record SessionDoc(@Id ObjectId id, ObjectId userId, Instant createdAt, @Nullable Instant expiresAt,
      Document metadata) {
  }

  /// One [SessionEvent] as [SessionEventCodec] encodes it; `metadata` carries the session flags (synthetic,
  /// compaction source and id).
  ///
  /// @param id Mongo's own id, null until inserted.
  /// @param seq The event's place in its session's log, from 0.
  /// @param payload The codec's JSON as a sub-document, readable in mongosh: a message's parts and metadata, or a
  ///        boundary's payload.
  record EventDoc(@Id @Nullable ObjectId id, ObjectId sessionId, long seq, String eventId, Instant ts, String type,
      Document metadata, @Nullable MessageType messageType, @Nullable String text, Document payload) {
  }

  // --- sessions

  /// Upsert the shell fields; `createdAt` is set on insert only, never overwritten.
  @Override
  public Session save(Session session) {
    var update = new Update()
        .set(mkPath(SessionDoc::userId), getUserId(session))
        .setOnInsert(mkPath(SessionDoc::createdAt), session.createdAt())
        .set(mkPath(SessionDoc::expiresAt), session.expiresAt())
        .set(mkPath(SessionDoc::metadata), new Document(session.metadata()));
    mongoTemplate.upsert(mkQuery(session.id()), update, SessionDoc.class, COLLECTION);
    return session;
  }

  /// Insert the session unless its id exists; false leaves the existing session untouched.
  @Override
  public boolean saveIfAbsent(Session session) {
    // every field is setOnInsert, so the upsert is one atomic insert-or-nothing
    var update = new Update()
        .setOnInsert(mkPath(SessionDoc::userId), getUserId(session))
        .setOnInsert(mkPath(SessionDoc::createdAt), session.createdAt())
        .setOnInsert(mkPath(SessionDoc::expiresAt), session.expiresAt())
        .setOnInsert(mkPath(SessionDoc::metadata), new Document(session.metadata()));
    var result = mongoTemplate.upsert(mkQuery(session.id()), update, SessionDoc.class, COLLECTION);
    return result.getUpsertedId() != null;
  }

  /// Every session is a tenant's: the principal name is its id, stored as `userId`.
  private ObjectId getUserId(Session session) {
    return new ObjectId(Objects.requireNonNull(SessionAttributes.principalName(session), "principal name"));
  }

  /// Session shell; [#findEvents] is the log reader.
  @Override
  public @Nullable Session findById(String sessionId) {
    var doc = mongoTemplate.findOne(mkQuery(sessionId), SessionDoc.class, COLLECTION);
    return Utils.mapIfNonNull(doc, this::mkSession);
  }

  /// Session shells by one metadata value, oldest first; the principal name is the tenant's runs and project chats.
  @Override
  public List<Session> findByMetadata(String name, String value) {
    var criteria = switch (name) {
      case SessionAttributes.PRINCIPAL_NAME -> where(SessionDoc::userId).is(new ObjectId(value));
      default -> where("%s.%s".formatted(mkPath(SessionDoc::metadata), name)).is(value);
    };
    var query = Query.query(criteria).with(Sort.by(mkPath(SessionDoc::createdAt), mkPath(SessionDoc::id)));
    return mongoTemplate.find(query, SessionDoc.class, COLLECTION).stream()
        .map(this::mkSession)
        .toList();
  }

  /// Remove the session shell and its event log, releasing the attachments still in its active view.
  @Override
  public void delete(String sessionId) {
    // covered events released theirs when the boundary that covered them was appended
    mkUploadIds(EventFilter.active().apply(findLog(sessionId))).forEach(uploadClaimService::release);
    mongoTemplate.remove(mkQuery(sessionId), SessionDoc.class, COLLECTION);
    mongoTemplate.remove(mkEventsQuery(sessionId), EventDoc.class, EVENTS);
  }

  /// Remove every session past its TTL with its events; returns the count. Nothing schedules this sweep yet.
  @Override
  public int deleteExpiredSessions(Instant before) {
    var query = Query.query(where(SessionDoc::expiresAt).lt(before));
    var ids = mongoTemplate.find(query, SessionDoc.class, COLLECTION).stream().map(SessionDoc::id).toList();
    mongoTemplate.remove(Query.query(where(EventDoc::sessionId).in(ids)), EventDoc.class, EVENTS);
    return (int) mongoTemplate.remove(query, SessionDoc.class, COLLECTION).getDeletedCount();
  }

  // --- events

  /// Insert `event` at the end of the log unless its id is already there (a replay: no-op).
  @Override
  public void appendEvent(SessionEvent event) {
    var sessionId = event.getSessionId();
    checkSessionExists(sessionId);
    var stored = mkEventsQuery(sessionId).addCriteria(where(EventDoc::eventId).is(event.getId()));
    // one thread appends to a session, so the count is the next seq
    if (!mongoTemplate.exists(stored, EventDoc.class, EVENTS)) {
      var doc = mkEventDoc(sessionId, getEventVersion(sessionId), event);
      mongoTemplate.insert(doc, EVENTS);
    }
  }

  /// Insert `events` at the end of the log when it still has `expectedVersion` events; on success, release the
  /// attachments that left the active view.
  @Override
  public boolean appendEvents(String sessionId, List<SessionEvent> events, long expectedVersion) {
    checkSessionExists(sessionId);
    var log = findLog(sessionId);
    if (log.size() != expectedVersion)
      return false;
    var before = mkUploadIds(EventFilter.active().apply(log));
    var after = mkUploadIds(EventFilter.active().apply(Stream.concat(log.stream(), events.stream()).toList()));
    var docs = IntStream.range(0, events.size())
        .mapToObj(i -> mkEventDoc(sessionId, expectedVersion + i, events.get(i)))
        .toList();
    mongoTemplate.insert(docs, EVENTS);
    before.stream().filter(id -> !after.contains(id)).forEach(uploadClaimService::release);
    return true;
  }

  /// Throws for a session with no shell, as the SPI asks of both appends.
  private void checkSessionExists(String sessionId) {
    if (!mongoTemplate.exists(mkQuery(sessionId), SessionDoc.class, COLLECTION))
      throw new IllegalArgumentException("Session not found: %s".formatted(sessionId));
  }

  /// The uploads of the assistant attachments on `events`; other media carries no id.
  private Set<ObjectId> mkUploadIds(List<SessionEvent> events) {
    return events.stream()
        .filter(SessionEvent::hasMessage)
        .flatMap(e -> e.getMessage() instanceof UserMessage u ? u.getMedia().stream() : Stream.empty())
        .map(Media::getId)
        .filter(Objects::nonNull)
        .map(ObjectId::new)
        .collect(Collectors.toSet());
  }

  /// The token [#appendEvents] checks: the log's event count (append-only, so it grows with every append); 0 for an
  /// unknown session per the SPI.
  @Override
  public long getEventVersion(String sessionId) {
    return mongoTemplate.count(mkEventsQuery(sessionId), EventDoc.class, EVENTS);
  }

  /// Whole-log read, then the SPI's own in-memory match + window (`EventFilter.apply`); unknown session → empty.
  @Override
  public List<SessionEvent> findEvents(String sessionId, EventFilter filter) {
    return filter.apply(findLog(sessionId));
  }

  /// The document under metadata `key` of the session's newest message that carries it; empty when none does.
  public Optional<Document> findLastMetadata(String sessionId, String key) {
    var path = "%s.metadata.%s".formatted(mkPath(EventDoc::payload), key);
    var query = mkEventsQuery(sessionId).addCriteria(where(path).exists(true))
        .with(Sort.by(Sort.Direction.DESC, mkPath(EventDoc::seq))).limit(1);
    var doc = mongoTemplate.findOne(query, EventDoc.class, EVENTS);
    return Optional.ofNullable(doc).map(d -> d.payload().get("metadata", Document.class).get(key, Document.class));
  }

  /// The session's log as SPI events, in order.
  private List<SessionEvent> findLog(String sessionId) {
    var bySeq = Sort.by(mkPath(EventDoc::seq));
    return mongoTemplate.find(mkEventsQuery(sessionId).with(bySeq), EventDoc.class, EVENTS).stream()
        .map(this::mkEvent)
        .toList();
  }

  // --- mappers

  /// Session ids are run ids: a non-hex id is a programmer error and fails here.
  private Query mkQuery(String sessionId) {
    return Query.query(where(SessionDoc::id).is(new ObjectId(sessionId)));
  }

  /// The events of one session.
  private Query mkEventsQuery(String sessionId) {
    return Query.query(where(EventDoc::sessionId).is(new ObjectId(sessionId)));
  }

  /// Doc shell → SPI session, ObjectIds back to hex.
  private Session mkSession(SessionDoc doc) {
    return Session.builder()
        .id(doc.id().toString())
        .createdAt(doc.createdAt())
        .expiresAt(doc.expiresAt())
        .metadata(doc.metadata())
        .build();
  }

  /// SPI event → event doc at `seq` in its session's log.
  private EventDoc mkEventDoc(String sessionId, long seq, SessionEvent event) {
    var encoded = codec.encode(event);
    return new EventDoc(null, new ObjectId(sessionId), seq, event.getId(), event.getTimestamp(), encoded.type().name(),
        new Document(event.getMetadata()), encoded.messageType(), encoded.text(), Document.parse(encoded.payload()));
  }

  /// Event doc → SPI event.
  private SessionEvent mkEvent(EventDoc doc) {
    var encoded = new EncodedEvent(EventType.of(doc.type()), doc.messageType(), doc.text(), doc.payload().toJson());
    return codec.decode(encoded)
        .id(doc.eventId())
        .sessionId(doc.sessionId().toString())
        .timestamp(doc.ts())
        .metadata(doc.metadata())
        .build();
  }
}
