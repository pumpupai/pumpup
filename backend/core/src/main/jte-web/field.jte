@import java.util.List
@import java.util.Objects
@import org.springframework.util.MultiValueMap
@import pumpup.domain.run.RunTypes.Field

<%-- One form field as a native input named by its id, laid out as a Mantine one: the label (a red asterisk when
     required), the description under it, then the control. The browser checks the bounds the server checks again. --%>
@param Field field
@param MultiValueMap<String, String> values

!{var value = values.getFirst(field.id());}
!{var chosen = values.getOrDefault(field.id(), List.of());}
@if(field instanceof Field.Switch)
  <div class="field">
    <label class="choice">
      <input type="checkbox" role="switch" name="${field.id()}" checked="${!chosen.isEmpty()}">
      ${field.label()}
    </label>
    @if(field.description() != null)
      <small class="description choice-description">${field.description()}</small>
    @endif
  </div>
@elseif(field instanceof Field.Multiselect m)
  <fieldset class="field">
    <legend>${field.label()}@if(field.required())<span class="required" aria-hidden="true"> *</span>@endif</legend>
    @if(field.description() != null)
      <small class="description">${field.description()}</small>
    @endif
    @for(var option : m.options())
      <label class="choice">
        <input type="checkbox" name="${field.id()}" value="${option}" checked="${chosen.contains(option)}">
        ${option}
      </label>
    @endfor
  </fieldset>
@else
  <div class="field">
    <label for="${field.id()}">${field.label()}@if(field.required())<span class="required" aria-hidden="true"> *</span>@endif</label>
    @if(field.description() != null)
      <small class="description">${field.description()}</small>
    @endif
    @if(field instanceof Field.Text t)
      !{var type = switch (t.format()) { case EMAIL -> "email"; case PHONE -> "tel"; case URL -> "url"; case null -> "text"; };}
      <input id="${field.id()}" type="${type}" name="${field.id()}" value="${value}" required="${t.required()}"
             minlength="${Objects.toString(t.minLength(), null)}" maxlength="${Objects.toString(t.maxLength(), null)}">
    @elseif(field instanceof Field.TextArea t)
      <textarea id="${field.id()}" name="${field.id()}" rows="4" required="${t.required()}"
                minlength="${Objects.toString(t.minLength(), null)}" maxlength="${Objects.toString(t.maxLength(), null)}">${value}</textarea>
    @elseif(field instanceof Field.Number n)
      <input id="${field.id()}" type="number" name="${field.id()}" value="${value}" required="${n.required()}"
             step="${n.integerOnly() ? "1" : "any"}" min="${Objects.toString(n.min(), null)}" max="${Objects.toString(n.max(), null)}">
    @elseif(field instanceof Field.Slider s)
      <input id="${field.id()}" type="range" name="${field.id()}" value="${value != null ? value : String.valueOf(s.min())}"
             required="${s.required()}" min="${String.valueOf(s.min())}" max="${String.valueOf(s.max())}"
             step="${Objects.toString(s.step(), "any")}">
    @elseif(field instanceof Field.Select s)
      <select id="${field.id()}" name="${field.id()}" required="${s.required()}">
        <option value="">Choose…</option>
        @for(var option : s.options())
          <option selected="${option.equals(value)}">${option}</option>
        @endfor
      </select>
    @elseif(field instanceof Field.DateField d)
      <input id="${field.id()}" type="date" name="${field.id()}" value="${value}" required="${d.required()}"
             min="${Objects.toString(d.min(), null)}" max="${Objects.toString(d.max(), null)}">
    @elseif(field instanceof Field.Time t)
      <input id="${field.id()}" type="time" name="${field.id()}" value="${value}" required="${t.required()}"
             min="${Objects.toString(t.min(), null)}" max="${Objects.toString(t.max(), null)}">
    @elseif(field instanceof Field.DateTime dt)
      <input id="${field.id()}" type="datetime-local" name="${field.id()}" value="${value}" required="${dt.required()}"
             min="${Objects.toString(dt.min(), null)}" max="${Objects.toString(dt.max(), null)}">
    @elseif(field instanceof Field.FileField f)
      <input id="${field.id()}" type="file" name="${field.id()}" required="${f.required()}" multiple="${f.multiple()}">
    @endif
  </div>
@endif
