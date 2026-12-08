package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.domain.port.FeedbackRepository;
import io.github.furlanettoeduardo.radar.domain.port.FeedbackRepositoryContract;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@DisplayName("JDBC FeedbackRepository")
class JdbcFeedbackRepositoryIT extends FeedbackRepositoryContract {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static DataSource dataSource;

  @BeforeAll
  static void migrate() {
    dataSource = MigratedSchema.of(POSTGRES);
  }

  @BeforeEach
  void startEmpty() {
    JdbcClient.create(dataSource).sql("TRUNCATE TABLE feedback").update();
  }

  @Override
  protected FeedbackRepository repository() {
    return new JdbcFeedbackRepository(JdbcClient.create(dataSource));
  }
}
