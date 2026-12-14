package io.github.furlanettoeduardo.radar.domain.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * An address is checked for shape only. Whether a mailbox exists is the mail server's to say, and a
 * stricter rule here would only refuse addresses that work.
 */
class EmailAddressTest {

  @Test
  @DisplayName("surrounding blanks are dropped, the rest is kept as typed")
  void stripsBlanks() {
    assertThat(new EmailAddress("  Compras@Empresa.com.br ").value())
        .isEqualTo("Compras@Empresa.com.br");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        " ",
        "sem-arroba",
        "@empresa.com.br",
        "compras@",
        "compras@@empresa.com.br",
        "com pras@empresa.com.br",
        "compras@empresa",
        "compras@empresa.",
        "compras@.empresa.com",
        "a,b@empresa.com.br",
        "a;b@empresa.com.br",
        "a<b@empresa.com.br",
        "a>b@empresa.com.br",
        "\"a\"@empresa.com.br",
        "a(b)@empresa.com.br",
        "a[b]@empresa.com.br",
        "a\\b@empresa.com.br",
        "compras@empre\u00a0sa.com.br"
      })
  @DisplayName("something that cannot be an address is refused")
  void refusesWhatCannotBeAnAddress(String value) {
    assertThatThrownBy(() -> new EmailAddress(value)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("an address longer than SMTP allows is refused")
  void refusesTooLong() {
    String local = "a".repeat(64);
    String domain = "b".repeat(182) + ".com.br";
    assertThat(new EmailAddress(local + "@" + domain).value()).hasSize(254);
    assertThatThrownBy(() -> new EmailAddress(local + "@b" + domain))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("an address cannot carry a line break, which would let it add mail headers")
  void refusesLineBreaks() {
    assertThatThrownBy(() -> new EmailAddress("compras@empresa.com.br\r\nBcc: x@y.com"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("null is refused")
  void refusesNull() {
    assertThatThrownBy(() -> new EmailAddress(null)).isInstanceOf(NullPointerException.class);
  }
}
