@import java.util.List
@import pumpup.domain.project.Agent
@import pumpup.domain.project.Project
@import pumpup.domain.data.Form
@import pumpup.domain.data.TableService.TableCount
@import pumpup.domain.integration.McpConnection
@import tools.jackson.databind.json.JsonMapper

<%-- The assistant's snapshot: the project as the turn began, its agents, forms and tables, and the organization's connections and
     secrets. Last in the system prompt, so the fixed methods above stay cacheable. --%>
@param Project project
@param List<Agent> agents
@param List<Form> forms
@param List<TableCount> tables
@param List<McpConnection> connections
@param List<String> secretNames

# The project now
The project, its agents and the organization's connections and secrets as this turn began. Your own writes in this turn are not shown here; the next turn shows them.

## Project: ${project.name()} (${project.id().toString()})
Link: /projects/${project.id().toString()}
Icon: ${project.icon()}
@template.prompts.chat.convertors.instructions(instructions = project.instructions())
Metadata: ${project.metadata().toJson()}
Scratch pad: ${project.scratchPad().toJson()}
Files: @if(project.files().isEmpty())(none)@else@for(var f : project.files())${f.label()}; @endfor@endif

## Agents
@if(agents.isEmpty())
(none yet)
@endif
@for(var agent : agents)
@template.prompts.chat.convertors.agent(agent = agent)
@endfor

## Forms
Forms members fill in on the project's Forms page; each submission starts a run of the form's agent. Fields are JSON in the shape saveForm takes.
@if(forms.isEmpty())
(none)
@endif
@for(var form : forms)
### Form: ${form.name()} (${form.id().toString()})
Agent: ${form.agentId().toString()}
Description: @if(form.description().isBlank())(none)@else${form.description()}@endif
Public link: @if(form.hasPublicLink())on (copy it from the Forms page)@else off@endif
Fields: ${JsonMapper.shared().writeValueAsString(form.fields())}
@endfor

## Tables
Tables of rows the agents write and read as they run; members see them on the project's Tables page. Rows can have different fields; the fields are every field seen in a row so far.
@if(tables.isEmpty())
(none)
@endif
@for(var t : tables)
### Table: ${t.table().name()} (${t.table().id().toString()})
Description: @if(t.table().description().isBlank())(none)@else${t.table().description()}@endif
Key field: ${t.table().keyField()}
Fields: @if(t.table().fields().isEmpty())(none yet)@else${String.join(", ", t.table().fields())}@endif
Rows: ${t.rows()}
@endfor

## Connections
The organization's MCP connections. Only an ACTIVE one gives agents tools; a connection added to the project gives its tools to every agent of the project.
@if(connections.isEmpty())
(none)
@endif
@for(var c : connections)
- ${c.label()} (${c.id().toString()}) — ${c.status()}@if(project.mcpConnections().contains(c.id())), added to this project@endif, ${c.provider() != null ? c.provider() : c.mcpUrl()}
@endfor

## Secrets
The names of the organization's secrets. Agent scripts get each one as an environment variable; values are never shown.
@if(secretNames.isEmpty())
(none)
@endif
@for(var name : secretNames)
- ${name}
@endfor
