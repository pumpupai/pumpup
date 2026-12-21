<%-- A link that is gone (no org named) or a form that can't take responses now. --%>
@param String orgName = null
@param String message

@template.layout(title = "Form unavailable", orgName = orgName, content = @`
  <h1>${message}</h1>
`)
