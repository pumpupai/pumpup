package pumpup.common.util;

import module java.base;
import lombok.SneakyThrows;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/// Minimal static helpers shared across backend modules and the Control Plane.
public final class CommonUtils {
  private CommonUtils() {
  }

  /// Lowercase hex SHA-256 digest of a UTF-8 string (used to hash per-tenant RPC bearer tokens).
  @SneakyThrows
  public static String sha256Hex(String value) {
    var digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    return HexFormat.of().formatHex(digest);
  }

  /// `value` typed as non-null without a check — for a non-null entity field that is null only until the first
  /// save (entity pattern). Scopes the NullAway opt-out to one argument, not the whole factory.
  @SuppressWarnings("NullAway")
  public static <T> @NonNull T toNonNull(@Nullable T value) {
    return value;
  }
}
