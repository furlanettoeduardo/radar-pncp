package io.github.furlanettoeduardo.radar.api.notification;

import static io.github.furlanettoeduardo.radar.api.notification.Digests.digest;
import static io.github.furlanettoeduardo.radar.api.notification.Digests.entry;
import static io.github.furlanettoeduardo.radar.api.notification.Digests.number;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.notification.DeliveryOutcome;
import io.github.furlanettoeduardo.radar.domain.notification.Digest;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import jakarta.mail.Address;
import jakarta.mail.SendFailedException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

/** How a mail server's answer becomes an outcome. SmtpDigestSenderIT sends a real one. */
class SmtpDigestSenderTest {

  private final JavaMailSender mail = mock(JavaMailSender.class);
  private final SmtpDigestSender sender =
      new SmtpDigestSender(
          mail,
          new EmailAddress("radar@empresa.com.br"),
          URI.create("https://radar.example.com.br/"));
  private final Digest digest =
      digest(
          new CompanyId(UUID.randomUUID()),
          new EmailAddress("compras@cliente.com.br"),
          List.of(entry(number(1), Optional.empty(), Instant.parse("2026-12-18T13:00:00Z"))),
          0);

  {
    when(mail.createMimeMessage())
        .thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
  }

  @Test
  @DisplayName("an accepted message is delivered")
  void accepted() {
    assertThat(sender.send(digest)).isInstanceOf(DeliveryOutcome.Delivered.class);
  }

  @Test
  @DisplayName("a refused recipient rejects this digest only")
  void refusedRecipient() throws Exception {
    SendFailedException refused =
        new SendFailedException(
            "550 no such user",
            null,
            new Address[0],
            new Address[0],
            new Address[] {new InternetAddress("compras@cliente.com.br")});
    doThrow(new MailSendException(Map.of(new Object(), refused)))
        .when(mail)
        .send(any(MimeMessage.class));

    assertThat(sender.send(digest)).isInstanceOf(DeliveryOutcome.Rejected.class);
  }

  @Test
  @DisplayName("a recipient deferred with a 4xx rejects this digest only, and it is tried next run")
  void deferredRecipient() throws Exception {
    SendFailedException deferred =
        new SendFailedException(
            "451 try again later",
            null,
            new Address[0],
            new Address[] {new InternetAddress("compras@cliente.com.br")},
            new Address[0]);
    doThrow(new MailSendException(Map.of(new Object(), deferred)))
        .when(mail)
        .send(any(MimeMessage.class));

    assertThat(sender.send(digest)).isInstanceOf(DeliveryOutcome.Rejected.class);
  }

  @Test
  @DisplayName("a message refused after DATA rejects this digest only")
  void refusedMessage() {
    doThrow(
            new MailSendException(
                Map.of(new Object(), new SendFailedException("554 5.7.1 content rejected"))))
        .when(mail)
        .send(any(MimeMessage.class));

    assertThat(sender.send(digest)).isInstanceOf(DeliveryOutcome.Rejected.class);
  }

  @Test
  @DisplayName("a 421, the server closing for now, is unavailable for everyone")
  void serviceClosing() {
    doThrow(
            new MailSendException(
                Map.of(new Object(), new SendFailedException("421 4.3.2 service shutting down"))))
        .when(mail)
        .send(any(MimeMessage.class));

    assertThat(sender.send(digest)).isInstanceOf(DeliveryOutcome.Unavailable.class);
  }

  @Test
  @DisplayName("a connection that failed for every message is unavailable for everyone")
  void connectionFailed() {
    doThrow(
            new MailSendException(
                Map.of(new Object(), new jakarta.mail.MessagingException("connect timed out"))))
        .when(mail)
        .send(any(MimeMessage.class));

    assertThat(sender.send(digest)).isInstanceOf(DeliveryOutcome.Unavailable.class);
  }

  @Test
  @DisplayName("a server that will not let us in is unavailable for everyone")
  void badCredentials() {
    doThrow(new MailAuthenticationException("535 authentication failed"))
        .when(mail)
        .send(any(MimeMessage.class));

    assertThat(sender.send(digest)).isInstanceOf(DeliveryOutcome.Unavailable.class);
  }

  @Test
  @DisplayName("a server that cannot be reached is unavailable for everyone")
  void unreachable() {
    doThrow(new MailSendException("Mail server connection failed"))
        .when(mail)
        .send(any(MimeMessage.class));

    assertThat(sender.send(digest)).isInstanceOf(DeliveryOutcome.Unavailable.class);
  }
}
