package io.github.furlanettoeduardo.radar.api.persistence;

import io.github.furlanettoeduardo.radar.api.notification.NotificationSettings;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The PostgreSQL side of {@link NotificationSettings}: a column on company. */
public final class JdbcNotificationSettings implements NotificationSettings {

  private final JdbcClient jdbc;

  public JdbcNotificationSettings(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "a JDBC adapter needs a client");
  }

  @Override
  public Optional<Settings> find(CompanyId company) {
    return jdbc.sql("SELECT notification_email FROM company WHERE id = :id")
        .param("id", company.value())
        .query(
            (row, rowNumber) ->
                new Settings(
                    Optional.ofNullable(row.getString("notification_email"))
                        .map(EmailAddress::new)))
        .optional();
  }

  @Override
  public boolean setAddress(CompanyId company, Optional<EmailAddress> address) {
    return jdbc.sql("UPDATE company SET notification_email = :email WHERE id = :id")
            .param("email", address.map(EmailAddress::value).orElse(null))
            .param("id", company.value())
            .update()
        == 1;
  }
}
