package io.github.furlanettoeduardo.radar.api.security;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Somebody who signs in with an email and a password: for one company, or as an operator. */
public record Account(UUID id, String email, Role role, Optional<CompanyId> company) {

  /** What an account may reach. */
  public enum Role {
    COMPANY,
    OPERATOR
  }

  public Account {
    Objects.requireNonNull(id, "an account must have an id");
    Objects.requireNonNull(email, "an account must have an email");
    Objects.requireNonNull(role, "an account must have a role");
    Objects.requireNonNull(company, "use Optional.empty() for an operator");
    if ((role == Role.COMPANY) != company.isPresent()) {
      throw new IllegalArgumentException("a company's account has a company, an operator's none");
    }
  }
}
