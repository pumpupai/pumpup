@import pumpup.domain.data.Form

<%-- After a submit: a fixed thanks line, and a link back to the form for another response. --%>
@param String orgName
@param Form form

@template.layout(title = form.name(), orgName = orgName, content = @`
  <h1>Thanks, your response was sent.</h1>
  <p><a href="/public/f/${String.valueOf(form.publicToken())}">Submit another</a></p>
`)
