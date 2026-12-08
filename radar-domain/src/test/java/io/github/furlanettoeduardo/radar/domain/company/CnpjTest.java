package io.github.furlanettoeduardo.radar.domain.company;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CnpjTest {

  @Test
  @DisplayName("keeps only the digits, so the punctuation a user types does not matter")
  void normalisesToDigits() {
    assertThat(Cnpj.of("44.935.278/0001-26").digits()).isEqualTo("44935278000126");
    assertThat(Cnpj.of("44935278000126").digits()).isEqualTo("44935278000126");
  }

  @Test
  @DisplayName("two CNPJs written differently are the same CNPJ")
  void equalityIgnoresFormatting() {
    assertThat(Cnpj.of("44.935.278/0001-26")).isEqualTo(Cnpj.of("44935278000126"));
  }

  @Test
  @DisplayName("accepts an alphanumeric CNPJ, issued since July 2026 under IN RFB 2.229/2024")
  void acceptsAnAlphanumericCnpj() {
    // Twelve letters or digits, then two numeric check digits. Existing numeric CNPJs are
    // unchanged.
    assertThat(Cnpj.of("12.ABC.345/01DE-35").digits()).isEqualTo("12ABC34501DE35");
  }

  @Test
  @DisplayName("upper-cases letters, so the same alphanumeric CNPJ is one value however typed")
  void lettersAreCaseInsensitive() {
    assertThat(Cnpj.of("12.abc.345/01de-35")).isEqualTo(Cnpj.of("12ABC34501DE35"));
  }

  @Test
  @DisplayName("rejects junk around the number instead of quietly stripping it")
  void rejectsJunk() {
    assertThatIllegalArgumentException().isThrownBy(() -> Cnpj.of("abc 44935278000126 xyz"));
    assertThatIllegalArgumentException().isThrownBy(() -> Cnpj.of("44935278000126#"));
  }

  @Test
  @DisplayName("the check digits stay numeric in the alphanumeric format")
  void checkDigitsAreNumeric() {
    assertThatIllegalArgumentException().isThrownBy(() -> Cnpj.of("12ABC34501DE3X"));
  }

  @Test
  @DisplayName("rejects anything that is not fourteen digits")
  void rejectsWrongLength() {
    assertThatIllegalArgumentException().isThrownBy(() -> Cnpj.of("4493527800012"));
    assertThatIllegalArgumentException().isThrownBy(() -> Cnpj.of("449352780001267"));
  }
}
