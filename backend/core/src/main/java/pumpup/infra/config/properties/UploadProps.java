package pumpup.infra.config.properties;

import module java.base;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/// Upload limits + lifecycle tuning (`app.upload`). Auto-bound via the `pumpup.infra.config` scan.
///
/// @param maxSize Largest accepted file; rejected above this.
/// @param readUrlTtl Least time a returned signed read URL lasts; a link is signed for twice this and cached for this.
/// @param orphanTtl Grace after upload before an unattached file is swept (`expiresAt = now + orphanTtl`).
@Validated
@ConfigurationProperties(prefix = "app.upload")
public record UploadProps(
    @NotNull DataSize maxSize,
    @NotNull Duration readUrlTtl,
    @NotNull Duration orphanTtl) {
}
