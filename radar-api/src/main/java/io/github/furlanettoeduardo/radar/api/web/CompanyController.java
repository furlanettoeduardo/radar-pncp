package io.github.furlanettoeduardo.radar.api.web;

import io.github.furlanettoeduardo.radar.api.security.JdbcApiKeys;
import io.github.furlanettoeduardo.radar.domain.common.BrazilianState;
import io.github.furlanettoeduardo.radar.domain.company.Cnae;
import io.github.furlanettoeduardo.radar.domain.company.Cnpj;
import io.github.furlanettoeduardo.radar.domain.company.Company;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.port.CompanyRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Companies. Registering one and issuing its keys is the operator's job, under {@code /admin/}
 * behind the operator token; reading itself is the company's.
 */
@RestController
public class CompanyController {

  record NewCompany(String cnpj, String primaryCnae, String state) {}

  record CompanyBody(UUID id, String cnpj, String primaryCnae, String state) {
    static CompanyBody of(Company company) {
      return new CompanyBody(
          company.id().value(),
          company.cnpj().digits(),
          company.primaryCnae().code(),
          company.state().name());
    }
  }

  record RegisteredCompany(UUID id, String cnpj, String primaryCnae, String state, String apiKey) {}

  record IssuedKey(String apiKey) {}

  private final CompanyRepository companies;
  private final JdbcApiKeys keys;

  public CompanyController(CompanyRepository companies, JdbcApiKeys keys) {
    this.companies = companies;
    this.keys = keys;
  }

  /** Registers a company and returns its first key. The key is shown here and never again. */
  @PostMapping("/api/v1/admin/companies")
  @Transactional
  public ResponseEntity<RegisteredCompany> register(@RequestBody NewCompany body) {
    if (body == null || body.state() == null) {
      throw new IllegalArgumentException("a company needs a cnpj, a primaryCnae and a state");
    }
    Company company =
        new Company(
            new CompanyId(UUID.randomUUID()),
            Cnpj.of(body.cnpj()),
            Cnae.of(body.primaryCnae()),
            state(body.state()));
    companies.save(company);
    String key = keys.issue(company.id());
    CompanyBody saved = CompanyBody.of(company);
    return ResponseEntity.created(URI.create("/api/v1/admin/companies/" + saved.id()))
        .body(
            new RegisteredCompany(
                saved.id(), saved.cnpj(), saved.primaryCnae(), saved.state(), key));
  }

  /** Issues a new key for a company, revoking the one it had. */
  @PostMapping("/api/v1/admin/companies/{id}/api-keys")
  public ResponseEntity<IssuedKey> rotate(@PathVariable UUID id) {
    CompanyId company = new CompanyId(id);
    if (companies.findById(company).isEmpty()) {
      throw new NotFoundException("company " + id);
    }
    return ResponseEntity.status(201).body(new IssuedKey(keys.issue(company)));
  }

  /** The calling company. */
  @GetMapping("/api/v1/company")
  public CompanyBody me(HttpServletRequest request) {
    CompanyId caller = Caller.of(request);
    return companies
        .findById(caller)
        .map(CompanyBody::of)
        .orElseThrow(() -> new NotFoundException("company " + caller.value()));
  }

  static BrazilianState state(String code) {
    if (code == null) {
      throw new IllegalArgumentException("a state must not be null");
    }
    try {
      return BrazilianState.valueOf(code.strip().toUpperCase(java.util.Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      throw new IllegalArgumentException("'" + code + "' is not a Brazilian state");
    }
  }
}
