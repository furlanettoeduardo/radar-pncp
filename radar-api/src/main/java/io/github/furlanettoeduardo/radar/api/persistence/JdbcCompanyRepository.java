package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.company.Cnae;
import io.github.furlanettoeduardo.radar.domain.company.Cnpj;
import io.github.furlanettoeduardo.radar.domain.company.Company;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.port.CompanyRepository;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The PostgreSQL side of {@link CompanyRepository}. {@code save} is an upsert by id. */
public final class JdbcCompanyRepository implements CompanyRepository {

  private final JdbcClient jdbc;

  public JdbcCompanyRepository(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "a JDBC repository needs a client");
  }

  @Override
  public void save(Company company) {
    jdbc.sql(
            """
            INSERT INTO company (id, cnpj, primary_cnae, state)
            VALUES (:id, :cnpj, :cnae, :state)
            ON CONFLICT (id) DO UPDATE
              SET cnpj = EXCLUDED.cnpj, primary_cnae = EXCLUDED.primary_cnae,
                  state = EXCLUDED.state
            """)
        .param("id", company.id().value())
        .param("cnpj", company.cnpj().digits())
        .param("cnae", company.primaryCnae().code())
        .param("state", company.state().name())
        .update();
  }

  @Override
  public Optional<Company> findById(CompanyId id) {
    return jdbc.sql("SELECT id, cnpj, primary_cnae, state FROM company WHERE id = :id")
        .param("id", id.value())
        .query(
            (row, rowNumber) ->
                new Company(
                    new CompanyId(row.getObject("id", UUID.class)),
                    Cnpj.of(row.getString("cnpj")),
                    Cnae.of(row.getString("primary_cnae")),
                    BrazilianState.valueOf(row.getString("state"))))
        .optional();
  }
}
