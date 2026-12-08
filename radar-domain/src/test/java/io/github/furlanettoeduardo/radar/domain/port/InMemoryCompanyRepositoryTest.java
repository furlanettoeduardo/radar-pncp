package io.github.furlanettoeduardo.radar.domain.port;

import org.junit.jupiter.api.DisplayName;

@DisplayName("in-memory CompanyRepository")
class InMemoryCompanyRepositoryTest extends CompanyRepositoryContract {

  @Override
  protected CompanyRepository repository() {
    return new InMemoryCompanyRepository();
  }
}
