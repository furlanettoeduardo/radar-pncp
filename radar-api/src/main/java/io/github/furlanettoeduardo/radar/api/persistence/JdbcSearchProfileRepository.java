package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.common.MonetaryValue;
import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.company.Cnae;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.port.SearchProfileRepository;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import io.github.furlanettoeduardo.radar.domain.profile.ValueRange;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The PostgreSQL side of {@link SearchProfileRepository}. {@code save} is an upsert by id.
 *
 * <p>States are written sorted, because the domain holds them as a set and a set has no order to
 * keep; keywords and CNAEs are written in the order given, because a list does.
 */
public final class JdbcSearchProfileRepository implements SearchProfileRepository {

  private static final String COLUMNS =
      "id, company_id, keywords, cnaes, states, value_minimum, value_maximum, minimum_score";

  private final JdbcClient jdbc;

  public JdbcSearchProfileRepository(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "a JDBC repository needs a client");
  }

  @Override
  public void save(SearchProfile profile) {
    jdbc.sql(
            """
            INSERT INTO search_profile (%s)
            VALUES (:id, :company, :keywords, :cnaes, :states, :minimum, :maximum, :score)
            ON CONFLICT (id) DO UPDATE
              SET company_id = EXCLUDED.company_id, keywords = EXCLUDED.keywords,
                  cnaes = EXCLUDED.cnaes, states = EXCLUDED.states,
                  value_minimum = EXCLUDED.value_minimum, value_maximum = EXCLUDED.value_maximum,
                  minimum_score = EXCLUDED.minimum_score
            """
                .formatted(COLUMNS))
        .param("id", profile.id().value())
        .param("company", profile.companyId().value())
        .param("keywords", profile.keywords().toArray(String[]::new))
        .param("cnaes", profile.cnaes().stream().map(Cnae::code).toArray(String[]::new))
        .param("states", profile.states().stream().map(Enum::name).sorted().toArray(String[]::new))
        .param("minimum", profile.valueRange().map(range -> range.minimum().amount()).orElse(null))
        .param("maximum", profile.valueRange().map(range -> range.maximum().amount()).orElse(null))
        .param("score", profile.minimumScore().value())
        .update();
  }

  @Override
  public Optional<SearchProfile> findById(SearchProfileId id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM search_profile WHERE id = :id")
        .param("id", id.value())
        .query(JdbcSearchProfileRepository::toProfile)
        .optional();
  }

  @Override
  public List<SearchProfile> findAll() {
    return jdbc.sql("SELECT " + COLUMNS + " FROM search_profile ORDER BY id")
        .query(JdbcSearchProfileRepository::toProfile)
        .list();
  }

  @Override
  public List<SearchProfile> findByCompany(CompanyId company) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM search_profile WHERE company_id = :company ORDER BY id")
        .param("company", company.value())
        .query(JdbcSearchProfileRepository::toProfile)
        .list();
  }

  @Override
  public void delete(SearchProfileId id) {
    // Its matches go with it, by the foreign key's ON DELETE CASCADE.
    jdbc.sql("DELETE FROM search_profile WHERE id = :id").param("id", id.value()).update();
  }

  private static SearchProfile toProfile(ResultSet row, int rowNumber) throws SQLException {
    BigDecimal minimum = row.getBigDecimal("value_minimum");
    BigDecimal maximum = row.getBigDecimal("value_maximum");
    Optional<ValueRange> range =
        minimum == null
            ? Optional.empty()
            : Optional.of(
                new ValueRange(
                    MonetaryValue.of(minimum.toPlainString()),
                    MonetaryValue.of(maximum.toPlainString())));
    return new SearchProfile(
        new SearchProfileId(row.getObject("id", UUID.class)),
        new CompanyId(row.getObject("company_id", UUID.class)),
        List.of(strings(row, "keywords")),
        Arrays.stream(strings(row, "cnaes")).map(Cnae::of).toList(),
        Arrays.stream(strings(row, "states"))
            .map(BrazilianState::valueOf)
            .collect(Collectors.toSet()),
        range,
        Score.of(row.getInt("minimum_score")));
  }

  private static String[] strings(ResultSet row, String column) throws SQLException {
    return (String[]) row.getArray(column).getArray();
  }
}
