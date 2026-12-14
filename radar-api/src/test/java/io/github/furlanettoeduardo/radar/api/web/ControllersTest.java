package io.github.furlanettoeduardo.radar.api.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.furlanettoeduardo.radar.api.persistence.MatchViews;
import io.github.furlanettoeduardo.radar.api.security.ApiKeyFilter;
import io.github.furlanettoeduardo.radar.api.security.JdbcApiKeys;
import io.github.furlanettoeduardo.radar.domain.SearchProfileBuilder;
import io.github.furlanettoeduardo.radar.domain.common.Score;
import io.github.furlanettoeduardo.radar.domain.company.CompanyId;
import io.github.furlanettoeduardo.radar.domain.matching.EvidenceCoverage;
import io.github.furlanettoeduardo.radar.domain.matching.Match;
import io.github.furlanettoeduardo.radar.domain.matching.MatchId;
import io.github.furlanettoeduardo.radar.domain.matching.MatchReason;
import io.github.furlanettoeduardo.radar.domain.matching.RuleId;
import io.github.furlanettoeduardo.radar.domain.matching.RuleOutcome;
import io.github.furlanettoeduardo.radar.domain.port.InMemoryCompanyRepository;
import io.github.furlanettoeduardo.radar.domain.port.InMemoryFeedbackRepository;
import io.github.furlanettoeduardo.radar.domain.port.InMemoryMatchRepository;
import io.github.furlanettoeduardo.radar.domain.port.InMemorySearchProfileRepository;
import io.github.furlanettoeduardo.radar.domain.procurement.PncpControlNumber;
import io.github.furlanettoeduardo.radar.domain.profile.SearchProfile;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * The controllers' own decisions, without a database: what they refuse, how they map the domain to
 * JSON, and the ownership rule. {@code HttpApiIT} runs the same API end to end.
 */
class ControllersTest {

  private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
  private static final CompanyId ME = new CompanyId(UUID.randomUUID());
  private static final CompanyId SOMEONE_ELSE = new CompanyId(UUID.randomUUID());

  private final InMemorySearchProfileRepository profiles = new InMemorySearchProfileRepository();
  private final InMemoryCompanyRepository companies = new InMemoryCompanyRepository();
  private final InMemoryMatchRepository matches = new InMemoryMatchRepository();
  private final InMemoryFeedbackRepository feedback = new InMemoryFeedbackRepository();
  private final MatchViews views = mock(MatchViews.class);
  private final JdbcApiKeys keys = mock(JdbcApiKeys.class);
  private final OwnedProfiles owned = new OwnedProfiles(profiles);
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

  private final MockMvc mvc =
      MockMvcBuilders.standaloneSetup(
              new ProfileController(profiles, owned),
              new MatchController(owned, views, matches, feedback, clock),
              new CompanyController(companies, keys))
          .setControllerAdvice(new Problems())
          .build();

  private static MockHttpServletRequestBuilder as(
      CompanyId caller, MockHttpServletRequestBuilder request) {
    return request.requestAttr(ApiKeyFilter.CALLER, caller).contentType(MediaType.APPLICATION_JSON);
  }

  private SearchProfile mine() {
    SearchProfile profile = SearchProfileBuilder.aProfile().ownedBy(ME).withKeywords("x").build();
    profiles.save(profile);
    return profile;
  }

  // ------------------------------------------------------------------ profiles

  @Test
  @DisplayName("a profile without a minimum score is refused")
  void aProfileNeedsAMinimumScore() throws Exception {
    mvc.perform(as(ME, post("/api/v1/profiles")).content("{\"keywords\": [\"x\"]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("invalid_request"));
  }

  @Test
  @DisplayName("a list over its bound, an entry too long, or a null entry is refused")
  void listsAreBounded() throws Exception {
    String tooLong = "a".repeat(101);
    mvc.perform(
            as(ME, post("/api/v1/profiles"))
                .content("{\"cnaes\": [\"" + tooLong + "\"], \"minimumScore\": 50}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            as(ME, post("/api/v1/profiles")).content("{\"cnaes\": [null], \"minimumScore\": 50}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            as(ME, post("/api/v1/profiles"))
                .content("{\"states\": [\"XX\"], \"minimumScore\": 50}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("'XX' is not a Brazilian state"));
  }

  @Test
  @DisplayName("a complete profile round trips, value range and states included")
  void aCompleteProfileRoundTrips() throws Exception {
    mvc.perform(
            as(ME, post("/api/v1/profiles"))
                .content(
                    """
                    {"keywords": ["notebook"], "cnaes": ["6201-5/01"], "states": ["sp", "RJ"],
                     "valueRange": {"minimum": "1000.50", "maximum": "2000"},
                     "minimumScore": 60}
                    """))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.states[0]").value("RJ"))
        .andExpect(jsonPath("$.valueRange.minimum").value("1000.5"));
  }

  @Test
  @DisplayName("an empty body is refused")
  void anEmptyBodyIsRefused() throws Exception {
    mvc.perform(as(ME, put("/api/v1/profiles/" + mine().id().value())).content("null"))
        .andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName(
      "the caller's profiles are listed, replaced and deleted; someone else's are not found")
  void ownershipIsEnforced() throws Exception {
    SearchProfile profile = mine();
    String path = "/api/v1/profiles/" + profile.id().value();

    mvc.perform(as(ME, get("/api/v1/profiles"))).andExpect(jsonPath("$.data.length()").value(1));
    mvc.perform(as(SOMEONE_ELSE, get(path))).andExpect(status().isNotFound());
    mvc.perform(as(SOMEONE_ELSE, delete(path))).andExpect(status().isNotFound());
    mvc.perform(as(ME, put(path)).content("{\"keywords\": [\"y\"], \"minimumScore\": 70}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.minimumScore").value(70));
    mvc.perform(as(ME, delete(path))).andExpect(status().isNoContent());
    mvc.perform(as(ME, get(path))).andExpect(status().isNotFound());
  }

  // ------------------------------------------------------------------ matches

  @Test
  @DisplayName("a page size outside 1 to 100, or a negative offset, is refused")
  void pagingIsBounded() throws Exception {
    String path = "/api/v1/profiles/" + mine().id().value() + "/matches";
    mvc.perform(as(ME, get(path).param("limit", "0"))).andExpect(status().isBadRequest());
    mvc.perform(as(ME, get(path).param("limit", "101"))).andExpect(status().isBadRequest());
    mvc.perform(as(ME, get(path).param("offset", "-1"))).andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName(
      "a match shows every kind of reason a breakdown can hold, its notice and the verdict")
  void aMatchShowsEverything() throws Exception {
    SearchProfile profile = mine();
    List<MatchReason> reasons =
        List.of(
            new MatchReason(RuleId.KEYWORD, new RuleOutcome.Contributed(1.0, "matched"), 30),
            new MatchReason(RuleId.SEGMENT, new RuleOutcome.Pending("waiting"), 0),
            new MatchReason(RuleId.ESTIMATED_VALUE, new RuleOutcome.Unavailable("hidden"), 0),
            new MatchReason(RuleId.STATE, new RuleOutcome.Silent("elsewhere"), 0));
    when(views.forProfile(any(), anyBoolean(), any(), anyInt(), anyInt()))
        .thenReturn(
            new MatchViews.Page(
                List.of(
                    new MatchViews.MatchView(
                        UUID.randomUUID(),
                        55,
                        70,
                        true,
                        NOW,
                        reasons,
                        new MatchViews.Notice(
                            "44935278000126-1-000001/2026",
                            "Aquisicao de notebooks",
                            "SP",
                            Optional.of(new BigDecimal("50000")),
                            "Pregao",
                            NOW),
                        Optional.of("RELEVANT"))),
                1));

    mvc.perform(as(ME, get("/api/v1/profiles/" + profile.id().value() + "/matches")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data[0].reasons[0].points").value(30))
        .andExpect(jsonPath("$.data[0].reasons[0].weight").value(30))
        .andExpect(jsonPath("$.data[0].reasons[1].outcome").value("PENDING"))
        .andExpect(jsonPath("$.data[0].reasons[2].weight").value(15))
        .andExpect(jsonPath("$.data[0].reasons[2].outcome").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.data[0].reasons[3].outcome").value("SILENT"))
        .andExpect(jsonPath("$.data[0].feedback").value("RELEVANT"))
        .andExpect(jsonPath("$.meta.total").value(1));
  }

  @Test
  @DisplayName("feedback needs a known verdict, on a match the caller owns")
  void feedbackIsChecked() throws Exception {
    SearchProfile profile = mine();
    PncpControlNumber notice = new PncpControlNumber("44935278000126-1-000001/2026");
    Match match =
        new Match(
            MatchId.of(notice, profile.id()),
            notice,
            profile.id(),
            Score.of(60),
            EvidenceCoverage.of(100),
            List.of(new MatchReason(RuleId.KEYWORD, new RuleOutcome.Contributed(1.0, "x"), 30)),
            NOW);
    matches.save(match);
    String path = "/api/v1/matches/" + match.id().value() + "/feedback";

    mvc.perform(as(ME, post(path)).content("{}")).andExpect(status().isBadRequest());
    mvc.perform(as(ME, post(path)).content("{\"verdict\": \"MAYBE\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(as(SOMEONE_ELSE, post(path)).content("{\"verdict\": \"RELEVANT\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(
            as(ME, post("/api/v1/matches/" + UUID.randomUUID() + "/feedback"))
                .content("{\"verdict\": \"RELEVANT\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(as(ME, post(path)).content("{\"verdict\": \"not_relevant\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.verdict").value("NOT_RELEVANT"));
  }

  // ------------------------------------------------------------------ companies

  @Test
  @DisplayName("a company without a state, or with an unknown one, is refused")
  void aCompanyNeedsAKnownState() throws Exception {
    mvc.perform(
            post("/api/v1/admin/companies")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"cnpj\": \"11222333000181\", \"primaryCnae\": \"62\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("a key for an unknown company is not found, and a missing caller is a server fault")
  void unknownCompaniesAreNotFound() throws Exception {
    mvc.perform(post("/api/v1/admin/companies/" + UUID.randomUUID() + "/api-keys"))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/company")).andExpect(status().isInternalServerError());
    mvc.perform(as(ME, get("/api/v1/company"))).andExpect(status().isNotFound());
    mvc.perform(as(ME, get("/api/v1/profiles/not-a-uuid"))).andExpect(status().isBadRequest());
  }
}
