package io.github.furlanettoeduardo.radar.api.notification;

import io.github.furlanettoeduardo.radar.domain.notification.Digest;
import io.github.furlanettoeduardo.radar.domain.notification.DigestEntry;
import java.net.URI;
import java.text.NumberFormat;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A digest as the company reads it: Brazilian Portuguese, plain text, every time in Brasília.
 *
 * <p>Plain text rather than HTML: it reads the same in every client, a notice's description can
 * never be markup in it, and there is no template engine to load into a 256 MB heap.
 */
public record DigestMessage(String subject, String body) {

  private static final Locale PT_BR = Locale.of("pt", "BR");
  private static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");
  private static final DateTimeFormatter DEADLINE =
      DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm", PT_BR).withZone(BRASILIA);

  /** numeroControlePNCP is "cnpj-esfera-sequencial/ano"; the console's format.js reads it alike. */
  private static final Pattern CONTROL_NUMBER =
      Pattern.compile("^(\\d{14})-\\d+-(\\d{1,6})/(\\d{4})$");

  /** One notice must not fill the message; the console has the whole text. */
  private static final int MAX_OBJECT_LENGTH = 280;

  public DigestMessage {
    Objects.requireNonNull(subject, "a message must have a subject");
    Objects.requireNonNull(body, "a message must have a body");
  }

  public static DigestMessage of(Digest digest, URI console) {
    int total = digest.entries().size() + digest.omitted();
    String subject =
        total == 1
            ? "Radar PNCP: 1 nova oportunidade"
            : "Radar PNCP: " + total + " novas oportunidades";

    StringBuilder body = new StringBuilder();
    body.append("Olá,\n\n");
    body.append(
        total == 1
            ? "O Radar PNCP encontrou 1 nova licitação aberta para os perfis da sua empresa:\n\n"
            : "O Radar PNCP encontrou "
                + total
                + " novas licitações abertas para os perfis da sua empresa:\n\n");
    int position = 1;
    for (DigestEntry entry : digest.entries()) {
      appendEntry(body, position++, entry);
    }
    if (digest.omitted() > 0) {
      body.append("E mais ").append(digest.omitted()).append(" no console.\n\n");
    }
    body.append("Veja todos os detalhes e diga se cada uma foi útil: ")
        .append(console)
        .append("\n\n");
    body.append("--\n")
        .append("Você recebe este e-mail porque este endereço foi cadastrado no Radar PNCP. ")
        .append("Para deixar de receber, remova-o em Notificações, no console.\n");
    return new DigestMessage(subject, body.toString());
  }

  private static void appendEntry(StringBuilder body, int position, DigestEntry entry) {
    body.append(position).append(". ").append(shorten(entry.objectDescription())).append('\n');
    body.append("   Nota ")
        .append(entry.score().value())
        .append(" · ")
        .append(entry.modality())
        .append(" · ")
        .append(entry.state().name())
        .append(" · ")
        .append(entry.estimatedValue().map(value -> money(value.amount())).orElse("Valor sigiloso"))
        .append('\n');
    body.append("   Propostas até ")
        .append(DEADLINE.format(entry.proposalClosesAt()))
        .append(" (horário de Brasília)\n");
    if (!entry.profileKeywords().isEmpty()) {
      body.append("   Perfil: ").append(String.join(", ", entry.profileKeywords())).append('\n');
    }
    noticeUrl(entry.procurement().value())
        .ifPresent(url -> body.append("   ").append(url).append('\n'));
    body.append('\n');
  }

  private static String shorten(String text) {
    String flat = text.strip().replaceAll("\\s+", " ");
    return flat.length() <= MAX_OBJECT_LENGTH
        ? flat
        : flat.substring(0, MAX_OBJECT_LENGTH).stripTrailing() + "…";
  }

  private static String money(java.math.BigDecimal amount) {
    // The JDK separates "R$" from the amount with a no-break space; plain text reads better with a
    // plain one, and a mail client that wraps there is no worse off.
    return NumberFormat.getCurrencyInstance(PT_BR).format(amount).replace(' ', ' ');
  }

  /** The notice's page on the PNCP portal, or empty when the control number has another shape. */
  static Optional<String> noticeUrl(String controlNumber) {
    Matcher parts = CONTROL_NUMBER.matcher(controlNumber);
    if (!parts.matches()) {
      return Optional.empty();
    }
    return Optional.of(
        "https://pncp.gov.br/app/editais/%s/%s/%d"
            .formatted(parts.group(1), parts.group(3), Integer.parseInt(parts.group(2))));
  }
}
