package io.github.furlanettoeduardo.radar.api.web;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.port.SearchProfileRepository;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The ownership check every company endpoint makes: a profile is the caller's, or it is not found.
 * Missing and foreign are one answer, so a response never confirms that another company's id is
 * real.
 */
@Component
public class OwnedProfiles {

  private final SearchProfileRepository profiles;

  public OwnedProfiles(SearchProfileRepository profiles) {
    this.profiles = profiles;
  }

  public SearchProfile get(UUID id, CompanyId caller) {
    return profiles
        .findById(new SearchProfileId(id))
        .filter(profile -> profile.companyId().equals(caller))
        .orElseThrow(() -> new NotFoundException("profile " + id));
  }
}
