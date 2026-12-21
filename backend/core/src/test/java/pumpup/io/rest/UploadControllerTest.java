package pumpup.io.rest;

import module java.base;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import pumpup.BaseIntegrationTest;
import pumpup.core.agent.RunAgentServiceTest;
import pumpup.common.auth.Role;
import pumpup.domain.auth.User;
import pumpup.domain.project.ProjectService;
import pumpup.domain.data.Upload.Owner;
import pumpup.domain.data.UploadClaimService;
import pumpup.domain.project.Project;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/// HTTP wiring for `/rest/uploads` against the in-memory object store: multipart in → token out, the
/// camelCase signed-URL refresh for a member of the file's project, the 403s, and the structured 404.
@AutoConfigureMockMvc
class UploadControllerTest extends BaseIntegrationTest {

  @Autowired
  MockMvc mvc;
  @Autowired
  ProjectService projectService;
  @Autowired
  UploadClaimService uploadClaimService;

  private static final byte[] PNG = RunAgentServiceTest.mkPng();

  private User owner;
  private User outsider;
  private Project project;

  /// One project made by `owner`; `outsider` is in the same org but not a member.
  @BeforeEach
  void setUp() {
    var tenant = mkTenant("org_test", "Test Org");
    owner = mkUser(tenant, "owner");
    outsider = mkUser(tenant, "outsider");
    setUserAuth(owner, Role.MEMBER);
    project = projectService.createProject("Ops", Project.DEFAULT_ICON, "", new Document(), List.of());
  }

  /// MockMvc needs the principal itself, which the shared thread-auth helpers don't hand back.
  private RequestPostProcessor as(User user) {
    return authentication(mkUserAuth(user, Role.MEMBER));
  }

  /// Upload a minimal PNG as `owner`; returns its id.
  private String uploadPng() throws Exception {
    var png = new MockMultipartFile("file", "photo.png", "image/png", PNG);
    var created = mvc.perform(multipart("/rest/uploads").file(png).with(as(owner)))
        .andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString();
    return JsonPath.read(created, "$.id");
  }

  /// Attach upload `id` to the project's context files.
  private void attachToProject(String id) {
    setUserAuth(owner, Role.MEMBER);
    uploadClaimService.claim(new ObjectId(id), new Owner.Project(project.id()));
  }

  /// A member of the file's project gets the signed URL with camelCase meta.
  @Test
  void resolveReturnsSignedUrlWithCamelCaseMeta() throws Exception {
    var id = uploadPng();
    attachToProject(id);

    mvc.perform(get("/rest/uploads/{id}", id).with(as(owner)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.url").value(org.hamcrest.Matchers.startsWith("https://")))
        .andExpect(jsonPath("$.contentType").value("image/png"))
        .andExpect(jsonPath("$.size").value(PNG.length));
  }

  /// A user in the same org who is not a member of the file's project is refused.
  @Test
  void resolveByNonMemberIs403() throws Exception {
    var id = uploadPng();
    attachToProject(id);

    mvc.perform(get("/rest/uploads/{id}", id).with(as(outsider)))
        .andExpect(status().isForbidden());
  }

  /// A file not attached to anything yet is refused, even to its uploader.
  @Test
  void resolveUnattachedIs403() throws Exception {
    var id = uploadPng();

    mvc.perform(get("/rest/uploads/{id}", id).with(as(owner)))
        .andExpect(status().isForbidden());
  }

  /// An unknown upload id 404s with the shared structured envelope, not a catch-all 500.
  @Test
  void resolveUnknownIdIs404() throws Exception {
    // the SPA chain (pumpup.io.rest) must get the same structured 404, not a catch-all 500
    mvc.perform(get("/rest/uploads/{id}", new ObjectId().toHexString()).with(as(owner)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("not_found"));
  }
}
