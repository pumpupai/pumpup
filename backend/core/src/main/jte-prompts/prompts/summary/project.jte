@import java.util.List
@import pumpup.domain.project.Agent
@import pumpup.domain.project.Project

<%-- The Playbook summary of a project: the prompt of one flash-lite call, whose whole reply is stored. It reads the agents'
     summaries, so it runs after theirs. --%>
@param Project project
@param List<Agent> agents

Write what this project does, for the top of its Playbook page that the project's team reads.

- About 300 characters of plain English, in one paragraph, present tense ("Handles supplier invoices from…").
- Say the job it does for the team and how its agents share the work, naming them.
- Describe only what the instructions and agents below say; if the project has no agents yet, say so in one sentence.
- No ids, tool names or markdown.
- Reply with the paragraph only.

## Project: ${project.name()}
@template.prompts.chat.convertors.instructions(instructions = project.instructions())

## Agents
@if(agents.isEmpty())
(none)
@else
@for(var a : agents)
- ${a.name()}: @if(a.summary().text().isEmpty())(no summary)@else${a.summary().text()}@endif
@endfor
@endif
