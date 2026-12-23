package pumpup.core.agent.sandbox;

import module java.base;

import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodList;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.ContainerResource;
import io.fabric8.kubernetes.client.dsl.ExecWatch;
import io.fabric8.kubernetes.client.dsl.MixedOperation;
import io.fabric8.kubernetes.client.dsl.NonNamespaceOperation;
import io.fabric8.kubernetes.client.dsl.PodResource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springaicommunity.agent.common.exec.ExecResult.Status;
import org.springaicommunity.agent.common.exec.ExecSpec;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import tools.jackson.databind.ObjectMapper;

import pumpup.core.agent.sandbox.K8sRunExecBackend.SandboxExecReq;
import pumpup.common.auth.Plan;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.SystemPrincipal;
import pumpup.infra.auth.sandbox.SandboxGrants;
import pumpup.infra.config.properties.K8sSandboxProps;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/// Unit tests for [K8sRunExecBackend]: stdin JSON contract, stream capture cap, exit-code mapping,
/// limit reporting, permit release, and RPC token revocation.
class K8sRunExecBackendTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final String RPC_URL = "http://127.0.0.1:8082/sandbox";

  ObjectMapper json;
  KubernetesClient k8s;
  ContainerResource container;
  ExecWatch watch;
  ByteArrayOutputStream stdinCapture;
  AtomicReference<OutputStream> outStream;
  AtomicReference<OutputStream> errStream;
  Semaphore permits;
  AnalyticsService analytics;
  SimpleMeterRegistry meters;
  SandboxGrants grants;
  Path root;
  Path scratch;
  K8sRunExecBackend backend;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    json = new ObjectMapper();
    k8s = mock(KubernetesClient.class);
    MixedOperation<Pod, PodList, PodResource> pods = mock(MixedOperation.class);
    NonNamespaceOperation<Pod, PodList, PodResource> inNs = mock(NonNamespaceOperation.class);
    PodResource pod = mock(PodResource.class);
    container = mock(ContainerResource.class);
    watch = mock(ExecWatch.class);
    stdinCapture = spy(new ByteArrayOutputStream());
    outStream = new AtomicReference<>();
    errStream = new AtomicReference<>();

    when(k8s.pods()).thenReturn(pods);
    when(pods.inNamespace("tenant-a")).thenReturn(inNs);
    when(inNs.withName("app-0")).thenReturn(pod);
    when(pod.inContainer("sandbox")).thenReturn(container);
    when(container.redirectingInput()).thenReturn(container);
    when(container.writingOutput(any())).thenAnswer(inv -> {
      outStream.set(inv.getArgument(0));
      return container;
    });
    when(container.writingError(any())).thenAnswer(inv -> {
      errStream.set(inv.getArgument(0));
      return container;
    });
    when(watch.getInput()).thenReturn(stdinCapture);

    permits = new Semaphore(1);
    analytics = mock(AnalyticsService.class);
    meters = new SimpleMeterRegistry();
    grants = spy(new SandboxGrants());
    root = Path.of("/var/app/work/workspaces/run-1");
    scratch = Path.of("/var/app/cache/sandbox-tmp/run-1");
    var k8sProps = new K8sSandboxProps("tenant-a", "app-0", "sandbox");
    backend = new K8sRunExecBackend(k8s, json, permits, k8sProps, analytics, meters, new ObjectId(), new ObjectId(),
        new ObjectId(), new SystemPrincipal(new ObjectId(), "org_test", Plan.CLOUD), root, scratch,
        Map.of("STRIPE_KEY", "sk_test_123"), grants, RPC_URL);
  }

  /// Writes the typed stdin JSON (with `roDirs` and RPC creds), reads exit 0, and revokes the token afterwards.
  @Test
  void sendsStdinJsonWithRoDirsAndRevokesRpcToken() {
    when(container.exec(K8sRunExecBackend.WRAPPER)).thenAnswer(_ -> {
      outStream.get().write("ok\n".getBytes(StandardCharsets.UTF_8));
      return watch;
    });
    when(watch.exitCode()).thenReturn(CompletableFuture.completedFuture(0));

    var spec = new ExecSpec("echo hi", 15_000, Map.of("SPEC_VAR", "1"));
    var result = assertTimeoutPreemptively(TIMEOUT, () -> backend.run(spec));

    assertEquals(Status.COMPLETED, result.status());
    assertEquals(0, result.exitCode());
    assertEquals("ok\n", result.stdout());
    assertEquals("", result.stderr());
    assertEquals(1, permits.availablePermits());

    assertTrue(stdinCapture.toString(StandardCharsets.UTF_8).endsWith("\n"));
    var req = json.readValue(stdinCapture.toByteArray(), SandboxExecReq.class);
    assertEquals("echo hi", req.command());
    assertEquals(root.toString(), req.cwd());
    assertEquals(scratch.toString(), req.scratch());
    assertEquals(RunWorkspaceService.READ_ONLY_DIRS, req.roDirs());
    assertEquals("1", req.env().get("SPEC_VAR"));
    assertEquals("sk_test_123", req.env().get("STRIPE_KEY"));
    assertEquals(RPC_URL, req.env().get("JRPC_URL"));
    var token = req.env().get("JRPC_TOKEN");
    assertNotNull(token);
    verify(grants).revoke(token);
    assertThrows(BadOpaqueTokenException.class, () -> grants.introspect(token));
  }

  /// Stdout and stderr are captured separately and each capped at `MAX_CAPTURE` bytes.
  @Test
  void capturesStdoutStderrAndCapsAtMaxCapture() {
    var big = "a".repeat(RunExecBackend.MAX_CAPTURE + 512);
    when(container.exec(K8sRunExecBackend.WRAPPER)).thenAnswer(_ -> {
      outStream.get().write(big.getBytes(StandardCharsets.UTF_8));
      errStream.get().write("oops\n".getBytes(StandardCharsets.UTF_8));
      return watch;
    });
    when(watch.exitCode()).thenReturn(CompletableFuture.completedFuture(3));

    var result = assertTimeoutPreemptively(TIMEOUT, () -> backend.run(ExecSpec.of("fail")));

    assertEquals(Status.COMPLETED, result.status());
    assertEquals(3, result.exitCode());
    assertEquals(RunExecBackend.MAX_CAPTURE, result.stdout().length());
    assertEquals("oops\n", result.stderr());
  }

  /// A command's own exit 124 (e.g. GNU `timeout`) is a plain completed exit, not a sandbox timeout.
  @Test
  void mapsExit124ToCompletedWithoutLimitEvent() {
    when(container.exec(K8sRunExecBackend.WRAPPER)).thenReturn(watch);
    when(watch.exitCode()).thenReturn(CompletableFuture.completedFuture(124));

    var result = assertTimeoutPreemptively(TIMEOUT, () -> backend.run(ExecSpec.of("timeout 1 sleep 5")));

    assertEquals(Status.COMPLETED, result.status());
    assertEquals(124, result.exitCode());
    verify(analytics, never()).capture(any(), anyMap());
  }

  /// Exit code 137 (OOM kill) stays `COMPLETED` with exit 137 and emits the `limits:sandbox_call_limited` event.
  @Test
  @SuppressWarnings("unchecked")
  void mapsExit137ToCompletedAndEmitsLimitEvent() {
    when(container.exec(K8sRunExecBackend.WRAPPER)).thenReturn(watch);
    when(watch.exitCode()).thenReturn(CompletableFuture.completedFuture(137));

    var result = assertTimeoutPreemptively(TIMEOUT, () -> backend.run(ExecSpec.of("oom")));

    assertEquals(Status.COMPLETED, result.status());
    assertEquals(137, result.exitCode());
    var propsCaptor = ArgumentCaptor.forClass(Map.class);
    verify(analytics).capture(eq("limits:sandbox_call_limited"), propsCaptor.capture());
    assertEquals(137, propsCaptor.getValue().get("exit"));
  }

  /// The JVM owns the timeout: it waits the spec's timeout with stdin held open, then closes the watch (which kills
  /// the command), keeps the partial output, reports `TIMED_OUT` with the limit event, and releases the permit.
  @Test
  @SuppressWarnings("unchecked")
  void timesOutOnSpecTimeoutAndClosesWatch() throws Exception {
    CompletableFuture<Integer> stuck = mock(CompletableFuture.class);
    when(stuck.get(anyLong(), any())).thenThrow(new TimeoutException("timed out"));
    when(container.exec(K8sRunExecBackend.WRAPPER)).thenAnswer(_ -> {
      outStream.get().write("partial\n".getBytes(StandardCharsets.UTF_8));
      return watch;
    });
    when(watch.exitCode()).thenReturn(stuck);

    var spec = new ExecSpec("hang", 15_000, Map.of());
    var result = assertTimeoutPreemptively(TIMEOUT, () -> backend.run(spec));

    assertEquals(Status.TIMED_OUT, result.status());
    assertEquals("partial\n", result.stdout());
    assertEquals(1, permits.availablePermits());
    verify(stuck).get(15_000, TimeUnit.MILLISECONDS);
    verify(stdinCapture, never()).close();
    verify(watch).close();
    verify(analytics).capture(eq("limits:sandbox_call_limited"), anyMap());
    assertEquals(1.0, meters.counter("pumpup.sandbox.exec", "status", "TIMED_OUT", "exit", "-1").count());
  }

  /// A Kubernetes client failure returns `LAUNCH_FAILED`, releases the permit, and revokes the RPC token.
  @Test
  void mapsKubernetesClientExceptionToLaunchFailedAndRevokesToken() {
    when(container.exec(K8sRunExecBackend.WRAPPER)).thenThrow(new KubernetesClientException("apiserver unreachable"));

    var result = assertTimeoutPreemptively(TIMEOUT, () -> backend.run(ExecSpec.of("echo hi")));

    assertEquals(Status.LAUNCH_FAILED, result.status());
    assertTrue(result.stderr().contains("apiserver unreachable"));
    assertEquals(1, permits.availablePermits());
    verify(grants).revoke(any());
  }

  /// `start()` — background shells — is unsupported: only sync `Bash` calls are registered.
  @Test
  void backgroundShellsAreUnsupported() {
    assertThrows(UnsupportedOperationException.class, () -> backend.start(ExecSpec.of("sleep 1")));
  }
}
