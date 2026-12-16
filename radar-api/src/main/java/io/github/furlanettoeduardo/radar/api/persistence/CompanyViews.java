package io.github.furlanettoeduardo.radar.api.persistence;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The operator's list of companies: who is registered, and which emails sign in for each. */
public final class CompanyViews {

  /** One company as the operator sees it. */
  public record CompanyView(
      UUID id, String cnpj, String primaryCnae, String state, List<String> logins) {}

  /** A page of companies, and how many there are in all. */
  public record Page(List<CompanyView> companies, int total) {}

  private final JdbcClient jdbc;

  public CompanyViews(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "a read model needs a client");
  }

  public Page list(int limit, int offset) {
    int total = jdbc.sql("SELECT count(*) FROM company").query(Integer.class).single();
    List<CompanyView> companies =
        jdbc.sql(
                """
                SELECT c.id, c.cnpj, c.primary_cnae, c.state,
                       ARRAY(SELECT a.email FROM account a WHERE a.company_id = c.id
                             ORDER BY a.created_at, a.email) AS logins
                FROM company c ORDER BY c.cnpj LIMIT :limit OFFSET :offset
                """)
            .param("limit", limit)
            .param("offset", offset)
            .query(
                (row, rowNumber) ->
                    new CompanyView(
                        row.getObject("id", UUID.class),
                        row.getString("cnpj"),
                        row.getString("primary_cnae"),
                        row.getString("state"),
                        List.of((String[]) row.getArray("logins").getArray())))
            .list();
    return new Page(companies, total);
  }
}
