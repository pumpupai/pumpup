package pumpup.io.rest;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import gg.jte.generated.web.WebTemplates;

import pumpup.common.exceptions.Exceptions.PaymentRequiredException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.core.hitl.HumanInputService;
import pumpup.core.upload.UploadService;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.data.Form;
import pumpup.domain.data.FormRepository;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.run.Run;
import pumpup.external.BotProtectionService;
import pumpup.infra.auth.AuthUtils;

/// Public HTML pages on `/public/**`, for people outside the org. A form's public link `/public/f/<token>` takes
/// answers that start a run of the form's agent under the form's org; an unknown or turned-off token is a 404.
@Slf4j
@RestController
@RequiredArgsConstructor
public class PublicController {
  private static final String TURNSTILE_PARAM = "cf-turnstile-response";
  private static final int MAX_FILES = 10;
  private static final DataSize MAX_FILES_SIZE = DataSize.ofMegabytes(25);

  private final FormRepository formRepository;
  private final TenantStore tenantStore;
  private final HumanInputService humanInputService;
  private final UploadService uploadService;
  private final BotProtectionService botProtectionService;
  private final WebTemplates webTemplates;

  /// `GET /public/f/{token}` — the empty form.
  @GetMapping("/public/f/{token}")
  public ResponseEntity<String> show(@PathVariable UUID token) {
    // no principal: the token picks the form across tenants
    return formRepository.findByPublicToken(token)
        .map(form -> {
          var tenant = tenantStore.get();
          return mkFormPage(HttpStatus.OK, tenant.name(), form, new LinkedMultiValueMap<>(), null);
        })
        .orElseGet(this::mkNotFoundPage);
  }

  /// The form page with the entered `values`, and `error` above the form on a re-render.
  private ResponseEntity<String> mkFormPage(HttpStatus status, String orgName, Form form,
      MultiValueMap<String, String> values, @Nullable String error) {
    var html = webTemplates.form(orgName, form, botProtectionService.siteKey(), values, error).render();
    return mkPage(status, html);
  }

  /// The 404 page for an unknown or turned-off link; it names no org.
  private ResponseEntity<String> mkNotFoundPage() {
    var html = webTemplates.unavailable(null, "This form isn't available.").render();
    return mkPage(HttpStatus.NOT_FOUND, html);
  }

  /// A link whose token is not a UUID, such as one cut short in an email, gets the same 404 page.
  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  public ResponseEntity<String> handleBadToken() {
    return mkNotFoundPage();
  }

  private static ResponseEntity<String> mkPage(HttpStatus status, String html) {
    return ResponseEntity.status(status).contentType(MediaType.TEXT_HTML).body(html);
  }

  /// `POST /public/f/{token}` — a filled-in form as `multipart/form-data`: the answers under their field ids, the
  /// notes, the Turnstile token and the file parts. A bad submit re-renders the form with the message, as a 400.
  @PostMapping(value = "/public/f/{token}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<String> submit(@PathVariable UUID token, @RequestParam MultiValueMap<String, String> params,
      MultipartHttpServletRequest request) {
    return formRepository.findByPublicToken(token)
        .map(form -> doSubmit(form, params, request.getMultiFileMap()))
        .orElseGet(this::mkNotFoundPage);
  }

  /// Submit the form once the Turnstile check passes.
  private ResponseEntity<String> doSubmit(Form form, MultiValueMap<String, String> params,
      MultiValueMap<String, MultipartFile> parts) {
    var tenant = tenantStore.get();
    var turnstileToken = Objects.requireNonNullElse(params.getFirst(TURNSTILE_PARAM), "");
    var verdict = botProtectionService.verify(turnstileToken);
    return switch (verdict.success()) {
      case true -> submitAsOrg(tenant, form, params, parts);
      case false -> {
        log.warn("Form {} submit refused: Turnstile check failed {}", form.id(), verdict.errorCodes());
        yield mkFormPage(HttpStatus.BAD_REQUEST, tenant.name(), form, params, "Please complete the check.");
      }
    };
  }

  /// Submit the answers under the org's system principal, then render the thanks page, or the page for the error.
  private ResponseEntity<String> submitAsOrg(Tenant tenant, Form form, MultiValueMap<String, String> params,
      MultiValueMap<String, MultipartFile> parts) {
    try {
      AuthUtils.callAsOrg(tenant, () -> submitAnswers(form, params, parts));
      var html = webTemplates.thanks(tenant.name(), form).render();
      return mkPage(HttpStatus.OK, html);
    } catch (ValidationException e) {
      log.warn("Form {} submit refused: {}", form.id(), e.getMessage());
      return mkFormPage(HttpStatus.BAD_REQUEST, tenant.name(), form, params, e.getMessage());
    } catch (PaymentRequiredException _) {
      // the org's plan or credits can't start a run
      var html = webTemplates.unavailable(tenant.name(), "This form isn't accepting responses right now.").render();
      return mkPage(HttpStatus.PAYMENT_REQUIRED, html);
    }
  }

  /// Store the files and start a run from the typed answers and notes, flagged as from the public link.
  private Run submitAnswers(Form form, MultiValueMap<String, String> params,
      MultiValueMap<String, MultipartFile> parts) {
    var files = storeFiles(parts);
    var answers = mkAnswers(form.fields(), params, files);
    var notes = Objects.requireNonNullElse(params.getFirst(HumanInputService.EXTRA_NOTES), "");
    return humanInputService.submitForm(form.id(), answers, notes, true);
  }

  /// Store the non-empty file parts as uploads, by input name; more than 10 files or 25 MB in all is a
  /// [ValidationException].
  private MultiValueMap<String, Attachment> storeFiles(MultiValueMap<String, MultipartFile> parts) {
    // an empty file input still sends one part, with no bytes
    var files = parts.values().stream().flatMap(List::stream).filter(part -> !part.isEmpty()).toList();
    var size = files.stream().mapToLong(MultipartFile::getSize).sum();
    if (files.size() > MAX_FILES || size > MAX_FILES_SIZE.toBytes())
      throw new ValidationException("Send at most %d files and %d MB in all."
          .formatted(MAX_FILES, MAX_FILES_SIZE.toMegabytes()));
    var stored = new LinkedMultiValueMap<String, Attachment>();
    files.forEach(part -> stored.add(part.getName(), uploadService.storeAttachment(part)));
    return stored;
  }

  /// The form params as typed answers by field id; an empty param is no answer, and an unchecked switch is false.
  private static Map<String, Object> mkAnswers(List<Field> fields, MultiValueMap<String, String> params,
      MultiValueMap<String, Attachment> files) {
    var answers = new HashMap<String, Object>();
    for (var field : fields) {
      var values = params.getOrDefault(field.id(), List.of()).stream().filter(v -> !v.isEmpty()).toList();
      var first = values.stream().findFirst();
      Object answer = switch (field) {
        case Field.Switch _ -> !values.isEmpty();
        case Field.Multiselect _ -> values.isEmpty() ? null : values;
        case Field.FileField _ -> files.get(field.id());
        case Field.Number _,Field.Slider _ -> first.map(v -> parseNumber(field, v)).orElse(null);
        case Field.Text _,Field.TextArea _,Field.Select _,Field.DateField _,Field.Time _,Field.DateTime _ ->
          first.orElse(null);
      };
      if (answer != null)
        answers.put(field.id(), answer);
    }
    return answers;
  }

  /// A number param, whole for an integer-only number; text that is not one is a [ValidationException].
  private static Number parseNumber(Field field, String value) {
    try {
      // BigDecimal takes no NaN or Infinity; an integer-only number stays whole, as the SPA sends it
      var number = new BigDecimal(value);
      // a switch, not a ternary: a ternary promotes the long to double
      return switch (field instanceof Field.Number n && n.integerOnly()) {
        case true -> number.longValueExact();
        case false -> number.doubleValue();
      };
    } catch (NumberFormatException | ArithmeticException _) {
      throw new ValidationException("Answer %s is not a number".formatted(field.id()));
    }
  }
}
