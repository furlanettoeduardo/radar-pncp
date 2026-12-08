package io.github.furlanettoeduardo.radar.domain.port;

import static io.github.furlanettoeduardo.radar.domain.SearchProfileBuilder.aProfile;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What every {@link SearchProfileRepository} must do, whatever it stores into. */
public abstract class SearchProfileRepositoryContract {

  protected abstract SearchProfileRepository repository();

  /** Makes the company exist, for an adapter whose schema refers to it. */
  protected void prepare(CompanyId company) {}

  private SearchProfile everything(CompanyId company) {
    prepare(company);
    return aProfile()
        .ownedBy(company)
        .withKeywords("notebook", "computador portátil")
        .withCnaes("6201-5/01", "4751-2/01")
        .in(BrazilianState.SP, BrazilianState.RJ)
        .worthBetween("10000.50", "250000")
        .scoringAtLeast(65)
        .build();
  }

  @Test
  @DisplayName("an unknown profile is absent")
  void anUnknownProfileIsAbsent() {
    assertThat(repository().findById(new SearchProfileId(UUID.randomUUID()))).isEmpty();
  }

  @Test
  @DisplayName("a profile is read back exactly, keyword order and value range included")
  void aProfileRoundTrips() {
    SearchProfileRepository repository = repository();
    SearchProfile saved = everything(new CompanyId(UUID.randomUUID()));

    repository.save(saved);

    assertThat(repository.findById(saved.id())).contains(saved);
  }

  @Test
  @DisplayName("a profile with nothing optional round trips too")
  void aBareProfileRoundTrips() {
    SearchProfileRepository repository = repository();
    CompanyId company = new CompanyId(UUID.randomUUID());
    prepare(company);
    SearchProfile bare = aProfile().ownedBy(company).build();

    repository.save(bare);

    assertThat(repository.findById(bare.id())).contains(bare);
  }

  @Test
  @DisplayName("saving a profile again replaces it")
  void savingAgainReplaces() {
    SearchProfileRepository repository = repository();
    CompanyId company = new CompanyId(UUID.randomUUID());
    SearchProfile original = everything(company);
    repository.save(original);
    SearchProfile edited =
        aProfile()
            .identifiedBy(original.id())
            .ownedBy(company)
            .withKeywords("tablet")
            .scoringAtLeast(40)
            .build();

    repository.save(edited);

    assertThat(repository.findById(original.id())).contains(edited);
    assertThat(repository.findAll()).containsExactly(edited);
  }

  @Test
  @DisplayName("every profile is listed")
  void everyProfileIsListed() {
    SearchProfileRepository repository = repository();
    SearchProfile first = everything(new CompanyId(UUID.randomUUID()));
    SearchProfile second = everything(new CompanyId(UUID.randomUUID()));
    repository.save(first);
    repository.save(second);

    assertThat(repository.findAll()).containsExactlyInAnyOrder(first, second);
  }

  @Test
  @DisplayName("a deleted profile is gone, and deleting an unknown one is not an error")
  void aDeletedProfileIsGone() {
    SearchProfileRepository repository = repository();
    SearchProfile saved = everything(new CompanyId(UUID.randomUUID()));
    repository.save(saved);

    repository.delete(saved.id());
    repository.delete(new SearchProfileId(UUID.randomUUID()));

    assertThat(repository.findById(saved.id())).isEmpty();
    assertThat(repository.findAll()).isEmpty();
  }

  @Test
  @DisplayName("a company's profiles are listed, and no other company's")
  void aCompanysProfilesAreListed() {
    SearchProfileRepository repository = repository();
    CompanyId company = new CompanyId(UUID.randomUUID());
    SearchProfile mine = everything(company);
    repository.save(mine);
    repository.save(everything(new CompanyId(UUID.randomUUID())));

    assertThat(repository.findByCompany(company)).containsExactly(mine);
  }
}
