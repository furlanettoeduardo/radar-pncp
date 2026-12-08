package io.github.furlanettoeduardo.radar.api.security;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Wires API key authentication. See {@link ApiKeyFilter} and ADR 0018. */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

  @Bean
  JdbcApiKeys apiKeys(JdbcClient jdbcClient, Clock clock) {
    return new JdbcApiKeys(jdbcClient, clock);
  }

  @Bean
  FilterRegistrationBean<ApiKeyFilter> apiKeyFilter(
      JdbcApiKeys keys, @Value("${radar.admin-token:}") String adminToken) {
    FilterRegistrationBean<ApiKeyFilter> registration =
        new FilterRegistrationBean<>(new ApiKeyFilter(keys, adminToken));
    registration.addUrlPatterns("/api/*");
    return registration;
  }
}
