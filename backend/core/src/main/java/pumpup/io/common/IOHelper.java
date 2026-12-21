package pumpup.io.common;

import module java.base;
import java.beans.PropertyDescriptor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import org.bson.types.ObjectId;
import org.ocpsoft.prettytime.PrettyTime;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import pumpup.common.Utils.CloseableReentrantLock;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.config.properties.PUConfigProps;

/// Grab-bag of IO-layer helpers — date/timezone display formatting, per-id locking, bean copying, and the
/// static bridge that publishes `props`/`objectMapper` for callers outside DI.
@Slf4j
@Component
public class IOHelper {

  public static final AtomicInteger counter = new AtomicInteger(0);
  public static final String PUMPUP_LOGO_URL = "https://app.pumpup.com/logo.png";
  /// The Spring-managed config, published here for non-DI static callers.
  @SuppressWarnings("NullAway.Init") // set once at boot by the constructor (Spring static bridge)
  public static PUConfigProps props;

  /// The Spring-managed mapper, published here for non-DI static callers.
  @SuppressWarnings("NullAway.Init") // set once at boot by the constructor (Spring static bridge)
  public static ObjectMapper objectMapper;

  public static DateTimeFormatter dateFormatter = DateTimeFormatter
      .ofPattern("dd MMM yyyy", Locale.ENGLISH)
      .withZone(ZoneId.systemDefault());

  /// Publishes the boot-time config/mapper onto the static fields once the container builds this bean.
  IOHelper(PUConfigProps props, ObjectMapper objectMapper) {
    IOHelper.props = props;
    IOHelper.objectMapper = objectMapper;
  }

  /// Null-safe `toString()` — renders `null` as the literal string `"null"`.
  public static String toS(@Nullable Object x) {
    return x == null ? "null" : x.toString();
  }

  /// Human-relative time string for `date` (e.g. "3 hours ago") via [PrettyTime].
  public static String toPrettyTime(Instant date) {
    return new PrettyTime().format(date);
  }

  /// `date` formatted as `dd MMM yyyy` in the server's default zone.
  public static String toDateString(Instant date) {
    return dateFormatter.format(date);
  }

  /// `date` formatted for the current principal's locale and timezone (medium date, short time).
  public static String toLocaleDateTimeString(Instant date) {

    var userT = AuthUtils.getPrincipal();

    var formatter = DateTimeFormatter
        .ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(userT.locale())
        .withZone(userT.timezone());

    return formatter.format(date);
  }

  // IO locking
  /// Per-id lock cache backing [#withLock] — bounded and time-evicted, so a leaked id is only a memory cost.
  private static final LoadingCache<String, CloseableReentrantLock> uiLocks = Caffeine.newBuilder()
      .expireAfterAccess(1, TimeUnit.HOURS) // Evict locks inactive for 1 hour`
      .maximumSize(10_000) // Limit max number of locks stored
      .build(_ -> new CloseableReentrantLock()); // Create lock on demand

  public static void withLock(ObjectId id, Runnable action) {
    withLock(id.toHexString(), action);
  }

  /// Runs `action` holding the per-`id` lock; independent ids never contend.
  public static void withLock(String id, Runnable action) {
    try (var _ = uiLocks.get(id).lockAsResource()) {
      action.run();
    }
  }

  /// Copy every non-null property from `source` onto `target`, skipping `ignoredProperties`.
  /// Target must be a mutable JavaBean entity, not a record — records expose no setters for `BeanUtils` to use.
  public static void copyNonNullProperties(Object source, Object target, String... ignoredProperties) {
    var ignoredSet = new HashSet<>(Arrays.asList(ignoredProperties));

    BeanWrapper src = new BeanWrapperImpl(source);
    Arrays.stream(src.getPropertyDescriptors())
        .map(PropertyDescriptor::getName)
        .filter(name -> src.getPropertyValue(name) == null)
        .forEach(ignoredSet::add);

    BeanUtils.copyProperties(source, target, ignoredSet.toArray(String[]::new));
  }

}
