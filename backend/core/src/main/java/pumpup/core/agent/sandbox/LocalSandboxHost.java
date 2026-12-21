package pumpup.core.agent.sandbox;

import module java.base;
import lombok.SneakyThrows;

import org.bson.types.ObjectId;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;

/// Docker Desktop and tests: plain dirs, no quotas (the bind sources carry no project quota there).
@Service
@ConditionalOnProperty(name = "app.agent.sandbox.host", havingValue = "local")
class LocalSandboxHost implements SandboxHost {

  @Override
  @SneakyThrows
  public void prepareRun(ObjectId runId, Path root, Path scratch) {
    Files.createDirectories(root);
    Files.createDirectories(scratch);
  }

  @Override
  @SneakyThrows
  public void removeRun(Path root, Path scratch) {
    FileSystemUtils.deleteRecursively(root);
    FileSystemUtils.deleteRecursively(scratch);
  }
}
