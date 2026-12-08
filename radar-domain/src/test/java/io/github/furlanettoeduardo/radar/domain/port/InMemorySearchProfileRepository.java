package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** The fake, held to {@link SearchProfileRepositoryContract} like the database adapter. */
public final class InMemorySearchProfileRepository implements SearchProfileRepository {

  private final Map<SearchProfileId, SearchProfile> profiles = new ConcurrentHashMap<>();

  @Override
  public void save(SearchProfile profile) {
    profiles.put(profile.id(), profile);
  }

  @Override
  public Optional<SearchProfile> findById(SearchProfileId id) {
    return Optional.ofNullable(profiles.get(id));
  }

  @Override
  public List<SearchProfile> findAll() {
    return List.copyOf(profiles.values());
  }

  @Override
  public List<SearchProfile> findByCompany(CompanyId company) {
    return profiles.values().stream()
        .filter(profile -> profile.companyId().equals(company))
        .toList();
  }

  @Override
  public void delete(SearchProfileId id) {
    profiles.remove(id);
  }
}
