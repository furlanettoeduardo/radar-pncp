package io.github.furlanettoeduardo.radar.api.notification;

import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code radar.notifications.*}. Off by default. Switched on, everything a digest needs is checked
 * at startup, so a missing or unsafe setting stops the deploy rather than the first run at 08:10.
 *
 * @param from the sender address; with Resend, an address on a domain verified there
 * @param consoleUrl where the web console is, linked from every digest: an absolute http or https
 *     address, with no default, so a digest never links to somebody's localhost
 */
@ConfigurationProperties("radar.notifications")
public record NotificationProperties(boolean enabled, String from, String consoleUrl, Smtp smtp) {

  /**
   * The implicit-TLS port: a plain or STARTTLS client there waits for a greeting that never comes.
   */
  private static final int SMTPS_PORT = 465;

  /**
   * The SMTP relay. Resend is {@code smtp.resend.com}, port 587 with STARTTLS or 465 with SSL, user
   * {@code resend}, and an API key as the password; a company's own server is whatever it says.
   *
   * @param startTls upgrade a plain connection with STARTTLS, and refuse a server that cannot
   * @param ssl connect over TLS from the first byte, as port 465 expects
   */
  public record Smtp(
      String host, int port, String username, String password, boolean startTls, boolean ssl) {

    public Smtp {
      if (port < 1 || port > 65_535) {
        throw new IllegalArgumentException("radar.notifications.smtp.port must be 1-65535");
      }
      if (startTls && ssl) {
        throw new IllegalArgumentException(
            "radar.notifications.smtp: start-tls and ssl are one or the other");
      }
      if (port == SMTPS_PORT && !ssl) {
        throw new IllegalArgumentException(
            "radar.notifications.smtp: port 465 is implicit TLS, set ssl=true and start-tls=false");
      }
    }

    boolean authenticates() {
      return username != null && !username.isBlank();
    }

    boolean encrypted() {
      return startTls || ssl;
    }
  }

  public NotificationProperties {
    if (enabled) {
      if (from == null || from.isBlank()) {
        throw new IllegalArgumentException("radar.notifications.from is required when enabled");
      }
      new EmailAddress(from);
      if (smtp == null || smtp.host() == null || smtp.host().isBlank()) {
        throw new IllegalArgumentException(
            "radar.notifications.smtp.host is required when enabled");
      }
      if (smtp.authenticates() && !smtp.encrypted()) {
        throw new IllegalArgumentException(
            "radar.notifications.smtp: credentials must not travel unencrypted, set start-tls or"
                + " ssl");
      }
      absoluteWebAddress(consoleUrl);
    }
  }

  /** The console's address, checked when notifications are on. */
  public URI console() {
    return absoluteWebAddress(consoleUrl);
  }

  private static URI absoluteWebAddress(String value) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(
          "radar.notifications.console-url is required when enabled");
    }
    try {
      URI uri = new URI(value.strip());
      String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
      if (!(scheme.equals("https") || scheme.equals("http")) || uri.getHost() == null) {
        throw new IllegalArgumentException(
            "radar.notifications.console-url must be an absolute http or https address");
      }
      return uri;
    } catch (URISyntaxException malformed) {
      throw new IllegalArgumentException(
          "radar.notifications.console-url is not an address: " + malformed.getMessage());
    }
  }
}
