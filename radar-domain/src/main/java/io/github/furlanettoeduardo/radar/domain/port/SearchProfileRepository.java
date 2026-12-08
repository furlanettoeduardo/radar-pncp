package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.util.List;
import java.util.Optional;

/** Where search profiles are kept. {@code save} creates or replaces by id. */
public interface SearchProfileRepository {

  void save(SearchProfile profile);

  Optional<SearchProfile> findById(SearchProfileId id);

  List<SearchProfile> findAll();

  List<SearchProfile> findByCompany(CompanyId company);

  /** Removes the profile and, in an adapter with matches, everything kept for it. */
  void delete(SearchProfileId id);
}
