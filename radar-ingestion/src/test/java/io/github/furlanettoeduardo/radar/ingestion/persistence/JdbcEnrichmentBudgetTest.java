package io.github.furlanettoeduardo.radar.ingestion.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;

class JdbcEnrichmentBudgetTest {

  @Test
  @DisplayName("a negative ceiling is a configuration mistake, refused at construction")
  void aNegativeCeilingIsRefused() {
    assertThatThrownBy(
            () ->
                new JdbcEnrichmentBudget(
                    mock(JdbcClient.class), TransactionOperations.withoutTransaction(), -1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
