package io.github.furlanettoeduardo.radar.domain.port;

import io.github.furlanettoeduardo.radar.domain.notification.DeliveryOutcome;
import io.github.furlanettoeduardo.radar.domain.notification.Digest;

/**
 * Delivers a digest to its company. The provider is the adapter's business: plain SMTP reaches a
 * company's own server, Resend, Amazon SES or any other relay without this port knowing which.
 *
 * <p>Never throws for a delivery that did not happen: that is an outcome, and the caller decides
 * from it whether to try the next company or stop.
 */
public interface DigestSender {

  DeliveryOutcome send(Digest digest);
}
