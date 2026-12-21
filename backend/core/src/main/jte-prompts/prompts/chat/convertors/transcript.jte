@import java.time.ZoneOffset
@import java.time.format.DateTimeFormatter
@import java.util.List
@import org.springframework.ai.chat.messages.AssistantMessage
@import org.springframework.ai.chat.messages.ToolResponseMessage
@import org.springframework.ai.chat.messages.UserMessage
@import pumpup.core.agent.RunTranscriptService.Turn
@import pumpup.domain.run.Run

<%-- The readRunTranscript tool's result: an index of every turn, then the selected turn's messages in order.
     Times are UTC, as the timeline's are, so a turn can be matched to an event. --%>
@param Run run
@param List<Turn> turns
@param int selected
!{var day = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);}
!{var time = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC);}
# Run ${run.name()} (${run.id().toString()}) — ${turns.size()} turn@if(turns.size() != 1)s@endif, times UTC
@if(turns.isEmpty())
(no turns yet: the agent has not worked on this run)
@else
@for(var t : turns)
!{var calls = t.countToolCalls();}
  ${t.number()}  ${day.format(t.start())}–${day.format(t.end())}  ${calls} tool call@if(calls != 1)s@endif@if(t.callsGateTool()), gate call@endif@if(t.number() == selected)  <- shown@endif
@endfor
!{var shown = turns.get(selected - 1);}

## Turn ${selected} — ${day.format(shown.start())}
<%-- [text] is either a thought summary or the closing reply: the session does not record which. --%>
@for(var e : shown.events())
!{var at = time.format(e.getTimestamp());}
@if(e.getMessage() instanceof UserMessage user)
[prompt ${at}] ${user.getText()}
@elseif(e.getMessage() instanceof AssistantMessage assistant)
@if(assistant.getText() != null && !assistant.getText().isBlank())
[text ${at}] ${assistant.getText()}
@endif
@for(var call : assistant.getToolCalls())
[call ${call.name()} ${at}] ${call.arguments()}
@endfor
@elseif(e.getMessage() instanceof ToolResponseMessage tool)
@for(var r : tool.getResponses())
[result ${r.name()} ${at}] ${r.responseData()}
@endfor
@endif
@endfor
@endif
