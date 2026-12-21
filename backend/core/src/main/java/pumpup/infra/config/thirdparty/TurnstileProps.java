package pumpup.infra.config.thirdparty;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/// Cloudflare Turnstile config (`app.third-party.turnstile`), the bot check on public form submits.
/// When either key is blank, bot protection is disabled (the OSS default).
///
/// @param siteKey The widget's public key, rendered into the page (blank when disabled).
/// @param secretKey The key `siteverify` checks a widget token with (blank when disabled).
@ConfigurationProperties(prefix = "app.third-party.turnstile")
public record TurnstileProps(
    @Nullable String siteKey,
    @Nullable String secretKey) {
}
