package io.github.furlanettoeduardo.radar.domain.notification;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.common.MonetaryValue;
import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One notice as a digest lists it: once, with the best score any of the company's profiles gave.
 */
public record DigestEntry(
    PncpControlNumber procurement,
    String objectDescription,
    BrazilianState state,
    Optional<MonetaryValue> estimatedValue,
    String modality,
    Instant proposalClosesAt,
    Score score,
    List<String> profileKeywords) {

  public DigestEntry {
    Objects.requireNonNull(procurement, "an entry must name its notice");
    Objects.requireNonNull(objectDescription, "an entry must say what is being bought");
    Objects.requireNonNull(state, "an entry must have a state");
    Objects.requireNonNull(estimatedValue, "use Optional.empty() for a confidential budget");
    Objects.requireNonNull(modality, "an entry must have a modality");
    Objects.requireNonNull(proposalClosesAt, "an entry must have a deadline");
    Objects.requireNonNull(score, "an entry must have a score");
    profileKeywords = List.copyOf(profileKeywords);
  }

  static DigestEntry of(DigestCandidate candidate) {
    return new DigestEntry(
        candidate.procurement(),
        candidate.objectDescription(),
        candidate.state(),
        candidate.estimatedValue(),
        candidate.modality(),
        candidate.proposalClosesAt(),
        candidate.score(),
        candidate.profileKeywords());
  }
}
