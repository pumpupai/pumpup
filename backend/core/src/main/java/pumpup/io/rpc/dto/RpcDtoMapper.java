package pumpup.io.rpc.dto;

import module java.base;

import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;
import org.springframework.security.core.GrantedAuthority;

import pumpup.domain.auth.Tenant;
import pumpup.domain.data.Table;
import pumpup.domain.auth.User;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.project.Project;
import pumpup.core.upload.UploadService.ResolvedUpload;
import pumpup.domain.run.Event;
import pumpup.domain.run.Run;
import pumpup.domain.project.Agent;
import pumpup.domain.data.Form;
import pumpup.domain.project.WebhookAuth;
import pumpup.domain.project.ProjectTypes.AgentSummary;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.integration.Secret;
import pumpup.io.rpc.dto.SecretDto.SecretRow;
import pumpup.io.rpc.dto.ProjectDto.ProjectDetail;
import pumpup.io.rpc.dto.ProjectDto.ProjectRow;
import pumpup.io.rpc.dto.ProjectDto.FormRow;
import pumpup.io.rpc.dto.ProjectDto.ResultRow;
import pumpup.io.rpc.dto.ProjectDto.TableSummary;
import pumpup.io.rpc.dto.ProjectDto.UserRow;
import pumpup.io.rpc.dto.CommonDto.AuthDTO.AuthTenant;
import pumpup.io.rpc.dto.CommonDto.AuthDTO.AuthUser;
import pumpup.io.rpc.dto.McpConnectionDto.McpConnectionRow;
import pumpup.io.rpc.dto.EventsDto.EventRow;
import pumpup.io.rpc.dto.HitlDto.QueueRow;
import pumpup.io.rpc.dto.HitlDto.RequestDetail;
import pumpup.io.rpc.dto.AgentDto.AgentDetail;
import pumpup.io.rpc.dto.AgentDto.AgentRow;
import pumpup.io.rpc.dto.AgentDto.WebhookView;
import pumpup.io.rpc.dto.AgentDto.RunDetail;
import pumpup.io.rpc.dto.AgentDto.RunRef;
import pumpup.io.rpc.dto.AgentDto.RunRow;

/// MapStruct entity → DTO mapper for the whole `io.rpc.dto` surface — one mapper per IO boundary, not one per
/// entity. Sibling to [DtoService], which assembles the DTOs that need more than one entity.
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface RpcDtoMapper {

  // ── Auth ─────────────────────────────────────────────────────────────────

  /// `shortName` is a derived method on `User`, not a record component — MapStruct needs an explicit
  /// expression to pick it up.
  @Mapping(target = "shortName", expression = "java(user.shortName())")
  AuthUser toAuthUser(User user);

  /// [Tenant] → [AuthTenant] for the FE session bootstrap.
  AuthTenant toAuthTenant(Tenant tenant);

  /// Composes the current caller's user and tenant halves into one [CommonDto.AuthDTO].
  default CommonDto.AuthDTO toAuthDTO(User user, Tenant tenant) {
    return new CommonDto.AuthDTO(toAuthUser(user), toAuthTenant(tenant));
  }

  // ── Agents / HITL ─────────────────────────────────────────────────────────

  /// [Project] and its agents → [ProjectRow] for `projects.list` and `projects.create`.
  ProjectRow toProjectRow(Project project, List<AgentSummary> agents);

  /// [Project], its agents, its forms and its tables → [ProjectDetail] for `projects.get` and the project edits.
  @Mapping(target = "summary", source = "project.summary.text")
  ProjectDetail toProjectDetail(Project project, List<AgentSummary> agents, List<Form> forms, List<Table> tables);

  /// [Form] → [FormRow] for [ProjectDetail].
  FormRow toFormRow(Form form);

  /// [Table] → [TableSummary] for [ProjectDetail].
  TableSummary toTableSummary(Table table);

  /// A file's name, for the label-only file lists.
  default String toFileLabel(Attachment file) {
    return file.label();
  }

  /// [User] → [UserRow] for the project's member list and its picker.
  @Mapping(target = "name", source = "fullName")
  UserRow toUserRow(User user);

  /// [Run] → [RunRow] for `runs.list` rows.
  @Mapping(target = "createdAt", source = "doc.audit.createdAt")
  RunRow toRunRow(Run run);

  /// [Run] → [RunDetail]; `openRequests` (`HitlQueryService`) and `parent` are composed by the endpoint, the rest
  /// comes off the run.
  @Mapping(target = "id", source = "run.id")
  @Mapping(target = "agentId", source = "run.agentId")
  @Mapping(target = "name", source = "run.name")
  RunDetail toRunDetail(Run run, List<QueueRow> openRequests, @Nullable RunRef parent);

  /// [Run] → [RunRef], as a run detail names its parent.
  RunRef toRunRef(Run run);

  /// [AgentSummary] → [AgentRow], the rows nested in an [ProjectRow].
  AgentRow toAgentRow(AgentSummary agent);

  /// [Agent] → [AgentDetail] for `agents.get`.
  @Mapping(target = "summary", source = "summary.text")
  AgentDetail toAgentDetail(Agent agent);

  /// [WebhookAuth] → [WebhookView], dropping the secret.
  default WebhookView toWebhookView(WebhookAuth auth) {
    return switch (auth) {
      case WebhookAuth.ApiKey() -> new WebhookView.ApiKeyView();
      case WebhookAuth.Open(var eventIdHeader) -> new WebhookView.OpenView(eventIdHeader);
      case WebhookAuth.Hmac(var header, var encoding, var prefix, _, var eventIdHeader) ->
        new WebhookView.HmacView(header, encoding, prefix, eventIdHeader);
      case WebhookAuth.StandardWebhooks _ -> new WebhookView.StandardWebhooksView();
    };
  }

  /// A pending request [Event] → one queue row; `summary` comes off the typed request payload.
  default QueueRow toQueueRow(Event request) {
    var summary = request.requestSummary();
    return new QueueRow(request.id(), request.runId(), request.projectId(), request.agentId(), request.eventType(),
        summary, request.timestamp());
  }

  /// A request [Event] + its pending flag → the decide/provide detail view.
  default RequestDetail toRequestDetail(Event request, boolean pending) {
    return new RequestDetail(request.id(), request.runId(), request.agentId(), request.eventType(),
        request.timestamp(), pending, request.payload());
  }

  /// Any [Event] → one general-read row; drops tenant/audit meta. The acting user's `actorName` is
  /// resolved by the endpoint and passed in, kept out of the pure event→row map.
  EventRow toEventRow(Event event, @Nullable String actorName);

  /// A published file of `e` → one Results row; the names are resolved by the endpoint, as for [#toEventRow].
  default ResultRow toResultRow(Event e, Attachment f, ResolvedUpload file, String agentName, String runName) {
    return new ResultRow(file, f.label(), e.agentId(), agentName, e.runId(), runName, e.timestamp());
  }

  /// [McpConnection] → one settings row; `connectedByName` is resolved by the endpoint, as for [#toEventRow].
  default McpConnectionRow toMcpConnectionRow(McpConnection c, @Nullable String connectedByName) {
    return new McpConnectionRow(c.id(), c.label(), c.provider(), c.mcpUrl(), c.status(), c.connectedBy(),
        connectedByName, c.audit().lastModifiedAt(), c.auth().isOAuth());
  }

  /// [Secret] → one settings row, without the value; `updatedByName` is resolved by the endpoint.
  default SecretRow toSecretRow(Secret s, @Nullable String updatedByName) {
    return new SecretRow(s.id(), s.name(), s.updatedBy(), updatedByName, s.audit().lastModifiedAt());
  }

  // ── Primitive converters ─────────────────────────────────────────────────

  /// `ZoneId` → its IANA id string — the wire format for `AuthUser.timezone`.
  default String map(ZoneId id) {
    return id.getId();
  }

  /// `Locale` → its BCP 47 tag — the wire format for `AuthUser.locale`.
  default String map(Locale l) {
    return l.toLanguageTag();
  }

  // Helper methods
  /// Spring `GrantedAuthority` → role-name strings — MapStruct's implicit collection converter; not currently
  /// invoked by any mapping in this file.
  default List<String> authoritiesToRoles(Collection<? extends GrantedAuthority> authorities) {
    return authorities.stream()
        .map(GrantedAuthority::getAuthority)
        .toList();
  }
}
