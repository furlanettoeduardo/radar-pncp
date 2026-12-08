package io.github.furlanettoeduardo.radar.ingestion.pncp;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Fetching with the raw payload still attached.
 *
 * <p>Publishing a message needs the bytes PNCP actually sent, and those are an adapter concern, so
 * this is not a domain port. It exists so the discovery job can be tested without a network, not
 * because the domain asked for it.
 */
public interface ProcurementFetcher {

  /**
   * One chunk: a single publication date, modality and state, paginated to completion.
   *
   * <p>The deadline is absolute and belongs to the whole run rather than to this chunk, so a slow
   * chunk spends the budget its siblings were going to use rather than being given a fresh one.
   */
  ChunkFetch fetchChunk(
      LocalDate publicationDate, int modalityCode, BrazilianState state, Instant deadline);
}
