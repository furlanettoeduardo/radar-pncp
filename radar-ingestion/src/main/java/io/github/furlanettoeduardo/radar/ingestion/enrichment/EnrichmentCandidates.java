package io.github.furlanettoeduardo.radar.ingestion.enrichment;

import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import java.time.Instant;
import java.util.List;

/**
 * Which procurements are still worth a model call.
 *
 * <p>Not a domain port: choosing work is a question about the queue, not about what an enrichment
 * is. The answer is a procurement whose proposal window is still open, whose text has neither been
 * classified nor refused under the current prompt, one per text: first those a profile already
 * scored, best score first, then the soonest to close. A notice that has already closed can be bid
 * on by nobody, so an answer about it would be paid for and never used.
 */
public interface EnrichmentCandidates {

  List<Procurement> pending(Instant now, int promptVersion, int limit);
}
