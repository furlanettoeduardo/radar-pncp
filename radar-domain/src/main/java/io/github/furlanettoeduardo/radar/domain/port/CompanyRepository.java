package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.company.Company;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import java.util.Optional;

/** Where companies are kept. {@code save} creates or replaces by id. */
public interface CompanyRepository {

  void save(Company company);

  Optional<Company> findById(CompanyId id);
}
