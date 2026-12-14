package io.github.furlanettoeduardo.radar.api.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.furlanettoeduardo.radar.api.notification.NotificationSettings;
import io.github.furlanettoeduardo.radar.api.security.ApiKeyFilter;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.notification.EmailAddress;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** A company sets, reads and clears the address its digests go to. Its own, and nobody else's. */
class NotificationControllerTest {

  private static final CompanyId ME = new CompanyId(UUID.randomUUID());

  private final InMemorySettings settings = new InMemorySettings();
  private final MockMvc mvc =
      MockMvcBuilders.standaloneSetup(new NotificationController(settings))
          .setControllerAdvice(new Problems())
          .build();

  private static MockHttpServletRequestBuilder as(
      CompanyId caller, MockHttpServletRequestBuilder request) {
    return request.requestAttr(ApiKeyFilter.CALLER, caller).contentType(MediaType.APPLICATION_JSON);
  }

  @Test
  @DisplayName("without an address, the email is null")
  void noAddress() throws Exception {
    settings.known.put(ME, Optional.empty());

    mvc.perform(as(ME, get("/api/v1/company/notifications")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").isEmpty());
  }

  @Test
  @DisplayName("an address is set, stripped, and read back")
  void setsAnAddress() throws Exception {
    settings.known.put(ME, Optional.empty());

    mvc.perform(
            as(ME, put("/api/v1/company/notifications"))
                .content("{\"email\": \" compras@empresa.com.br \"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value("compras@empresa.com.br"));
    mvc.perform(as(ME, get("/api/v1/company/notifications")))
        .andExpect(jsonPath("$.email").value("compras@empresa.com.br"));
  }

  @Test
  @DisplayName("null or blank clears the address, which is how a company stops the emails")
  void clearsTheAddress() throws Exception {
    settings.known.put(ME, Optional.of(new EmailAddress("compras@empresa.com.br")));

    mvc.perform(as(ME, put("/api/v1/company/notifications")).content("{\"email\": null}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").isEmpty());
    settings.known.put(ME, Optional.of(new EmailAddress("compras@empresa.com.br")));
    mvc.perform(as(ME, put("/api/v1/company/notifications")).content("{\"email\": \"  \"}"))
        .andExpect(jsonPath("$.email").isEmpty());
  }

  @Test
  @DisplayName("something that is not an address is refused")
  void refusesMalformed() throws Exception {
    settings.known.put(ME, Optional.empty());

    mvc.perform(as(ME, put("/api/v1/company/notifications")).content("{\"email\": \"sem-arroba\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_request"));
  }

  @Test
  @DisplayName("a company that no longer exists is not found")
  void unknownCompany() throws Exception {
    mvc.perform(as(ME, get("/api/v1/company/notifications"))).andExpect(status().isNotFound());
    mvc.perform(
            as(ME, put("/api/v1/company/notifications"))
                .content("{\"email\": \"compras@empresa.com.br\"}"))
        .andExpect(status().isNotFound());
  }

  private static final class InMemorySettings implements NotificationSettings {
    private final Map<CompanyId, Optional<EmailAddress>> known = new HashMap<>();

    @Override
    public Optional<Settings> find(CompanyId company) {
      return Optional.ofNullable(known.get(company)).map(Settings::new);
    }

    @Override
    public boolean setAddress(CompanyId company, Optional<EmailAddress> address) {
      if (!known.containsKey(company)) {
        return false;
      }
      known.put(company, address);
      return true;
    }
  }
}
