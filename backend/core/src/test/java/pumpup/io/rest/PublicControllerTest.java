package pumpup.io.rest;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import pumpup.BaseIntegrationTest;
import pumpup.core.hitl.HumanInputService;
import pumpup.domain.auth.Tenant;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.common.Types;
import pumpup.domain.data.Form;
import pumpup.domain.data.FormService;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.external.TurnstileService;
import pumpup.external.BotProtectionService.VerifyResult;
import pumpup.infra.auth.AuthUtils;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/// The public form link over HTTP with no sign-in: the page, a submit that starts a run under the form's org, and
/// the refusals that re-render the form or 404.
@AutoConfigureMockMvc
class PublicControllerTest extends BaseIntegrationTest {

  @Autowired
  MockMvc mvc;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunRepository runRepository;
  @Autowired
  FormService formService;
  @Autowired
  TurnstileService turnstileService;

  private Tenant tenant;
  private Agent agent;
  private Form form;

  /// A public form on a new agent, then no principal: the requests come from outside the org.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    agent = agentRepository.insert(Agent.create(new ObjectId(), "Intake"));
    var fields = List.<Field> of(
        new Field.Text("customer", "Customer", null, true, null, null, null),
        new Field.Number("amount", "Amount", null, false, 0.0, null, false),
        new Field.Number("count", "Count", null, false, null, null, true),
        new Field.Switch("urgent", "Urgent", null, false),
        new Field.Multiselect("topics", "Topics", null, false,
            new LinkedHashSet<>(List.of("billing", "refund", "other"))),
        new Field.FileField("receipts", "Receipts", null, false, true));
    var created = formService.createForm(agent.projectId(), agent.id(), "Refund request", "", fields);
    form = formService.setPublic(created.id(), true);
    when(turnstileService.siteKey()).thenReturn("test-site-key");
    when(turnstileService.verify(anyString())).thenReturn(new VerifyResult(true, List.of()));
    AuthUtils.dropAuth();
  }

  @AfterEach
  void resetTurnstile() {
    Mockito.reset(turnstileService);
  }

  /// A submit to the form's link with the given answers; callers add params and files.
  private MockMultipartHttpServletRequestBuilder mkSubmit(UUID token) {
    return multipart("/public/f/{token}", token).param("cf-turnstile-response", "ok");
  }

  /// The runs of the form's agent, read with no principal.
  private List<Run> findRuns() {
    return runRepository.findByAgentId(agent.id());
  }

  /// The page renders every field type as a native input, escapes the form's text, and is publicly cacheable.
  @Test
  void showsEveryFieldType() throws Exception {
    setAgentAuth(tenant);
    var fields = List.<Field> of(
        new Field.Text("email", "Email", "Work email", true, 3, 80, Field.TextFormat.EMAIL),
        new Field.TextArea("story", "Story", null, false, null, 500),
        new Field.Number("count", "Count", null, false, 1.0, 9.0, true),
        new Field.Slider("score", "Score", null, false, 0.0, 1.0, null),
        new Field.Select("plan", "Plan", null, true, new LinkedHashSet<>(List.of("free", "pro"))),
        new Field.Multiselect("tags", "Tags", null, false, new LinkedHashSet<>(List.of("a", "b"))),
        new Field.DateField("day", "Day", null, false, LocalDate.of(2024, 1, 1), null),
        new Field.Time("at", "At", null, false, null, LocalTime.of(17, 0)),
        new Field.DateTime("when", "When", null, false, null, null),
        new Field.Switch("ok", "OK", null, true),
        new Field.FileField("docs", "Docs", null, false, false));
    var created = formService.createForm(agent.projectId(), agent.id(), "Every field", "<b>bold</b>", fields);
    var token = formService.setPublic(created.id(), true).publicToken();
    AuthUtils.dropAuth();

    mvc.perform(get("/public/f/{token}", token))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "public, max-age=120"))
        .andExpect(content().string(containsString("Test Org")))
        .andExpect(content().string(containsString("&lt;b&gt;bold&lt;/b&gt;")))
        .andExpect(content().string(containsString("type=\"email\"")))
        .andExpect(content().string(containsString("<textarea id=\"story\" name=\"story\"")))
        .andExpect(content().string(containsString("type=\"number\"")))
        .andExpect(content().string(containsString("type=\"range\"")))
        .andExpect(content().string(containsString("<select id=\"plan\" name=\"plan\" required")))
        .andExpect(content().string(containsString("value=\"b\"")))
        .andExpect(content().string(containsString("min=\"2024-01-01\"")))
        .andExpect(content().string(containsString("max=\"17:00\"")))
        .andExpect(content().string(containsString("type=\"datetime-local\"")))
        .andExpect(content().string(containsString("role=\"switch\"")))
        .andExpect(content().string(containsString("type=\"file\"")))
        .andExpect(content().string(containsString("class=\"cf-turnstile\"")));
  }

  /// An unknown link is a 404; turning the link off kills it, and turning it on again gives a new link.
  @Test
  void aDeadLinkIs404() throws Exception {
    mvc.perform(get("/public/f/{token}", UUID.randomUUID())).andExpect(status().isNotFound());

    setAgentAuth(tenant);
    formService.setPublic(form.id(), false);
    var reopened = formService.setPublic(form.id(), true);
    AuthUtils.dropAuth();

    assertNotEquals(form.publicToken(), reopened.publicToken());
    mvc.perform(get("/public/f/{token}", form.publicToken()))
        .andExpect(status().isNotFound())
        .andExpect(content().string(not(containsString("Test Org"))));
    mvc.perform(get("/public/f/{token}", reopened.publicToken())).andExpect(status().isOk());
  }

  /// A link whose token is not a UUID, such as one cut short, gets the same HTML 404 page.
  @Test
  void aMalformedLinkIs404() throws Exception {
    mvc.perform(get("/public/f/{token}", "1234-abc"))
        .andExpect(status().isNotFound())
        .andExpect(content().string(containsString("This form isn't available.")));
  }

  /// An integer-only number is stored whole and any other as a double; NaN is no number, so a 400 and no run.
  @Test
  void numbersParseByField() throws Exception {
    mvc.perform(mkSubmit(form.publicToken()).param("customer", "Ada").param("amount", "NaN"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("Answer amount is not a number")));
    assertEquals(List.of(), findRuns());

    mvc.perform(mkSubmit(form.publicToken()).param("customer", "Ada").param("amount", "12").param("count", "3"))
        .andExpect(status().isOk());
    var data = findRuns().getFirst().input().data();
    assertEquals(12.0, data.get("amount"));
    assertEquals(3L, data.get("count"));
  }

  /// A submit starts a run of the form's agent under its org, flagged as from the public link: typed answers, the
  /// notes, and the file as an input file. The thanks page links back to the form for another response.
  @Test
  void aSubmitStartsARun() throws Exception {
    var receipt = new MockMultipartFile("receipts", "scan.pdf", "application/pdf", new byte[] { 1, 2, 3 });
    var formLink = "href=\"/public/f/%s\"".formatted(form.publicToken());

    mvc.perform(mkSubmit(form.publicToken()).file(receipt)
        .param("customer", "Ada").param("amount", "12.5").param("urgent", "on")
        .param("topics", "billing", "refund").param(HumanInputService.EXTRA_NOTES, "Call me"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("Thanks, your response was sent.")))
        .andExpect(content().string(containsString(formLink)));

    var run = findRuns().getFirst();
    assertEquals(new Origin.FormOrigin(form.id(), true), run.origin());
    var data = new Document(Map.of("customer", "Ada", "amount", 12.5, "urgent", true,
        "topics", List.of("billing", "refund"), "receipts", List.of("scan.pdf"),
        HumanInputService.EXTRA_NOTES, "Call me"));
    assertEquals(data, run.input().data());
    assertEquals(List.of("scan.pdf"), run.input().files().stream().map(Types.Attachment::label).toList());
  }

  /// A failed bot check re-renders the form as a 400 and starts no run.
  @Test
  void aFailedCheckStartsNoRun() throws Exception {
    when(turnstileService.verify(anyString()))
        .thenReturn(new VerifyResult(false, List.of("invalid-input-response")));

    mvc.perform(mkSubmit(form.publicToken()).param("customer", "Ada"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("Please complete the check.")));
    assertEquals(List.of(), findRuns());
  }

  /// A bad answer re-renders the form as a 400 with the message and the entered values.
  @Test
  void aBadAnswerReRendersTheForm() throws Exception {
    mvc.perform(mkSubmit(form.publicToken()).param("amount", "12.5"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("Missing required answers: [customer]")))
        .andExpect(content().string(containsString("value=\"12.5\"")));
    assertEquals(List.of(), findRuns());
  }

  /// More than 10 files is a 400 and starts no run.
  @Test
  void tooManyFilesStartsNoRun() throws Exception {
    var submit = mkSubmit(form.publicToken()).param("customer", "Ada");
    for (var i = 0; i < 11; i++)
      submit.file(new MockMultipartFile("receipts", "scan%d.pdf".formatted(i), "application/pdf", new byte[] { 1 }));

    mvc.perform(submit)
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("Send at most 10 files")));
    assertEquals(List.of(), findRuns());
  }
}
