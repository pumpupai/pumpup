package pumpup.external;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import pumpup.infra.config.properties.PUConfigProps;

/// Public skill repos from GitHub, unzipped at their default branch under `<data-path>/skills/<owner>/<repo>`.
@Slf4j
@Service
public class GitHubSkills {

  /// How long a downloaded repo is used before it is downloaded again.
  public static final Duration MAX_AGE = Duration.ofHours(6);

  private final RestClient api;
  private final Path root;
  private final Clock clock;

  public GitHubSkills(PUConfigProps config, RestClient.Builder restClient, Clock clock) {
    api = restClient.baseUrl("https://codeload.github.com").build();
    root = Path.of(config.dataPath(), "skills").toAbsolutePath().normalize();
    this.clock = clock;
  }

  /// The repo's local folder, downloaded first when missing or older than `maxAge`; an `IOException` when GitHub
  /// has no such public repo.
  public synchronized Path findRepo(String owner, String repo, Duration maxAge) throws IOException {
    var dir = root.resolve(owner).resolve(repo).normalize();
    // a `..` owner or repo from a pasted URL must not reach outside the skills folder
    if (!dir.startsWith(root) || dir.getNameCount() != root.getNameCount() + 2)
      throw new IOException("Not a GitHub repo: %s/%s".formatted(owner, repo));
    var cutoff = clock.instant().minus(maxAge);
    var fresh = Files.isDirectory(dir) && Files.getLastModifiedTime(dir).toInstant().isAfter(cutoff);
    if (!fresh)
      downloadRepo(owner, repo, dir);
    return dir;
  }

  /// Replaces `dir` with the repo's zip at HEAD.
  private void downloadRepo(String owner, String repo, Path dir) throws IOException {
    byte[] zip;
    try {
      zip = api.get().uri("/{owner}/{repo}/zip/HEAD", owner, repo).retrieve().body(byte[].class);
    } catch (RestClientException e) {
      throw new IOException("GitHub has no public repo %s/%s (%s)".formatted(owner, repo, e.getMessage()), e);
    }
    FileSystemUtils.deleteRecursively(dir);
    Files.createDirectories(dir);
    try {
      unzip(Objects.requireNonNull(zip), dir);
    } catch (IOException e) {
      // a half-unpacked folder would pass as fresh until the next download
      FileSystemUtils.deleteRecursively(dir);
      throw e;
    }
    log.info("Downloaded skills repo {}/{}", owner, repo);
  }

  /// Unpacks `zip` into `dir` without its `<repo>-<sha>/` top folder.
  private static void unzip(byte[] zip, Path dir) throws IOException {
    try (var in = new ZipInputStream(new ByteArrayInputStream(zip))) {
      for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
        var name = entry.getName().substring(entry.getName().indexOf('/') + 1);
        var target = dir.resolve(name).normalize();
        // a hostile entry name (`../`) must not escape the repo folder
        if (name.isEmpty() || entry.isDirectory() || !target.startsWith(dir))
          continue;
        Files.createDirectories(target.getParent());
        Files.copy(in, target);
      }
    }
  }
}
