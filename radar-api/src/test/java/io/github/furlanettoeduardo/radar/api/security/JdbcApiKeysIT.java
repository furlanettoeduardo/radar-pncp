package io.github.furlanettoeduardo.radar.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** API keys: issued once in the clear, kept only as a hash, replaced rather than added to. */
@Testcontainers
@DisplayName("JDBC API keys")
class JdbcApiKeysIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static JdbcClient jdbc;

  @BeforeAll
  static void migrate() {
    DriverManagerDataSource source = new DriverManagerDataSource();
    source.setUrl(POSTGRES.getJdbcUrl());
    source.setUsername(POSTGRES.getUsername());
    source.setPassword(POSTGRES.getPassword());
    Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
    jdbc = JdbcClient.create(source);
  }

  private static CompanyId aCompany() {
    UUID id = UUID.randomUUID();
    jdbc.sql("INSERT INTO company (id, cnpj, primary_cnae, state) VALUES (:id, :cnpj, '62', 'SP')")
        .param("id", id)
        .param(
            "cnpj",
            "%012d00".formatted(Math.abs(id.getLeastSignificantBits()) % 1_000_000_000_000L))
        .update();
    return new CompanyId(id);
  }

  private final JdbcApiKeys keys =
      new JdbcApiKeys(jdbc, Clock.fixed(Instant.parse("2026-12-08T12:00:00Z"), ZoneOffset.UTC));

  @Test
  @DisplayName("an issued key identifies its company")
  void anIssuedKeyIdentifiesItsCompany() {
    CompanyId company = aCompany();

    String key = keys.issue(company);

    assertThat(keys.companyFor(key)).contains(company);
  }

  @Test
  @DisplayName("the key is never stored, only its hash")
  void onlyTheHashIsStored() {
    String key = keys.issue(aCompany());

    Integer clear =
        jdbc.sql("SELECT count(*) FROM api_key WHERE key_hash = :key")
            .param("key", key)
            .query(Integer.class)
            .single();

    assertThat(clear).isZero();
  }

  @Test
  @DisplayName("issuing a new key revokes the company's previous ones")
  void aNewKeyRevokesTheOld() {
    CompanyId company = aCompany();
    String old = keys.issue(company);

    String fresh = keys.issue(company);

    assertThat(keys.companyFor(old)).isEmpty();
    assertThat(keys.companyFor(fresh)).contains(company);
  }

  @Test
  @DisplayName("an unknown or malformed key identifies nobody")
  void anUnknownKeyIdentifiesNobody() {
    assertThat(keys.companyFor("rk_unknown")).isEmpty();
    assertThat(keys.companyFor("")).isEmpty();
  }

  @Test
  @DisplayName("keys are long, random and recognisable")
  void keysAreRandomAndRecognisable() {
    CompanyId company = aCompany();

    String first = keys.issue(company);
    String second = keys.issue(company);

    assertThat(first).startsWith("rk_").hasSizeGreaterThan(40).isNotEqualTo(second);
  }
}
