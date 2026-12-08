package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Rows the adapters under test refer to but do not own, inserted the shortest way. */
final class Rows {

  private Rows() {}

  static void company(JdbcClient jdbc, CompanyId id) {
    jdbc.sql(
            """
            INSERT INTO company (id, cnpj, primary_cnae, state)
            VALUES (:id, :cnpj, '6201-5/01', 'SP') ON CONFLICT (id) DO NOTHING
            """)
        .param("id", id.value())
        .param("cnpj", uniqueCnpj(id.value()))
        .update();
  }

  static void profile(JdbcClient jdbc, SearchProfileId id) {
    CompanyId company = new CompanyId(UUID.randomUUID());
    company(jdbc, company);
    jdbc.sql(
            """
            INSERT INTO search_profile (
              id, company_id, keywords, cnaes, states, minimum_score)
            VALUES (:id, :company, '{}', '{}', '{}', 50) ON CONFLICT (id) DO NOTHING
            """)
        .param("id", id.value())
        .param("company", company.value())
        .update();
  }

  static void procurement(
      JdbcClient jdbc, PncpControlNumber controlNumber, String text, Instant closesAt) {
    jdbc.sql(
            """
            INSERT INTO procurement (
              control_number, object_description, state, estimated_value, modality_code,
              modality_name, published_at, proposal_opens_at, proposal_closes_at,
              source_payload_hash)
            VALUES (:control, :text, 'SP', 50000, 6, 'Pregao - Eletronico', :opens, :opens,
                    :closes, 'hash')
            ON CONFLICT (control_number) DO NOTHING
            """)
        .param("control", controlNumber.value())
        .param("text", text)
        .param("opens", closesAt.minusSeconds(864_000).atOffset(ZoneOffset.UTC))
        .param("closes", closesAt.atOffset(ZoneOffset.UTC))
        .update();
  }

  /** Twelve digits from the id, then two more: the shape the schema checks, unique per id. */
  private static String uniqueCnpj(UUID id) {
    String digits = Long.toString(Math.abs(id.getMostSignificantBits()) % 1_000_000_000_000L);
    return "0".repeat(12 - digits.length()) + digits + "00";
  }
}
