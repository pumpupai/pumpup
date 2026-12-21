@import org.springframework.util.MultiValueMap
@import pumpup.core.hitl.HumanInputService
@import pumpup.domain.data.Form

<%-- The public form: its name and description, then a card with the fields, the notes box, the Turnstile widget and
     Submit. `values` refills a re-render. --%>
@param String orgName
@param Form form
@param String siteKey
@param MultiValueMap<String, String> values
@param String error = null

@template.layout(title = form.name(), orgName = orgName, turnstile = true, content = @`
  <hgroup>
    <h1>${form.name()}</h1>
    @if(!form.description().isBlank())
      <p>${form.description()}</p>
    @endif
  </hgroup>
  @if(error != null)
    <p class="alert" role="alert">${error}</p>
  @endif
  <article>
    <form method="post" enctype="multipart/form-data">
      @for(var field : form.fields())
        @template.field(field = field, values = values)
      @endfor
      <div class="field">
        <label for="${HumanInputService.EXTRA_NOTES}">Anything else?</label>
        <textarea id="${HumanInputService.EXTRA_NOTES}" name="${HumanInputService.EXTRA_NOTES}" rows="3">${values.getFirst(HumanInputService.EXTRA_NOTES)}</textarea>
      </div>
      <div class="cf-turnstile" data-sitekey="${siteKey}" data-callback="onTurnstileSolved"
           data-expired-callback="onTurnstileLost" data-error-callback="onTurnstileLost"></div>
      <button type="submit" disabled>Submit</button>
    </form>
    <script src="/public/assets/form.js" defer></script>
  </article>
`)
