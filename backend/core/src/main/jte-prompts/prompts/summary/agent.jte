@import pumpup.domain.project.Agent
@import pumpup.domain.project.Project

<%-- The Playbook summary of one agent: the prompt of one flash-lite call, whose whole reply is stored. --%>
@param Project project
@param Agent agent

Write what this agent does, for a card on its project's Playbook page that the project's team reads.

- About 300 characters of plain English, in one paragraph, present tense ("Reads each new invoice…").
- Say what starts its work, what it does, and what it produces or who it hands to.
- If its instructions start another agent of the project, name that agent.
- No ids, step names, tool names, metadata keys or markdown. Do not mention schedules or webhooks: the card shows them.
- Reply with the paragraph only.

## Project: ${project.name()}
@template.prompts.chat.convertors.instructions(instructions = project.instructions())

@template.prompts.chat.convertors.agent(agent = agent)
