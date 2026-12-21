@import pumpup.domain.project.Agent
@import tools.jackson.databind.json.JsonMapper

<%-- One agent in full. Steps, schedule and MCP tools are JSON in the shape the update tools take, so a change starts from
     them as they are. --%>
@param Agent agent

### Agent: ${agent.name()} (${agent.id().toString()})
Link: /projects/${agent.projectId().toString()}/agents/${agent.id().toString()}
@template.prompts.chat.convertors.instructions(instructions = agent.instructions())
Steps: ${JsonMapper.shared().writeValueAsString(agent.steps())}
Metadata: ${agent.metadata().toJson()}
Schedule: @if(agent.schedule() == null)(none)@else${JsonMapper.shared().writeValueAsString(agent.schedule())}@endif
MCP tools: @if(agent.mcpTools().isEmpty())(none)@else${JsonMapper.shared().writeValueAsString(agent.mcpTools())}@endif
Files: @if(agent.files().isEmpty())(none)@else@for(var f : agent.files())${f.label()}; @endfor@endif
