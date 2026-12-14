package io.github.furlanettoeduardo.radar.api.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Switched on without what it needs, the service refuses to start instead of failing at 08:10. */
class NotificationPropertiesTest {

  private static final String FROM = "radar@empresa.com.br";
  private static final String CONSOLE = "https://radar.example.com.br/";

  private static NotificationProperties.Smtp resend() {
    return new NotificationProperties.Smtp("smtp.resend.com", 587, "resend", "secret", true, false);
  }

  @Test
  @DisplayName("on, it needs a sender address, an SMTP host and the console's address")
  void onNeedsEverything() {
    assertThatThrownBy(() -> new NotificationProperties(true, "", CONSOLE, resend()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("from");
    assertThatThrownBy(
            () ->
                new NotificationProperties(
                    true,
                    FROM,
                    CONSOLE,
                    new NotificationProperties.Smtp(" ", 587, "", "", true, false)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("host");
    assertThatThrownBy(() -> new NotificationProperties(true, FROM, " ", resend()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("console-url");
  }

  @Test
  @DisplayName("the console's address must be an absolute http or https address")
  void consoleUrlIsAbsolute() {
    assertThatThrownBy(() -> new NotificationProperties(true, FROM, "radar/console", resend()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("console-url");
    assertThatThrownBy(
            () -> new NotificationProperties(true, FROM, "javascript:alert(1)", resend()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new NotificationProperties(true, FROM, CONSOLE, resend()).console())
        .hasToString(CONSOLE);
  }

  @Test
  @DisplayName("credentials are never sent over a connection that is not encrypted")
  void noCredentialsInClear() {
    assertThatThrownBy(
            () ->
                new NotificationProperties(
                    true,
                    FROM,
                    CONSOLE,
                    new NotificationProperties.Smtp(
                        "smtp.resend.com", 587, "resend", "k", false, false)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("encrypt");
  }

  @Test
  @DisplayName("an unauthenticated relay, like Mailpit locally, may be plain")
  void plainWithoutCredentials() {
    NotificationProperties local =
        new NotificationProperties(
            true,
            FROM,
            "http://localhost:8080/",
            new NotificationProperties.Smtp("mailpit", 1025, "", "", false, false));

    assertThat(local.enabled()).isTrue();
  }

  @Test
  @DisplayName("STARTTLS and SSL are one or the other, and port 465 means SSL")
  void tlsModesAreConsistent() {
    assertThatThrownBy(
            () ->
                new NotificationProperties.Smtp("smtp.resend.com", 587, "resend", "k", true, true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new NotificationProperties.Smtp("smtp.resend.com", 465, "resend", "k", true, false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("465");
  }

  @Test
  @DisplayName("off, nothing is required")
  void offNeedsNothing() {
    NotificationProperties off = new NotificationProperties(false, "", "", null);

    assertThat(off.enabled()).isFalse();
  }

  @Test
  @DisplayName("a port outside TCP's range is refused")
  void portInRange() {
    assertThatThrownBy(() -> new NotificationProperties.Smtp("h", 0, "", "", true, false))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
