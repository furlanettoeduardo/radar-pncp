package io.github.furlanettoeduardo.radar.api.web;

import io.github.furlanettoeduardo.radar.api.security.ApiKeyFilter;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import jakarta.servlet.http.HttpServletRequest;

/** The company the filter recognised for this request. */
final class Caller {

  private Caller() {}

  static CompanyId of(HttpServletRequest request) {
    Object caller = request.getAttribute(ApiKeyFilter.CALLER);
    if (!(caller instanceof CompanyId company)) {
      // The filter runs before every /api/ request, so reaching here is a wiring fault.
      throw new IllegalStateException("no authenticated company on an /api/ request");
    }
    return company;
  }
}
