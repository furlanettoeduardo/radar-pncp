package io.github.furlanettoeduardo.radar.api.notification;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import java.util.Objects;
import java.util.Optional;

/** Where a company wants its digests. No address means no digest. */
public interface NotificationSettings {

  /** A company's settings: its address, if it set one. */
  record Settings(Optional<EmailAddress> address) {

    public Settings {
      Objects.requireNonNull(address, "use Optional.empty() for a company without an address");
    }
  }

  /** The company's settings, or empty when there is no such company. */
  Optional<Settings> find(CompanyId company);

  /**
   * Sets or, with an empty address, clears where the company's digests go.
   *
   * @return false when there is no such company, and nothing changed
   */
  boolean setAddress(CompanyId company, Optional<EmailAddress> address);

  default Optional<EmailAddress> addressOf(CompanyId company) {
    return find(company).flatMap(Settings::address);
  }
}
