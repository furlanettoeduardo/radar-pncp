package io.github.furlanettoeduardo.radar.api.notification;

import io.github.furlanettoeduardo.radar.domain.notification.DeliveryOutcome;
import io.github.furlanettoeduardo.radar.domain.notification.Digest;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import io.github.furlanettoeduardo.radar.domain.port.DigestSender;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.util.Arrays;
import java.util.Objects;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

/**
 * Sends a digest over SMTP: Resend, a company's own server, or any other relay.
 *
 * <p>The server's answer is classified rather than thrown. Whatever the server said about this
 * message, a recipient refused or deferred, a message refused after DATA, a message that could not
 * be built, is this digest's problem: {@link DeliveryOutcome.Rejected}, and the next company is
 * tried. Only what would fail every digest, a connection that failed or timed out, credentials
 * refused, a 421 closing the service, is {@link DeliveryOutcome.Unavailable}, and the run stops.
 */
public final class SmtpDigestSender implements DigestSender {

  private static final String SENDER_NAME = "Radar PNCP";

  private final JavaMailSender mail;
  private final EmailAddress from;
  private final URI console;

  public SmtpDigestSender(JavaMailSender mail, EmailAddress from, URI console) {
    this.mail = Objects.requireNonNull(mail, "a sender needs a mail server");
    this.from = Objects.requireNonNull(from, "a sender needs a from address");
    this.console = Objects.requireNonNull(console, "a sender needs the console's address");
  }

  @Override
  public DeliveryOutcome send(Digest digest) {
    MimeMessage message;
    try {
      message = compose(digest);
    } catch (MessagingException | UnsupportedEncodingException malformed) {
      return new DeliveryOutcome.Rejected("message could not be built: " + malformed.getMessage());
    }
    try {
      mail.send(message);
      return new DeliveryOutcome.Delivered();
    } catch (MailAuthenticationException refused) {
      return new DeliveryOutcome.Unavailable("authentication refused: " + refused.getMessage());
    } catch (MailParseException | MailPreparationException malformed) {
      return new DeliveryOutcome.Rejected("message could not be built: " + malformed.getMessage());
    } catch (MailSendException failure) {
      return refusedThisMessage(failure)
          ? new DeliveryOutcome.Rejected("refused by the server: " + failure.getMessage())
          : new DeliveryOutcome.Unavailable("sending failed: " + failure.getMessage());
    } catch (MailException failure) {
      return new DeliveryOutcome.Unavailable("sending failed: " + failure.getMessage());
    }
  }

  private MimeMessage compose(Digest digest)
      throws MessagingException, UnsupportedEncodingException {
    DigestMessage text = DigestMessage.of(digest, console);
    MimeMessage message = mail.createMimeMessage();
    MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
    helper.setFrom(from.value(), SENDER_NAME);
    helper.setTo(digest.recipient().value());
    helper.setSubject(text.subject());
    helper.setText(text.body(), false);
    return message;
  }

  /**
   * The server held the conversation and answered about this message: a recipient refused or
   * deferred, or the message refused after DATA. Jakarta Mail reports all of those, and only those,
   * as a {@link SendFailedException}; a connection that never got that far is a plain
   * MessagingException. A 421 is the server closing for everyone, whatever message it came on.
   */
  private static boolean refusedThisMessage(MailSendException failure) {
    return Arrays.stream(failure.getMessageExceptions())
        .anyMatch(
            cause -> cause instanceof SendFailedException refused && !closingForEveryone(refused));
  }

  private static boolean closingForEveryone(SendFailedException refused) {
    String reply = refused.getMessage();
    return reply != null && reply.strip().startsWith("421");
  }
}
