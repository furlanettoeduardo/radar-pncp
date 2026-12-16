package io.github.furlanettoeduardo.radar.api.security;

import io.github.furlanettoeduardo.radar.domain.port.CompanyRepository;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wires keys, accounts and the browser hardening headers. See {@link ApiKeyFilter}, {@link
 * AccountService}, {@link SecurityHeadersFilter}, and ADRs 0018, 0021 and 0024.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

  @Bean
  JdbcApiKeys apiKeys(JdbcClient jdbcClient, Clock clock) {
    return new JdbcApiKeys(jdbcClient, clock);
  }

  @Bean
  OperatorToken operatorToken(@Value("${radar.admin-token:}") String adminToken) {
    return new OperatorToken(adminToken);
  }

  @Bean
  AccountService accountService(
      JdbcClient jdbcClient,
      CompanyRepository companies,
      PlatformTransactionManager transactions,
      Clock clock) {
    return new AccountService(
        new JdbcAccounts(jdbcClient),
        companies,
        PasswordHasher.standard(),
        new TransactionTemplate(transactions),
        clock);
  }

  @Bean
  FilterRegistrationBean<ApiKeyFilter> apiKeyFilter(
      JdbcApiKeys keys, AccountService accounts, OperatorToken operator) {
    FilterRegistrationBean<ApiKeyFilter> registration =
        new FilterRegistrationBean<>(new ApiKeyFilter(keys, accounts, operator));
    registration.addUrlPatterns("/api/*");
    return registration;
  }

  /** Ahead of the key check, so a refused request carries the headers too. */
  @Bean
  FilterRegistrationBean<SecurityHeadersFilter> securityHeadersFilter() {
    FilterRegistrationBean<SecurityHeadersFilter> registration =
        new FilterRegistrationBean<>(new SecurityHeadersFilter());
    registration.addUrlPatterns("/*");
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
    return registration;
  }
}
