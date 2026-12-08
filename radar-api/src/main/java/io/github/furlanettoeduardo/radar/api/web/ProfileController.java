package io.github.furlanettoeduardo.radar.api.web;

import io.github.furlanettoeduardo.radar.domain.common.MonetaryValue;
import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.company.Cnae;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.port.SearchProfileRepository;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfileId;
import io.github.furlanettoeduardo.radar.domain.profile.ValueRange;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * A company's search profiles: what it sells, where, at what size, and how good a match must be. A
 * profile belonging to another company does not exist, as far as the caller can tell.
 */
@RestController
public class ProfileController {

  record Range(String minimum, String maximum) {}

  record ProfileBody(
      UUID id,
      List<String> keywords,
      List<String> cnaes,
      List<String> states,
      Range valueRange,
      Integer minimumScore) {

    static ProfileBody of(SearchProfile profile) {
      return new ProfileBody(
          profile.id().value(),
          profile.keywords(),
          profile.cnaes().stream().map(Cnae::code).toList(),
          profile.states().stream().map(Enum::name).sorted().toList(),
          profile
              .valueRange()
              .map(
                  range ->
                      new Range(
                          range.minimum().amount().toPlainString(),
                          range.maximum().amount().toPlainString()))
              .orElse(null),
          profile.minimumScore().value());
    }

    SearchProfile toProfile(SearchProfileId id, CompanyId company) {
      if (minimumScore == null) {
        throw new IllegalArgumentException("a profile needs a minimumScore");
      }
      bounded("keywords", keywords);
      bounded("cnaes", cnaes);
      bounded("states", states);
      Optional<ValueRange> range =
          valueRange == null
              ? Optional.empty()
              : Optional.of(
                  new ValueRange(
                      MonetaryValue.of(valueRange.minimum()),
                      MonetaryValue.of(valueRange.maximum())));
      return new SearchProfile(
          id,
          company,
          keywords == null ? List.of() : keywords,
          cnaes == null ? List.of() : cnaes.stream().map(Cnae::of).toList(),
          states == null
              ? java.util.Set.of()
              : states.stream().map(CompanyController::state).collect(Collectors.toSet()),
          range,
          Score.of(minimumScore));
    }
  }

  /**
   * What one profile may hold. Each keyword is matched against every open notice every hour, so a
   * profile's size is a cost every company pays; these bounds keep one company from spending it.
   */
  static final int MAX_ENTRIES = 50;

  static final int MAX_ENTRY_LENGTH = 100;

  /** Profiles one company may have, for the same reason. */
  static final int MAX_PROFILES_PER_COMPANY = 20;

  private static void bounded(String field, List<String> values) {
    if (values == null) {
      return;
    }
    if (values.size() > MAX_ENTRIES) {
      throw new IllegalArgumentException(
          "a profile holds at most "
              + MAX_ENTRIES
              + " "
              + field
              + " but this one has "
              + values.size());
    }
    for (String value : values) {
      if (value == null) {
        throw new IllegalArgumentException(field + " must not contain null");
      }
      if (value.length() > MAX_ENTRY_LENGTH) {
        throw new IllegalArgumentException(
            "each of " + field + " is at most " + MAX_ENTRY_LENGTH + " characters");
      }
    }
  }

  record Profiles(List<ProfileBody> data) {}

  private final SearchProfileRepository profiles;
  private final OwnedProfiles owned;

  public ProfileController(SearchProfileRepository profiles, OwnedProfiles owned) {
    this.profiles = profiles;
    this.owned = owned;
  }

  @GetMapping("/api/v1/profiles")
  public Profiles list(HttpServletRequest request) {
    return new Profiles(
        profiles.findByCompany(Caller.of(request)).stream().map(ProfileBody::of).toList());
  }

  @PostMapping("/api/v1/profiles")
  public ResponseEntity<ProfileBody> create(
      @RequestBody ProfileBody body, HttpServletRequest request) {
    requireBody(body);
    CompanyId caller = Caller.of(request);
    if (profiles.findByCompany(caller).size() >= MAX_PROFILES_PER_COMPANY) {
      throw new LimitReachedException(
          "a company has at most " + MAX_PROFILES_PER_COMPANY + " profiles");
    }
    SearchProfile profile = body.toProfile(new SearchProfileId(UUID.randomUUID()), caller);
    profiles.save(profile);
    return ResponseEntity.created(URI.create("/api/v1/profiles/" + profile.id().value()))
        .body(ProfileBody.of(profile));
  }

  @GetMapping("/api/v1/profiles/{id}")
  public ProfileBody read(@PathVariable UUID id, HttpServletRequest request) {
    return ProfileBody.of(owned.get(id, Caller.of(request)));
  }

  @PutMapping("/api/v1/profiles/{id}")
  public ProfileBody replace(
      @PathVariable UUID id, @RequestBody ProfileBody body, HttpServletRequest request) {
    requireBody(body);
    CompanyId caller = Caller.of(request);
    owned.get(id, caller);
    SearchProfile replaced = body.toProfile(new SearchProfileId(id), caller);
    profiles.save(replaced);
    return ProfileBody.of(replaced);
  }

  @DeleteMapping("/api/v1/profiles/{id}")
  public ResponseEntity<Void> delete(@PathVariable UUID id, HttpServletRequest request) {
    owned.get(id, Caller.of(request));
    profiles.delete(new SearchProfileId(id));
    return ResponseEntity.noContent().build();
  }

  private static void requireBody(ProfileBody body) {
    if (body == null) {
      throw new IllegalArgumentException("a profile is required");
    }
  }
}
