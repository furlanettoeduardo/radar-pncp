package io.github.furlanettoeduardo.radar.api.notification;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.notification.DigestCandidate;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The read and the write a notification run needs: the matches each company has not been told
 * about, and a record of the ones it now has.
 */
public interface PendingNotifications {

  /** A company with an address and the matches it has not been told about. */
  record Recipient(CompanyId company, EmailAddress address, List<DigestCandidate> candidates) {

    public Recipient {
      Objects.requireNonNull(company, "a recipient must be a company");
      Objects.requireNonNull(address, "a recipient must have an address");
      candidates = List.copyOf(candidates);
    }
  }

  /**
   * Every company with an address and at least one match never sent whose notice is still open at
   * {@code now}. Potential matches are not answers yet and are never among them.
   */
  List<Recipient> pending(Instant now);

  /** Remembers that these matches were sent. Recording a match twice is harmless. */
  void recordSent(CompanyId company, Set<MatchId> matches, Instant at);
}
