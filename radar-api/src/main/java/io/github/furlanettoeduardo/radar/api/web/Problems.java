package io.github.furlanettoeduardo.radar.api.web;

import io.github.furlanettoeduardo.radar.api.security.AccountConflictException;
import io.github.furlanettoeduardo.radar.api.security.TooManyAttemptsException;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Every error as an RFC 9457 problem, with a stable {@code code} a client can branch on.
 *
 * <p>Domain validation is the request validation: a record that refuses a blank keyword or an
 * upside down value range says why, and that message is what a client needs, so an {@link
 * IllegalArgumentException} from a domain constructor is a 400 with its message. Anything
 * unexpected is a 500 that says nothing about the inside of the service.
 */
@RestControllerAdvice
public class Problems extends ResponseEntityExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(Problems.class);

  static ProblemDetail problem(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setType(URI.create("about:blank"));
    problem.setProperty("code", code);
    return problem;
  }

  @ExceptionHandler(NotFoundException.class)
  ProblemDetail notFound(NotFoundException missing) {
    return problem(HttpStatus.NOT_FOUND, "not_found", missing.getMessage());
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail invalid(IllegalArgumentException refused) {
    return problem(HttpStatus.BAD_REQUEST, "invalid_request", refused.getMessage());
  }

  /**
   * A field a record requires was missing. The message is fixed: a JDK message for a null would
   * name variables and methods inside the service.
   */
  @ExceptionHandler(NullPointerException.class)
  ProblemDetail missing(NullPointerException absent) {
    return problem(HttpStatus.BAD_REQUEST, "invalid_request", "a required field is missing");
  }

  @ExceptionHandler(LimitReachedException.class)
  ProblemDetail limit(LimitReachedException reached) {
    return problem(HttpStatus.CONFLICT, "limit_reached", reached.getMessage());
  }

  @ExceptionHandler(AccountConflictException.class)
  ProblemDetail taken(AccountConflictException conflict) {
    return problem(HttpStatus.CONFLICT, conflict.code(), conflict.getMessage());
  }

  @ExceptionHandler(AuthController.BadCredentialsException.class)
  ProblemDetail badCredentials(AuthController.BadCredentialsException refused) {
    return problem(HttpStatus.UNAUTHORIZED, "bad_credentials", refused.getMessage());
  }

  @ExceptionHandler(AuthController.NotAllowedException.class)
  ProblemDetail notAllowed(AuthController.NotAllowedException refused) {
    return problem(HttpStatus.FORBIDDEN, refused.code(), refused.getMessage());
  }

  @ExceptionHandler(TooManyAttemptsException.class)
  ResponseEntity<ProblemDetail> tooMany(TooManyAttemptsException blocked) {
    long seconds = Math.max(1, blocked.retryAfter().toSeconds());
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
        .body(problem(HttpStatus.TOO_MANY_REQUESTS, "too_many_attempts", blocked.getMessage()));
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ProblemDetail malformedPath(MethodArgumentTypeMismatchException mismatch) {
    return problem(
        HttpStatus.BAD_REQUEST, "invalid_request", "'" + mismatch.getName() + "' is malformed");
  }

  @ExceptionHandler(DuplicateKeyException.class)
  ProblemDetail conflict(DuplicateKeyException duplicate) {
    return problem(HttpStatus.CONFLICT, "conflict", "that resource already exists");
  }

  @ExceptionHandler(RuntimeException.class)
  ProblemDetail unexpected(RuntimeException failure) {
    LOG.error("an API request failed unexpectedly", failure);
    return problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal_error", "something went wrong");
  }
}
