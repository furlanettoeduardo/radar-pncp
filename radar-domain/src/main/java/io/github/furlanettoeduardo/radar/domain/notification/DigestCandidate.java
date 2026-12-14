package io.github.furlanettoeduardo.radar.domain.notification;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.common.MonetaryValue;
import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A match that has never been in a digest, with what the message needs to say about it.
 *
 * @param profileKeywords the keywords of the profile that matched, so the reader knows which of
 *     their searches found it
 */
public record DigestCandidate(
    MatchId matchId,
    PncpControlNumber procurement,
    String objectDescription,
    BrazilianState state,
    Optional<MonetaryValue> estimatedValue,
    String modality,
    Instant proposalClosesAt,
    Score score,
    List<String> profileKeywords) {

  public DigestCandidate {
    Objects.requireNonNull(matchId, "a candidate must name its match");
    Objects.requireNonNull(procurement, "a candidate must name its notice");
    Objects.requireNonNull(objectDescription, "a candidate must say what is being bought");
    Objects.requireNonNull(state, "a candidate must have a state");
    Objects.requireNonNull(estimatedValue, "use Optional.empty() for a confidential budget");
    Objects.requireNonNull(modality, "a candidate must have a modality");
    Objects.requireNonNull(proposalClosesAt, "a candidate must have a deadline");
    Objects.requireNonNull(score, "a candidate must have a score");
    profileKeywords = List.copyOf(profileKeywords);
  }
}
