package io.github.furlanettoeduardo.radar.domain.port;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.matching.EvidenceCoverage;
import io.github.furlanettoeduardo.radar.domain.matching.Match;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchReason;
import io.github.furlanettoeduardo.radar.domain.matching.PotentialMatch;
import io.github.furlanettoeduardo.radar.domain.matching.RuleId;
import io.github.furlanettoeduardo.radar.domain.matching.RuleOutcome;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What every {@link MatchRepository} must do, so the fake and the database stay interchangeable.
 *
 * <p>The breakdown is the part most likely to be lost on the way to a table and back, because it is
 * a list of sealed outcomes with different fields. Every kind of outcome is round-tripped here.
 */
public abstract class MatchRepositoryContract {

  // Whole microseconds, which is what TIMESTAMPTZ keeps.
  private static final Instant AT = Instant.parse("2026-12-08T12:00:00.123456Z");
  private static final PncpControlNumber FIRST =
      new PncpControlNumber("44935278000126-1-000001/2026");
  private static final PncpControlNumber SECOND =
      new PncpControlNumber("44935278000126-1-000002/2026");

  /** A fresh, empty repository. */
  protected abstract MatchRepository repository();

  /**
   * Makes the procurement and the profile exist, for an adapter whose schema refers to them. The
   * fake has nothing to prepare.
   */
  protected void prepare(PncpControlNumber procurement, SearchProfileId profile) {}

  private static List<MatchReason> everyKindOfReason() {
    return List.of(
        new MatchReason(RuleId.KEYWORD, new RuleOutcome.Contributed(1.0, "matched 'notebook'"), 30),
        new MatchReason(
            RuleId.PROPOSAL_DEADLINE, new RuleOutcome.Contributed(0.5, "closes in 3 days"), 5),
        new MatchReason(RuleId.SEGMENT, new RuleOutcome.Pending("not enriched yet"), 0),
        new MatchReason(RuleId.ESTIMATED_VALUE, new RuleOutcome.Unavailable("budget hidden"), 0),
        new MatchReason(RuleId.STATE, new RuleOutcome.Silent("outside SP"), 0));
  }

  private Match match(PncpControlNumber procurement, SearchProfileId profile, int score) {
    prepare(procurement, profile);
    return new Match(
        MatchId.of(procurement, profile),
        procurement,
        profile,
        Score.of(score),
        EvidenceCoverage.of(70),
        everyKindOfReason(),
        AT);
  }

  private PotentialMatch potential(PncpControlNumber procurement, SearchProfileId profile) {
    prepare(procurement, profile);
    return new PotentialMatch(
        MatchId.of(procurement, profile),
        procurement,
        profile,
        Score.of(35),
        Score.of(65),
        everyKindOfReason(),
        AT);
  }

  private static SearchProfileId aProfile() {
    return new SearchProfileId(UUID.randomUUID());
  }

  @Test
  @DisplayName("a match is read back exactly, every kind of reason included")
  void aMatchRoundTrips() {
    MatchRepository repository = repository();
    Match saved = match(FIRST, aProfile(), 35);

    repository.save(saved);

    assertThat(repository.findById(saved.id())).contains(saved);
  }

  @Test
  @DisplayName("scoring a pair again replaces its match rather than adding one")
  void scoringAgainReplaces() {
    MatchRepository repository = repository();
    SearchProfileId profile = aProfile();
    repository.save(match(FIRST, profile, 35));
    Match rescored = match(FIRST, profile, 80);

    repository.save(rescored);

    assertThat(repository.findByProfile(profile)).containsExactly(rescored);
  }

  @Test
  @DisplayName("a profile's matches come best first, and no other profile's")
  void aProfilesMatchesComeBestFirst() {
    MatchRepository repository = repository();
    SearchProfileId profile = aProfile();
    Match weaker = match(FIRST, profile, 55);
    Match stronger = match(SECOND, profile, 90);
    repository.save(weaker);
    repository.save(stronger);
    repository.save(match(FIRST, aProfile(), 99));

    assertThat(repository.findByProfile(profile)).containsExactly(stronger, weaker);
  }

  @Test
  @DisplayName("a potential match is kept apart, and never listed as a match")
  void aPotentialMatchIsNotAMatch() {
    MatchRepository repository = repository();
    SearchProfileId profile = aProfile();
    PotentialMatch potential = potential(FIRST, profile);

    repository.savePotential(potential);

    assertThat(repository.findByProfile(profile)).isEmpty();
    assertThat(repository.findById(potential.id())).isEmpty();
    assertThat(repository.findPotentialByProfile(profile)).containsExactly(potential);
  }

  @Test
  @DisplayName("a pair that becomes a match stops being a potential one, and back")
  void aPairIsOneOrTheOther() {
    MatchRepository repository = repository();
    SearchProfileId profile = aProfile();
    repository.savePotential(potential(FIRST, profile));

    repository.save(match(FIRST, profile, 60));
    assertThat(repository.findPotentialByProfile(profile)).isEmpty();
    assertThat(repository.findByProfile(profile)).hasSize(1);

    repository.savePotential(potential(FIRST, profile));
    assertThat(repository.findByProfile(profile)).isEmpty();
    assertThat(repository.findPotentialByProfile(profile)).hasSize(1);
  }

  @Test
  @DisplayName("removing a pair removes whatever was kept for it, and removing nothing is fine")
  void removingAPairRemovesIt() {
    MatchRepository repository = repository();
    SearchProfileId profile = aProfile();
    Match saved = match(FIRST, profile, 60);
    repository.save(saved);
    repository.savePotential(potential(SECOND, profile));

    repository.remove(saved.id());
    repository.remove(MatchId.of(SECOND, profile));
    repository.remove(MatchId.of(FIRST, aProfile()));

    assertThat(repository.findByProfile(profile)).isEmpty();
    assertThat(repository.findPotentialByProfile(profile)).isEmpty();
  }

  @Test
  @DisplayName("the ids kept for a profile are its matches and potential matches, nothing else")
  void theKeptIdsAreTheProfilesOwn() {
    MatchRepository repository = repository();
    SearchProfileId profile = aProfile();
    Match matched = match(FIRST, profile, 60);
    PotentialMatch potential = potential(SECOND, profile);
    repository.save(matched);
    repository.savePotential(potential);
    repository.save(match(FIRST, aProfile(), 70));

    assertThat(repository.keptIds(profile)).containsExactlyInAnyOrder(matched.id(), potential.id());
  }

  @Test
  @DisplayName(
      "an unchanged verdict keeps the time it was first reached, so re-scoring is not a write")
  void anUnchangedVerdictKeepsItsTime() {
    MatchRepository repository = repository();
    SearchProfileId profile = aProfile();
    Match first = match(FIRST, profile, 60);
    repository.save(first);
    Match again =
        new Match(
            first.id(),
            first.procurement(),
            first.profile(),
            first.score(),
            first.evidenceCoverage(),
            first.reasons(),
            AT.plusSeconds(3600));

    repository.save(again);

    assertThat(repository.findById(first.id())).contains(first);
  }
}
