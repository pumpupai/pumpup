package pumpup.common.types;

import lombok.With;

/// Namespace for small generic wrapper types — tuples and either-style sum types.
public class Wrappers {
  private Wrappers() {
  }

  /// Type-safe pair we can pattern-match on.
  @With
  public record Pair<T, U>(T first, U second) {
    public static <T, U> Pair<T, U> of(T first, U second) {
      return new Pair<>(first, second);
    }
  }

  /// Type-safe triple we can pattern-match on.
  @With
  public record Triple<T, U, V>(T first, U second, V third) {
    public static <T, U, V> Triple<T, U, V> of(T first, U second, V third) {
      return new Triple<>(first, second, third);
    }
  }

  /// Type-safe quad we can pattern-match on.
  @With
  public record Quad<T, U, V, W>(T first, U second, V third, W forth) {
    public static <T, U, V, W> Quad<T, U, V, W> of(T first, U second, V third, W forth) {
      return new Quad<>(first, second, third, forth);
    }
  }

  /// Sum type of `L` or `R` — pattern-match the sealed hierarchy rather than testing a flag.
  public sealed interface Either<L, R> {
    record Left<L, R>(L value) implements Either<L, R> {
    }

    record Right<L, R>(R value) implements Either<L, R> {
    }
  }

  /// Three-way sum type of `L`, `R` or `T` — see [Either] for the two-way case.
  public sealed interface Either3<L, R, T> {
    /// The `L` arm.
    record Tri1<L, R, T>(L value) implements Either3<L, R, T> {
    }

    /// The `R` arm.
    record Tri2<L, R, T>(R value) implements Either3<L, R, T> {
    }

    /// The `T` arm.
    record Tri3<L, R, T>(T value) implements Either3<L, R, T> {
    }

  }

}
