package io.github.furlanettoeduardo.radar.api.security;

/** Something an account needs to itself, an email or a CNPJ, already belongs to another. */
public final class AccountConflictException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final String code;

  private AccountConflictException(String code, String message) {
    super(message);
    this.code = code;
  }

  static AccountConflictException emailTaken() {
    return new AccountConflictException("email_taken", "that email already has an account");
  }

  static AccountConflictException cnpjTaken() {
    return new AccountConflictException("cnpj_taken", "that CNPJ is already registered");
  }

  /** The problem's stable code. */
  public String code() {
    return code;
  }
}
