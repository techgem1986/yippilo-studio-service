package com.yippilo.studio.domain.shared;

import java.util.List;
import java.util.function.Function;

/**
 * Immutable page of results used by every paginated query in the application layer.
 *
 * <p>The domain module is framework-free: no Spring, persistence, or transport types are allowed
 * here.
 */
public record PageResult<T>(List<T> items, int page, int size, long totalElements) {

  public PageResult {
    if (items == null) {
      throw new IllegalArgumentException("items must not be null");
    }
    items = List.copyOf(items);
    if (page < 0) {
      throw new IllegalArgumentException("page must be >= 0");
    }
    if (size < 1) {
      throw new IllegalArgumentException("size must be >= 1");
    }
    if (totalElements < 0) {
      throw new IllegalArgumentException("totalElements must be >= 0");
    }
  }

  public int totalPages() {
    return (int) Math.ceil((double) totalElements / size);
  }

  public boolean hasNext() {
    return (long) (page + 1) * size < totalElements;
  }

  public <R> PageResult<R> map(Function<? super T, ? extends R> mapper) {
    return new PageResult<>(items.stream().<R>map(mapper).toList(), page, size, totalElements);
  }
}
