package pumpup.infra.config.thirdparty;

import org.springframework.boot.context.properties.ConfigurationProperties;

/// Knock notification platform keys — assumed present (blank is a deploy error, off only in test mode).
@ConfigurationProperties(prefix = "app.third-party.knock")
public record KnockProps(
    String secretKey,
    String signingKey) {
}
