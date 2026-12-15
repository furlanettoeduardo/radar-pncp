package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.api.matching.ScoringSubjects;
import io.github.furlanettoeduardo.radar.api.notification.NotificationSettings;
import io.github.furlanettoeduardo.radar.api.notification.PendingNotifications;
import io.github.furlanettoeduardo.radar.domain.port.CompanyRepository;
import io.github.furlanettoeduardo.radar.domain.port.FeedbackRepository;
import io.github.furlanettoeduardo.radar.domain.port.MatchRepository;
import io.github.furlanettoeduardo.radar.domain.port.SearchProfileRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Wires the persistence adapters explicitly, as radar-ingestion does: the adapters are final
 * classes, and {@code @Repository} would ask Spring to proxy them for an exception translation
 * {@link JdbcClient} already does.
 */
@Configuration(proxyBeanMethods = false)
public class PersistenceConfiguration {

  @Bean
  CompanyRepository companyRepository(JdbcClient jdbcClient) {
    return new JdbcCompanyRepository(jdbcClient);
  }

  @Bean
  SearchProfileRepository searchProfileRepository(JdbcClient jdbcClient) {
    return new JdbcSearchProfileRepository(jdbcClient);
  }

  @Bean
  MatchRepository matchRepository(JdbcClient jdbcClient) {
    return new JdbcMatchRepository(jdbcClient);
  }

  @Bean
  FeedbackRepository feedbackRepository(JdbcClient jdbcClient) {
    return new JdbcFeedbackRepository(jdbcClient);
  }

  @Bean
  MatchViews matchViews(JdbcClient jdbcClient) {
    return new MatchViews(jdbcClient);
  }

  @Bean
  CompanyViews companyViews(JdbcClient jdbcClient) {
    return new CompanyViews(jdbcClient);
  }

  @Bean
  ScoringSubjects scoringSubjects(JdbcClient jdbcClient) {
    return new JdbcScoringSubjects(jdbcClient);
  }

  @Bean
  NotificationSettings notificationSettings(JdbcClient jdbcClient) {
    return new JdbcNotificationSettings(jdbcClient);
  }

  @Bean
  PendingNotifications pendingNotifications(JdbcClient jdbcClient) {
    return new JdbcPendingNotifications(jdbcClient);
  }
}
