package pumpup.oss.auth;

import module java.base;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import lombok.SneakyThrows;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import pumpup.infra.config.properties.PUConfigProps;
import pumpup.oss.config.OssProps;
import pumpup.oss.config.OssUsersProps.UserEntry;

/// Issues and verifies self-signed HS256 session JWTs using a persistent key in `app.core.data-path`.
@Component
public class OssJwtService {

  static final String ISSUER = "pumpup-oss";
  static final String KEY_FILE = "jwt.key";

  private final Duration tokenTtl;
  private final Clock clock;
  private final JwtEncoder jwtEncoder;
  private final JwtDecoder jwtDecoder;

  public OssJwtService(OssProps ossProps, PUConfigProps configProps, Clock clock) {
    this.tokenTtl = ossProps.auth().tokenTtl();
    this.clock = clock;

    var keyPath = Path.of(configProps.dataPath()).resolve(KEY_FILE);
    var secretKey = loadOrCreateKey(keyPath);
    this.jwtEncoder = new NimbusJwtEncoder(new ImmutableSecret<>(secretKey));
    var decoder = NimbusJwtDecoder.withSecretKey(secretKey).macAlgorithm(MacAlgorithm.HS256).build();
    var timestampValidator = new JwtTimestampValidator();
    timestampValidator.setClock(clock);
    decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestampValidator, new JwtIssuerValidator(ISSUER)));
    this.jwtDecoder = decoder;
  }

  /// Mints a signed HS256 session JWT for an authenticated [UserEntry].
  public String issueToken(UserEntry user) {
    var now = clock.instant();
    var header = JwsHeader.with(MacAlgorithm.HS256).build();
    var claims = JwtClaimsSet.builder()
        .issuer(ISSUER)
        .issuedAt(now)
        .expiresAt(now.plus(tokenTtl))
        .subject(user.normalizedEmail())
        .claim("email", user.normalizedEmail())
        .claim("name", user.displayName())
        .claim("role", user.role().name())
        .build();
    return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
  }

  /// Returns the HS256 [JwtDecoder] wired into `AuthConfig`'s SPA filter chain.
  public JwtDecoder jwtDecoder() {
    return jwtDecoder;
  }

  /// Reads the persisted 256-bit HMAC key or generates and saves a new `0600` key on first boot.
  @SneakyThrows
  private static SecretKey loadOrCreateKey(Path keyPath) {
    if (Files.exists(keyPath)) {
      var bytes = Files.readAllBytes(keyPath);
      if (bytes.length != 32)
        throw new IllegalStateException("JWT key file must be 32 bytes, found %d: %s".formatted(bytes.length, keyPath));
      return new SecretKeySpec(bytes, "HmacSHA256");
    }

    var keyGen = KeyGenerator.getInstance("HmacSHA256");
    keyGen.init(256);
    var key = keyGen.generateKey();
    var parent = Objects.requireNonNull(keyPath.toAbsolutePath().getParent(), "JWT key path has no parent");
    Files.createDirectories(parent);
    // Owner-only from creation, then an atomic move so a crash never leaves a short key file
    var tmp = Files.createTempFile(parent, "jwt", ".key",
        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
    Files.write(tmp, key.getEncoded());
    Files.move(tmp, keyPath, StandardCopyOption.ATOMIC_MOVE);
    return key;
  }
}
