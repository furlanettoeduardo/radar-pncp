package io.github.furlanettoeduardo.radar.domain.port;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.company.Cnae;
import io.github.furlanettoeduardo.radar.domain.company.Cnpj;
import io.github.furlanettoeduardo.radar.domain.company.Company;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What every {@link CompanyRepository} must do, whatever it stores into. */
public abstract class CompanyRepositoryContract {

  protected abstract CompanyRepository repository();

  private static Company company() {
    return new Company(
        new CompanyId(UUID.randomUUID()),
        Cnpj.of("44.935.278/0001-26"),
        Cnae.of("6201-5/01"),
        BrazilianState.SP);
  }

  @Test
  @DisplayName("an unknown company is absent")
  void anUnknownCompanyIsAbsent() {
    assertThat(repository().findById(new CompanyId(UUID.randomUUID()))).isEmpty();
  }

  @Test
  @DisplayName("a company is read back exactly")
  void aCompanyRoundTrips() {
    CompanyRepository repository = repository();
    Company saved = company();

    repository.save(saved);

    assertThat(repository.findById(saved.id())).contains(saved);
  }

  @Test
  @DisplayName("saving a company again replaces it")
  void savingAgainReplaces() {
    CompanyRepository repository = repository();
    Company original = company();
    repository.save(original);
    Company moved =
        new Company(original.id(), original.cnpj(), Cnae.of("4751-2/01"), BrazilianState.RJ);

    repository.save(moved);

    assertThat(repository.findById(original.id())).contains(moved);
  }
}
