package io.github.furlanettoeduardo.radar.api.notification;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.common.MonetaryValue;
import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.notification.Digest;
import io.github.furlanettoeduardo.radar.domain.notification.DigestCandidate;
import io.github.furlanettoeduardo.radar.domain.notification.DigestEntry;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Digests and candidates for tests, with only what a test cares about spelled out. */
final class Digests {

  static final SearchProfileId PROFILE = new SearchProfileId(UUID.randomUUID());

  private Digests() {}

  static PncpControlNumber number(int sequence) {
    return new PncpControlNumber("12345678000195-1-%06d/2026".formatted(sequence));
  }

  static DigestCandidate candidate(int sequence, int score, Instant closesAt) {
    PncpControlNumber procurement = number(sequence);
    return new DigestCandidate(
        MatchId.of(procurement, PROFILE),
        procurement,
        "Aquisição de notebooks " + sequence,
        BrazilianState.SP,
        Optional.of(MonetaryValue.of("50000")),
        "Pregão - Eletrônico",
        closesAt,
        Score.of(score),
        List.of("notebook", "computador"));
  }

  static DigestEntry entry(
      PncpControlNumber procurement, Optional<MonetaryValue> value, Instant closesAt) {
    return new DigestEntry(
        procurement,
        "Aquisição de notebooks para a Secretaria de Educação",
        BrazilianState.SP,
        value,
        "Pregão - Eletrônico",
        closesAt,
        Score.of(82),
        List.of("notebook", "computador"));
  }

  static Digest digest(CompanyId company, EmailAddress to, List<DigestEntry> entries, int omitted) {
    Set<MatchId> covered =
        new java.util.HashSet<>(
            entries.stream().map(e -> MatchId.of(e.procurement(), PROFILE)).toList());
    for (int i = 0; i < omitted; i++) {
      covered.add(new MatchId(UUID.randomUUID()));
    }
    return new Digest(company, to, entries, omitted, covered);
  }
}
