package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.company.Company;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** The fake, held to {@link CompanyRepositoryContract} like the database adapter. */
public final class InMemoryCompanyRepository implements CompanyRepository {

  private final Map<CompanyId, Company> companies = new ConcurrentHashMap<>();

  @Override
  public void save(Company company) {
    companies.put(company.id(), company);
  }

  @Override
  public Optional<Company> findById(CompanyId id) {
    return Optional.ofNullable(companies.get(id));
  }
}
