package io.github.furlanettoeduardo.radar.api.web;

import io.github.furlanettoeduardo.radar.api.persistence.CompanyViews;
import io.github.furlanettoeduardo.radar.api.persistence.CompanyViews.CompanyView;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The operator's list of registered companies, the self-registered ones included. */
@RestController
public class CompanyDirectoryController {

  private static final int MAX_PAGE = 100;

  record Meta(int total, int limit, int offset) {}

  record Companies(List<CompanyView> data, Meta meta) {}

  private final CompanyViews companies;

  public CompanyDirectoryController(CompanyViews companies) {
    this.companies = companies;
  }

  @GetMapping("/api/v1/admin/companies")
  public Companies list(
      @RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") int offset) {
    if (limit < 1 || limit > MAX_PAGE || offset < 0) {
      throw new IllegalArgumentException(
          "limit must be 1 to " + MAX_PAGE + " and offset not negative");
    }
    CompanyViews.Page page = companies.list(limit, offset);
    return new Companies(page.companies(), new Meta(page.total(), limit, offset));
  }
}
