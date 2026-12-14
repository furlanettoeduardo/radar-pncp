package io.github.furlanettoeduardo.radar.api.web;

import io.github.furlanettoeduardo.radar.api.notification.NotificationSettings;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Where the calling company's match digests go. Its own settings only: the path has no company in
 * it, so there is nobody else's to reach. Clearing the address is how a company stops the emails.
 */
@RestController
public class NotificationController {

  record NotificationsBody(String email) {
    static NotificationsBody of(Optional<EmailAddress> address) {
      return new NotificationsBody(address.map(EmailAddress::value).orElse(null));
    }
  }

  private final NotificationSettings settings;

  public NotificationController(NotificationSettings settings) {
    this.settings = settings;
  }

  @GetMapping("/api/v1/company/notifications")
  public NotificationsBody read(HttpServletRequest request) {
    CompanyId caller = Caller.of(request);
    return settings
        .find(caller)
        .map(found -> NotificationsBody.of(found.address()))
        .orElseThrow(() -> new NotFoundException("company " + caller.value()));
  }

  /** Sets the address, or clears it with {@code null} or a blank one. */
  @PutMapping("/api/v1/company/notifications")
  public NotificationsBody update(
      HttpServletRequest request, @RequestBody(required = false) NotificationsBody body) {
    CompanyId caller = Caller.of(request);
    String typed = body == null ? null : body.email();
    Optional<EmailAddress> address =
        typed == null || typed.isBlank() ? Optional.empty() : Optional.of(new EmailAddress(typed));
    if (!settings.setAddress(caller, address)) {
      throw new NotFoundException("company " + caller.value());
    }
    return NotificationsBody.of(address);
  }
}
