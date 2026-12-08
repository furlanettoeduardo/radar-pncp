package io.github.furlanettoeduardo.radar.api.matching;

import io.github.furlanettoeduardo.radar.domain.matching.ScoringSubject;
import java.time.Instant;
import java.util.List;

/** The procurements worth scoring now: those still open, each with its classification if any. */
public interface ScoringSubjects {

  List<ScoringSubject> open(Instant now);
}
