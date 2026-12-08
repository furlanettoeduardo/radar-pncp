package io.github.furlanettoeduardo.radar.domain.procurement;

import java.time.Instant;
import java.util.Objects;

/**
 * What became of a discovered procurement.
 *
 * <p>Outcomes rather than a boolean, because "we did not store it" has two meanings that need
 * telling apart when something looks wrong: the content was identical, or the message was older
 * than what we already hold. The first is the system working; the second is worth counting.
 *
 * <p>"We stored it" has two meanings as well. A first sighting and an edit to something already
 * held are different facts: only the first says anything about how late a notice reached us, and a
 * metric that mixed them would mistake PNCP's corrections for our lateness.
 */
public sealed interface IngestionOutcome {

  /** Seen for the first time, and stored. */
  record Inserted(Procurement procurement) implements IngestionOutcome {

    public Inserted {
      Objects.requireNonNull(procurement, "an inserted outcome must carry what was stored");
    }
  }

  /** Already held, genuinely changed and not older, so it replaced what was stored. */
  record Replaced(Procurement procurement) implements IngestionOutcome {

    public Replaced {
      Objects.requireNonNull(procurement, "a replaced outcome must carry what was stored");
    }
  }

  /** Identical content. A duplicate delivery, which SQS guarantees will happen. */
  record Unchanged(PncpControlNumber controlNumber) implements IngestionOutcome {

    public Unchanged {
      Objects.requireNonNull(controlNumber, "an unchanged outcome must name the procurement");
    }
  }

  /** Different content, but PNCP says it is older than what is already stored. */
  record Stale(Instant storedSourceUpdatedAt, Instant incomingSourceUpdatedAt)
      implements IngestionOutcome {

    public Stale {
      Objects.requireNonNull(storedSourceUpdatedAt, "a stale outcome must carry both timestamps");
      Objects.requireNonNull(incomingSourceUpdatedAt, "a stale outcome must carry both timestamps");
    }
  }
}
