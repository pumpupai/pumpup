@import pumpup.core.hitl.RunAgent.Retry

<%-- The note that ends a retried turn's message: that it is a retry, and what happened to the last attempt's reply. --%>
@param Retry retry
!{var failure = retry.failure();}
This is attempt ${retry.attempt()} at this turn; the last attempt failed. Every tool call in the history above already ran: do not repeat it. Continue the turn from where the history ends.
@if(failure != null && failure.finish().equals("MAX_TOKENS"))
Your last reply hit the output limit and was thrown away, so it is not in the history@if(failure.tools().isEmpty()).@else and its calls did not run: ${String.join(", ", failure.tools())}.@endif Keep each reply and each tool call's text short: build large content with a script in Bash or copy a file, write long text in parts over several replies, and never repeat one call many times.
@elseif(failure != null && failure.finish().equals("MALFORMED_FUNCTION_CALL"))
Your last reply had a tool call that could not be parsed, and was thrown away, so it is not in the history@if(failure.tools().isEmpty()).@else and its calls did not run: ${String.join(", ", failure.tools())}.@endif@if(!failure.message().isBlank()) Gemini said: ${failure.message()}@endif Check the tool's argument names and types, and keep arguments short.
@elseif(failure != null)
Your last reply ended abnormally (${failure.finish()}) and was thrown away, so it is not in the history@if(failure.tools().isEmpty()).@else and its calls did not run: ${String.join(", ", failure.tools())}.@endif@if(!failure.message().isBlank()) Gemini said: ${failure.message()}@endif
@endif
