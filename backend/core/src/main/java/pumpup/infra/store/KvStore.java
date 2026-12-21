package pumpup.infra.store;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;
import org.springframework.stereotype.Service;

/// Thin key-value facade over named MVStore maps; commits on every write so data survives a crash.
@RequiredArgsConstructor
@Service
public class KvStore {

  /// Map used by the single-arg overloads when no map name is given.
  public static final String DEFAULT_MAP = "pumpup";

  private final MVStore store;

  /// Current value for `key` in the default map, or empty if absent.
  public Optional<String> get(String key) {
    return get(DEFAULT_MAP, key);
  }

  /// Current value for `key` in `mapName`, or empty if absent.
  public Optional<String> get(String mapName, String key) {
    return Optional.ofNullable(this.<String> openMap(mapName).get(key));
  }

  /// Current object value for `key` in `mapName` (stored natively via MVStore's `ObjectDataType`), or empty.
  public <V> Optional<V> get(String mapName, String key, Class<V> type) {
    return Optional.ofNullable(openMap(mapName).get(key)).map(type::cast);
  }

  /// Stores `value` in the default map and commits, so it survives a crash/restart.
  public void put(String key, String value) {
    put(DEFAULT_MAP, key, value);
  }

  /// Stores a serializable value natively and commits; read objects back with the typed `get`.
  public void put(String mapName, String key, Serializable value) {
    openMap(mapName).put(key, value);
    store.commit();
  }

  /// Removes `key` from the default map and commits the deletion.
  public void delete(String key) {
    delete(DEFAULT_MAP, key);
  }

  /// Removes `key` and commits the deletion.
  public void delete(String mapName, String key) {
    openMap(mapName).remove(key);
    store.commit();
  }

  /// Opens the named map, creating it on first use; one value type per map by convention.
  private <V> MVMap<String, V> openMap(String mapName) {
    return store.openMap(mapName);
  }
}
