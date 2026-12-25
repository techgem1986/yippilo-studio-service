package com.yippilo.studio.domain.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class PageResultTest {

  @Test
  void reportsPagingMetadata() {
    var page = new PageResult<>(List.of("a", "b"), 1, 2, 5);

    assertThat(page.totalPages()).isEqualTo(3);
    assertThat(page.hasNext()).isTrue();
    assertThat(page.map(String::toUpperCase).items()).containsExactly("A", "B");
  }

  @Test
  void lastPageHasNoNext() {
    assertThat(new PageResult<>(List.of("a"), 2, 2, 5).hasNext()).isFalse();
  }

  @Test
  void rejectsInvalidBoundsAndDefensivelyCopiesItems() {
    assertThatThrownBy(() -> new PageResult<>(List.of(), -1, 10, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PageResult<>(List.of(), 0, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);

    var mutable = new java.util.ArrayList<>(List.of("a"));
    var page = new PageResult<>(mutable, 0, 10, 1);
    mutable.add("b");
    assertThat(page.items()).containsExactly("a");
  }
}
