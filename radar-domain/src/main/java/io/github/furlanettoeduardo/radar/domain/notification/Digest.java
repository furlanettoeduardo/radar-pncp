package io.github.furlanettoeduardo.radar.domain.notification;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One message to one company: the notices it has not been told about yet.
 *
 * @param entries what the message lists, best first
 * @param omitted how many more notices there were past the listing limit, for "and N more"
 * @param covered every match this message accounts for, listed or counted, so none of them is sent
 *     again once it is delivered
 */
public record Digest(
    CompanyId company,
    EmailAddress recipient,
    List<DigestEntry> entries,
    int omitted,
    Set<MatchId> covered) {

  public Digest {
    Objects.requireNonNull(company, "a digest must be for a company");
    Objects.requireNonNull(recipient, "a digest must have a recipient");
    entries = List.copyOf(entries);
    if (entries.isEmpty()) {
      throw new IllegalArgumentException("a digest with nothing to say must not be sent");
    }
    if (omitted < 0) {
      throw new IllegalArgumentException("omitted must not be negative but was " + omitted);
    }
    covered = Set.copyOf(covered);
    if (covered.size() < entries.size()) {
      throw new IllegalArgumentException("every listed notice must be covered by a match");
    }
  }
}
