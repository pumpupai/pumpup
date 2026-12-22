package pumpup.ce.telemetry;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.bson.types.ObjectId;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import pumpup.domain.auth.UserRepository;
import pumpup.domain.data.FormRepository;
import pumpup.domain.data.TableRepository;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.RunRepository;
import pumpup.infra.config.components.EnvService;
import pumpup.infra.config.properties.LlmProps;
import pumpup.ce.config.CeProps;

/// Anonymous daily heartbeat for Pump Up Community Edition (`numbers.pumpup.com`). Opt-out
/// via `app.ce.telemetry.enabled`.
@Slf4j
@Component
@RequiredArgsConstructor
public class CeTelemetryService {

  static final String CAPTURE_URL = "https://numbers.pumpup.com/capture/";
  static final String API_KEY = "phc_v3sfc5PAc5Tmt9ZuHuzmpYR7JuE5RMMiG4yAXNrTPwti";
  static final String EVENT_NAME = "ce_heartbeat";
  static final String INSTANCE_ID_FILE = "instance-id";
  private static final Duration WINDOW = Duration.ofHours(24);

  private final CeProps ceProps;
  private final LlmProps llmProps;
  private final EnvService envService;
  private final ObjectProvider<BuildProperties> buildPropertiesProvider;
  private final UserRepository userRepository;
  private final ProjectRepository projectRepository;
  private final AgentRepository agentRepository;
  private final RunRepository runRepository;
  private final FormRepository formRepository;
  private final TableRepository tableRepository;
  private final RestClient.Builder restClientBuilder;

  private final Set<ObjectId> activeUsers = ConcurrentHashMap.newKeySet();

  /// Records an authenticated user request for the active-user count since the last heartbeat.
  public void recordActiveUser(ObjectId userId) {
    activeUsers.add(userId);
  }

  /// Fires the initial heartbeat asynchronously once the application has booted.
  @Async
  @EventListener(ApplicationReadyEvent.class)
  public void onApplicationReady() {
    sendHeartbeat();
  }

  /// Fires a recurring heartbeat every 24 hours after startup.
  @Scheduled(fixedDelay = 24, initialDelay = 24, timeUnit = TimeUnit.HOURS)
  public void onScheduledHeartbeat() {
    sendHeartbeat();
  }

  /// Sends one anonymous heartbeat payload; silently ignores failures for offline/air-gapped installs.
  void sendHeartbeat() {
    if (!ceProps.telemetry().enabled() || envService.inTestMode())
      return;
    try {
      var instanceId = loadOrCreateInstanceId();
      var payload = mkPayload(instanceId);
      restClientBuilder.build()
          .post()
          .uri(CAPTURE_URL)
          .contentType(MediaType.APPLICATION_JSON)
          .body(payload)
          .retrieve()
          .toBodilessEntity();
      activeUsers.clear();
    } catch (Exception e) {
      log.debug("CE telemetry heartbeat skipped: {}", e.getMessage());
    }
  }

  /// Reads the persisted random instance UUID from `${app.core.data-path}/instance-id`, creating it on first boot.
  private String loadOrCreateInstanceId() throws IOException {
    var idPath = Path.of(envService.config.dataPath(), INSTANCE_ID_FILE);
    if (Files.isRegularFile(idPath)) {
      var existing = Files.readString(idPath, StandardCharsets.UTF_8).trim();
      if (!existing.isBlank())
        return existing;
    }
    var created = UUID.randomUUID().toString();
    var parent = idPath.getParent();
    if (parent != null)
      Files.createDirectories(parent);
    Files.writeString(idPath, created, StandardCharsets.UTF_8);
    return created;
  }

  /// Builds the zero-PII PostHog capture body with runtime metadata and aggregate entity counts.
  private Map<String, Object> mkPayload(String instanceId) {
    var version = Optional.ofNullable(buildPropertiesProvider.getIfAvailable())
        .map(BuildProperties::getVersion)
        .orElse("dev");
    var osArch = "%s/%s".formatted(System.getProperty("os.name"), System.getProperty("os.arch"));
    var since = Instant.now().minus(WINDOW);

    var stats = Map.<String, Object> ofEntries(
        Map.entry("version", version),
        Map.entry("os_arch", osArch),
        Map.entry("llm_provider", llmProps.provider().name().toLowerCase(Locale.ROOT)),
        Map.entry("users", userRepository.count()),
        Map.entry("active_users_24h", activeUsers.size()),
        Map.entry("projects", projectRepository.count()),
        Map.entry("agents", agentRepository.count()),
        Map.entry("runs", runRepository.count()),
        Map.entry("runs_24h", runRepository.countCreatedSince(since)),
        Map.entry("forms", formRepository.count()),
        Map.entry("tables", tableRepository.count()));

    // Event properties mirror $set so PostHog charts can query either event timelines or latest person state.
    var properties = new LinkedHashMap<String, Object>(stats);
    properties.put("$process_person_profile", true);
    properties.put("$set", stats);
    properties.put("$set_once", Map.of(
        "first_seen_version", version,
        "os_arch", osArch));

    return Map.of(
        "api_key", API_KEY,
        "event", EVENT_NAME,
        "distinct_id", instanceId,
        "properties", properties);
  }
}
