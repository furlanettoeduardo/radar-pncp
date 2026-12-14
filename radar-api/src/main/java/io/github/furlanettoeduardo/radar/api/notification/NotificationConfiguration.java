package io.github.furlanettoeduardo.radar.api.notification;

import io.github.furlanettoeduardo.radar.domain.notification.DigestPolicy;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Properties;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wires the match digests. Off by default: sending email needs a relay and a verified sender, and a
 * service that cannot send must not try three times a day. {@code radar.notifications.enabled=true}
 * switches it on, and {@link NotificationProperties} then refuses to start without what it needs.
 *
 * <p>The mail sender is built here from {@code radar.notifications.smtp.*} rather than Spring
 * Boot's {@code spring.mail.*}, so nothing about mail exists at all while notifications are off.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NotificationProperties.class)
@ConditionalOnProperty(prefix = "radar.notifications", name = "enabled", havingValue = "true")
public class NotificationConfiguration {

  /** Ten seconds to connect, read or write: a relay slower than that is down for this run. */
  private static final String TIMEOUT_MILLIS = "10000";

  static JavaMailSenderImpl mailSender(NotificationProperties.Smtp smtp) {
    JavaMailSenderImpl sender = new JavaMailSenderImpl();
    sender.setHost(smtp.host());
    sender.setPort(smtp.port());
    sender.setDefaultEncoding("UTF-8");
    Properties properties = sender.getJavaMailProperties();
    properties.setProperty("mail.smtp.connectiontimeout", TIMEOUT_MILLIS);
    properties.setProperty("mail.smtp.timeout", TIMEOUT_MILLIS);
    properties.setProperty("mail.smtp.writetimeout", TIMEOUT_MILLIS);
    if (smtp.authenticates()) {
      sender.setUsername(smtp.username());
      sender.setPassword(smtp.password());
      properties.setProperty("mail.smtp.auth", "true");
    }
    if (smtp.startTls()) {
      properties.setProperty("mail.smtp.starttls.enable", "true");
      properties.setProperty("mail.smtp.starttls.required", "true");
    }
    if (smtp.ssl()) {
      properties.setProperty("mail.smtp.ssl.enable", "true");
    }
    if (smtp.startTls() || smtp.ssl()) {
      properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
    }
    return sender;
  }

  @Bean
  SmtpDigestSender smtpDigestSender(NotificationProperties properties) {
    return new SmtpDigestSender(
        mailSender(properties.smtp()), new EmailAddress(properties.from()), properties.console());
  }

  @Bean
  NotificationJob notificationJob(
      PendingNotifications pending,
      SmtpDigestSender sender,
      PlatformTransactionManager transactions,
      Clock clock,
      MeterRegistry meters) {
    return new NotificationJob(
        pending,
        sender,
        DigestPolicy.standard(),
        new TransactionTemplate(transactions),
        clock,
        meters);
  }

  @Bean
  NotificationSchedule notificationSchedule(
      NotificationJob job, LockingTaskExecutor locks, Clock clock) {
    return new NotificationSchedule(job, locks, clock);
  }
}
