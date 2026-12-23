package pumpup.core.agent.sandbox;

import module java.base;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.AnnotatedElementContext;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.TempDirFactory;
import org.springaicommunity.agent.common.exec.ExecResult.Status;
import org.springaicommunity.agent.common.exec.ExecSpec;
import org.springframework.ai.google.genai.common.GoogleGenAiThinkingLevel;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.util.unit.DataSize;

import pumpup.common.auth.Plan;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.SystemPrincipal;
import pumpup.infra.auth.sandbox.SandboxGrants;
import pumpup.infra.config.properties.AgentProps;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static pumpup.core.agent.sandbox.RunWorkspaceService.INPUT_DIR;
import static pumpup.core.agent.sandbox.RunWorkspaceService.OUTPUT_DIR;
import static pumpup.core.agent.sandbox.RunWorkspaceService.WORKING_DIR;
import static pumpup.core.agent.sandbox.RunWorkspaceService.EXTRACTED_DIR;
import static pumpup.core.agent.sandbox.RunWorkspaceService.AGENT_DIR;

/// The backend against the local sandbox image (`mise run
/// //:build-local-sandbox`; CI builds it per run). Needs a live Docker daemon and the image present — `create` never
/// pulls on its own.
class DockerRunExecBackendTest {

  static final String IMAGE = "pumpup-sandbox:local";
  static final String RPC_URL = "http://host.docker.internal:1/sandbox";

  @TempDir(factory = TargetDirFactory.class)
  Path tmp;
  Path root;
  Path scratch;
  ObjectId runId;
  DockerClient docker;
  AgentProps.Sandbox props;
  SandboxGrants grants;
  DockerRunExecBackend backend;

  /// A workspace-shaped temp root and a scratch dir (real paths — the daemon resolves the bind sources itself), on
  /// the same client wiring as `AIConfig.dockerClient`.
  @BeforeEach
  void setUp() throws IOException {
    root = Files.createDirectories(tmp.toRealPath().resolve("ws"));
    scratch = Files.createDirectories(tmp.toRealPath().resolve("scratch"));
    for (var dir : List.of(INPUT_DIR, WORKING_DIR, OUTPUT_DIR, AGENT_DIR, EXTRACTED_DIR))
      Files.createDirectories(root.resolve(dir));
    runId = new ObjectId();
    grants = spy(new SandboxGrants());
    var config = DefaultDockerClientConfig.createDefaultConfigBuilder().build();
    var http = new ApacheDockerHttpClient.Builder()
        .dockerHost(config.getDockerHost())
        .sslConfig(config.getSSLConfig())
        .build();
    docker = DockerClientImpl.getInstance(config, http);
    props = new AgentProps.Sandbox("docker", IMAGE, DataSize.ofMegabytes(512), 1.0, 256, "runc", 1,
        root.toString(), scratch.toString(),
        DataSize.ofMegabytes(512), DataSize.ofGigabytes(1), 50_000, 500_000, "host.docker.internal", 0);
    // one permit: any test running two calls back to back proves the slot is released whatever the outcome
    backend = new DockerRunExecBackend(docker, new Semaphore(1), props, mock(AnalyticsService.class),
        new SimpleMeterRegistry(), runId, new ObjectId(), new ObjectId(),
        new SystemPrincipal(new ObjectId(), "org_test", Plan.CLOUD), root, scratch,
        Map.of("STRIPE_KEY", "sk_test_12345678"), Set.of(), grants, RPC_URL);
  }

  /// Makes the test's temp dir under `target/`, off the system `/tmp`.
  static class TargetDirFactory implements TempDirFactory {
    @Override
    public Path createTempDirectory(AnnotatedElementContext element, ExtensionContext extension) throws IOException {
      // the container's /tmp is the scratch bind: a root under /tmp gets its mount point made inside scratch,
      // root-owned on Linux, and the cleanup cannot delete it
      var base = Files.createDirectories(Path.of("target", "sandbox-test"));
      return Files.createTempDirectory(base, "junit-");
    }
  }

  /// A secret is an env var of the call's container, readable by name.
  @Test
  void aSecretIsAnEnvVarInTheCommand() {
    var result = backend.run(ExecSpec.of("echo $STRIPE_KEY"));

    assertEquals(0, result.exitCode(), result.stderr());
    assertEquals("sk_test_12345678\n", result.stdout());
  }

  /// The call gets the sandbox RPC URL and a token that is live while it runs and revoked after.
  @Test
  void theCallGetsALiveRpcTokenRevokedAfter() {
    var result = backend.run(ExecSpec.of("echo $JRPC_URL; echo $JRPC_TOKEN"));

    assertEquals(0, result.exitCode(), result.stderr());
    var lines = result.stdout().lines().toList();
    assertEquals(RPC_URL, lines.getFirst());
    var token = lines.get(1);
    verify(grants).revoke(token);
    assertThrows(BadOpaqueTokenException.class, () -> grants.introspect(token));
  }

  /// The image's Slack CLI runs (pumpupai/monorepo#250).
  @Test
  void theSlackCliRuns() {
    var result = backend.run(ExecSpec.of("slackcli --version"));

    assertEquals(0, result.exitCode(), result.stderr());
  }

  /// A completed command's stdout and exit code come back together.
  @Test
  void aCommandCompletesWithItsStdout() {
    var result = backend.run(ExecSpec.of("echo hi; pwd"));

    assertEquals(Status.COMPLETED, result.status());
    assertEquals(0, result.exitCode());
    assertEquals("hi\n%s\n".formatted(root), result.stdout());
    assertEquals("", result.stderr());
  }

  /// A non-zero exit code and stderr are captured separately from stdout.
  @Test
  void exitCodeAndStderrComeBackSeparately() {
    var result = backend.run(ExecSpec.of("echo oops >&2; exit 3"));

    assertEquals(Status.COMPLETED, result.status());
    assertEquals(3, result.exitCode());
    assertEquals("", result.stdout());
    assertEquals("oops\n", result.stderr());
  }

  /// The daemon's log comes back in 1 KB frames; a multibyte character split across two must survive.
  @Test
  void multibyteOutputSpanningFramesDecodesIntact() {
    var result = backend.run(ExecSpec.of("printf 'é%.0s' $(seq 3000)"));

    assertEquals(Status.COMPLETED, result.status());
    assertEquals("é".repeat(3000), result.stdout());
  }

  /// A file written in the workspace is visible on the host afterwards, owned by the workspace's owning uid.
  @Test
  void aFileWrittenInTheWorkspaceAppearsOnTheHostOwnedByTheWorkspaceOwner() throws IOException {
    var result = backend.run(ExecSpec.of("echo data > x.txt"));

    assertEquals(0, result.exitCode(), result.stderr());
    var file = root.resolve("x.txt");
    assertEquals("data\n", Files.readString(file));
    assertEquals(Files.getAttribute(root, "unix:uid"), Files.getAttribute(file, "unix:uid"));
  }

  /// The re-bound input dirs (`output/` etc.) are read-only inside the sandbox, kernel-enforced.
  @Test
  void theInputDirsAreReadOnlyInTheSandbox() {
    var result = backend.run(ExecSpec.of("echo x > output/y.txt"));

    assertNotEquals(0, result.exitCode());
    assertTrue(result.stderr().contains("Read-only file system"), result.stderr());
    assertFalse(Files.exists(root.resolve("output/y.txt")));
  }

  /// `/tmp` is the run's own dir on the host: what one call leaves there the next call finds (uv's cache).
  @Test
  void tmpPersistsAcrossCallsWithinARun() throws IOException {
    backend.run(ExecSpec.of("echo kept > /tmp/x"));

    var result = backend.run(ExecSpec.of("cat /tmp/x"));

    assertEquals("kept\n", result.stdout());
    assertEquals("kept\n", Files.readString(scratch.resolve("x")));
  }

  /// `/tmp` is executable: uv installs tools and script environments there (HOME, cache).
  @Test
  void aProgramInstalledUnderTmpRuns() {
    var result = backend.run(ExecSpec.of("printf '#!/bin/sh\necho ran\n' > /tmp/x && chmod +x /tmp/x && /tmp/x"));

    assertEquals(0, result.exitCode());
    assertEquals("ran\n", result.stdout());
  }

  /// A command past its timeout returns partial stdout, `TIMED_OUT`, and the container is force-removed.
  @Test
  void aTimeoutRemovesTheContainer() {
    var result = backend.run(new ExecSpec("echo started; sleep 30", 1_000, Map.of()));

    assertEquals(Status.TIMED_OUT, result.status());
    assertEquals("started\n", result.stdout());
    var listed = docker.listContainersCmd().withShowAll(true).withNameFilter(List.of("pu-sandbox-" + runId)).exec();
    assertEquals(List.of(), listed, "the container is gone");
  }

  /// The pinned Python toolbox (msgspec, pandas, polars, duckdb, numpy, openpyxl, pypdf, docx, yaml, requests, PIL,
  /// bs4) is importable in the image, by `python3` and by `uv run`.
  @Test
  void thePythonToolboxIsPresent() {
    var imports = "msgspec, pandas, polars, duckdb, numpy, openpyxl, pypdf, docx, yaml, requests, PIL, bs4";
    var python = backend.run(ExecSpec.of("python3 -c 'import %s'".formatted(imports)));
    var uv = backend.run(ExecSpec.of("echo 'import %s' | uv run -".formatted(imports)));

    assertEquals(0, python.exitCode(), python.stderr());
    assertEquals(0, uv.exitCode(), uv.stderr());
  }

  /// `start()` — background shells — is unsupported: only sync `Bash` calls are registered.
  @Test
  void backgroundShellsAreUnsupported() {
    assertThrows(UnsupportedOperationException.class, () -> backend.start(ExecSpec.of("sleep 1")));
  }
}
