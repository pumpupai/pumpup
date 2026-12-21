package pumpup.infra.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.google.api.gax.core.CredentialsProvider;
import com.google.auth.Credentials;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.spring.core.GcpEnvironment;
import com.google.cloud.spring.core.GcpEnvironmentProvider;
import com.google.cloud.spring.core.GcpProjectIdProvider;
import com.google.cloud.storage.Bucket;
import com.google.cloud.storage.Storage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;

/// GCP project identity and default credentials, resolved once at boot into [GCPInfo] and shared by every
/// GCS/Vertex bean downstream.
@Slf4j
@RequiredArgsConstructor
@Configuration(proxyBeanMethods = false)
public class GCPConfig {

  /// Supplies static dummy GoogleCredentials during offline AOT training so ADC and key files are skipped.
  @Bean
  @Profile("aot")
  CredentialsProvider aotCredentialsProvider() {
    var creds = GoogleCredentials.create(new AccessToken("aot-training", null));
    return () -> creds;
  }

  /// Resolves project id, credentials and environment once at boot, instead of every downstream bean
  /// re-querying the ADC chain.
  @Bean
  public GCPInfo gcpInfo(GcpProjectIdProvider gcpProjectIdProvider, CredentialsProvider credentialsProvider,
      GcpEnvironmentProvider gcpEnvironmentProvider) throws Exception {

    var projectId = gcpProjectIdProvider.getProjectId();
    var credentials = credentialsProvider.getCredentials();

    GcpEnvironment env = gcpEnvironmentProvider.getCurrentEnvironment();
    log.info("GCP using project {} on {} environment with {}", projectId, env, credentials.getClass().getSimpleName());
    return new GCPInfo(projectId, "us-central1", env, credentials);
  }

  /// Resolved GCP context for this boot: project, credentials, current environment (local ADC vs GCP), and
  /// `location` — always `us-central1`, the app's one operating region, not discovered from the environment.
  public record GCPInfo(String projectId,
      String location,
      GcpEnvironment environment,
      Credentials credentials) {

    /// Same value as the record's synthesized `credentials()` accessor; currently unused.
    public Credentials getCredentials() {
      return credentials;
    }

  }

  // GCS integrations
  /// Files bucket name — per-tenant `app.upload.gcs-bucket` on K8s, falling back to `{projectId}-files` locally.
  @Bean
  @Lazy
  public String defaultBucketName(@Value("${app.upload.gcs-bucket:}") String configuredBucket, GCPInfo gcpInfo) {
    return configuredBucket.isBlank() ? "%s-files".formatted(gcpInfo.projectId()) : configuredBucket;
  }

  //  @Bean
  //  public Bucket mediaBucket(Storage storage, EnvService envService) {
  //    var bucketName = "pumpup-media-%s".formatted(envService.getEnvName());
  //    return storage.get(bucketName);
  //  }

  // File watching via Spring Integration + GCS
  //  // NOTE - can stream this as well, rather than saving to a temp file
  //  @Bean
  //  @InboundChannelAdapter(channel = "new-file-channel", poller = @Poller(fixedDelay = "5000"))
  //  public MessageSource<File> synchronizerAdapter(Storage gcs) {
  //    GcsInboundFileSynchronizer synchronizer = new GcsInboundFileSynchronizer(gcs);
  //    synchronizer.setRemoteDirectory("your-gcs-bucket");
  //
  //    GcsInboundFileSynchronizingMessageSource synchAdapter =
  //      new GcsInboundFileSynchronizingMessageSource(synchronizer);
  //    synchAdapter.setLocalDirectory(new File("local-directory"));
  //
  //    return synchAdapter;
  //  }
  //
  //  @Bean
  //  @ServiceActivator(inputChannel = "writeFiles")
  //  public MessageHandler outboundChannelAdapter(Storage gcs) {
  //    GcsMessageHandler outboundChannelAdapter = new GcsMessageHandler(new GcsSessionFactory(gcs));
  //    outboundChannelAdapter.setRemoteDirectoryExpression(new ValueExpression<>("pumpup-outbound-bucket"));
  //
  //    return outboundChannelAdapter;
  //  }

}
