package io.github.furlanettoeduardo.radar.api.matching;

import static io.github.furlanettoeduardo.radar.domain.ProcurementBuilder.aProcurement;
import static io.github.furlanettoeduardo.radar.domain.SearchProfileBuilder.aProfile;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.matching.Match;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.matching.PotentialMatch;
import io.github.furlanettoeduardo.radar.domain.matching.ProcurementMatching;
import io.github.furlanettoeduardo.radar.domain.matching.ScoringSubject;
import io.github.furlanettoeduardo.radar.domain.port.InMemoryMatchRepository;
import io.github.furlanettoeduardo.radar.domain.port.InMemorySearchProfileRepository;
import io.github.furlanettoeduardo.radar.domain.port.MatchRepository;
import io.github.furlanettoeduardo.radar.domain.procurement.Procurement;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionOperations;

/** One matching run: every open procurement against every profile, and only what changed kept. */
class MatchingJobTest {

  private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");

  private final InMemorySearchProfileRepository profiles = new InMemorySearchProfileRepository();
  private final InMemoryMatchRepository matches = new InMemoryMatchRepository();
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final List<ScoringSubject> open = new ArrayList<>();

  private MatchingJob job() {
    return job(matches);
  }

  private MatchingJob job(MatchRepository storage) {
    return new MatchingJob(
        now -> open,
        profiles,
        storage,
        ProcurementMatching.standard(),
        TransactionOperations.withoutTransaction(),
        Clock.fixed(NOW, ZoneOffset.UTC),
        meters);
  }

  private static Procurement notice(String number, String text) {
    return aProcurement()
        .identifiedBy("44935278000126-1-%s/2026".formatted(number))
        .describing(text)
        .in(BrazilianState.SP)
        .worth("50000")
        .closingAt(NOW.plus(Duration.ofDays(20)))
        .build();
  }

  private SearchProfile profile(int threshold) {
    SearchProfile profile =
        aProfile()
            .withKeywords("computadores")
            .withCnaes("6201-5/01")
            .in(BrazilianState.SP)
            .worthBetween("10000", "100000")
            .scoringAtLeast(threshold)
            .build();
    profiles.save(profile);
    return profile;
  }

  @Test
  @DisplayName("a pair over the threshold is kept as a match")
  void aMatchIsKept() {
    SearchProfile profile = profile(50);
    open.add(ScoringSubject.unenriched(notice("000001", "Aquisicao de computadores")));

    MatchingReport report = job().run();

    assertThat(matches.findByProfile(profile.id())).hasSize(1);
    assertThat(report.matched()).isEqualTo(1);
  }

  @Test
  @DisplayName("a pair enrichment could lift is kept as a potential match")
  void aPotentialMatchIsKept() {
    SearchProfile profile = profile(80);
    open.add(ScoringSubject.unenriched(notice("000001", "Aquisicao de computadores")));

    MatchingReport report = job().run();

    assertThat(matches.findPotentialByProfile(profile.id())).hasSize(1);
    assertThat(report.potential()).isEqualTo(1);
  }

  @Test
  @DisplayName("a match that no longer holds is removed, so an edited profile leaves nothing stale")
  void aStaleMatchIsRemoved() {
    SearchProfile profile = profile(50);
    Procurement computers = notice("000001", "Aquisicao de computadores");
    open.add(ScoringSubject.unenriched(computers));
    job().run();
    SearchProfile stricter =
        aProfile()
            .identifiedBy(profile.id())
            .ownedBy(profile.companyId())
            .withKeywords("impressoras")
            .in(BrazilianState.SP)
            .scoringAtLeast(90)
            .build();
    profiles.save(stricter);

    MatchingReport report = job().run();

    assertThat(matches.findByProfile(profile.id())).isEmpty();
    assertThat(matches.findById(MatchId.of(computers.controlNumber(), profile.id()))).isEmpty();
    assertThat(report.removed()).isEqualTo(1);
  }

  @Test
  @DisplayName("a pair that never matched is not removed, so a run does not write per pair")
  void nothingIsRemovedThatWasNeverKept() {
    profile(50);
    open.add(ScoringSubject.unenriched(notice("000001", "Aquisicao de material de limpeza")));

    assertThat(job().run().removed()).isZero();
  }

  @Test
  @DisplayName("every pair is scored: each profile against each open procurement")
  void everyPairIsScored() {
    profile(50);
    profile(50);
    open.add(ScoringSubject.unenriched(notice("000001", "Aquisicao de computadores")));
    open.add(ScoringSubject.unenriched(notice("000002", "Aquisicao de computadores novos")));

    MatchingReport report = job().run();

    assertThat(report.pairs()).isEqualTo(4);
    assertThat(report.matched()).isEqualTo(4);
  }

  @Test
  @DisplayName(
      "a database failure ends the run quietly for the scheduler, and loudly in the report")
  void aDatabaseFailureEndsTheRun() {
    profile(50);
    MatchingJob failing =
        new MatchingJob(
            now -> {
              throw new DataAccessResourceFailureException("connection refused");
            },
            profiles,
            matches,
            ProcurementMatching.standard(),
            TransactionOperations.withoutTransaction(),
            Clock.fixed(NOW, ZoneOffset.UTC),
            meters);

    assertThat(failing.run().failure()).hasValueSatisfying(f -> assertThat(f).contains("failed"));
  }

  @Test
  @DisplayName(
      "a profile that cannot be stored is skipped, and every other profile is still scored")
  void aFailingProfileDoesNotStopTheOthers() {
    SearchProfile broken = profile(50);
    SearchProfile healthy = profile(50);
    open.add(ScoringSubject.unenriched(notice("000001", "Aquisicao de computadores")));
    MatchRepository failingForOne =
        new DelegatingMatchRepository(matches) {
          @Override
          public void save(Match match) {
            if (match.profile().equals(broken.id())) {
              throw new DataIntegrityViolationException("the profile was deleted mid-run");
            }
            super.save(match);
          }
        };

    MatchingReport report = job(failingForOne).run();

    assertThat(matches.findByProfile(healthy.id())).hasSize(1);
    assertThat(report.failedProfiles()).isEqualTo(1);
  }

  /** Passes everything through, so a test can override the one call it wants to fail. */
  private static class DelegatingMatchRepository implements MatchRepository {

    private final MatchRepository delegate;

    DelegatingMatchRepository(MatchRepository delegate) {
      this.delegate = delegate;
    }

    @Override
    public void save(Match match) {
      delegate.save(match);
    }

    @Override
    public void savePotential(PotentialMatch potential) {
      delegate.savePotential(potential);
    }

    @Override
    public void remove(MatchId id) {
      delegate.remove(id);
    }

    @Override
    public Optional<Match> findById(MatchId id) {
      return delegate.findById(id);
    }

    @Override
    public List<Match> findByProfile(SearchProfileId profile) {
      return delegate.findByProfile(profile);
    }

    @Override
    public List<PotentialMatch> findPotentialByProfile(SearchProfileId profile) {
      return delegate.findPotentialByProfile(profile);
    }

    @Override
    public Set<MatchId> keptIds(SearchProfileId profile) {
      return delegate.keptIds(profile);
    }
  }
}
