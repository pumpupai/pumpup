<%-- One instructions text, a project's or an agent's, quoted; blank shows as (none). --%>
@param String instructions
@if(instructions.isBlank())
Instructions: (none)
@else
Instructions:
"""
${instructions}
"""
@endif
