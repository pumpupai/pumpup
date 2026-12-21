package pumpup.infra.config;

import module java.base;

import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import com.pumpup.jrpc.spring.RpcConfigProperties;
import pumpup.infra.config.properties.AgentProps;

import static org.junit.jupiter.api.Assertions.*;

/// Unit tests for [SandboxConnector] URL formatting with configurable `rpcHost`.
class SandboxConnectorTest {

  @Test
  void urlUsesConfiguredRpcHost() {
    var sandbox = new AgentProps.Sandbox("k8s", "pumpup-sandbox:local", DataSize.ofMegabytes(512), 1.0, 256, "runc",
        1, "/var/app/work", "/var/app/cache/sandbox-tmp", DataSize.ofMegabytes(512), DataSize.ofGigabytes(1),
        50_000, 500_000, "127.0.0.1", 8082);
    var agentProps = new AgentProps("gemini", "LOW", 16384, 30, 200_000, 100_000, null, true, Duration.ofDays(3),
        sandbox);
    var rpcProps = new RpcConfigProperties(Map.of("sandbox", "/sandbox"), Duration.ofSeconds(15));

    var connector = new SandboxConnector(agentProps, rpcProps);

    assertEquals("http://127.0.0.1:%d/sandbox".formatted(connector.port()), connector.url());
  }
}
