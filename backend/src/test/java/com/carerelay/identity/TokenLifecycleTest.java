package com.carerelay.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.carerelay.support.Fixtures;
import com.carerelay.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Access and refresh token lifecycle: claims, expiry, rotation, reuse detection, CSRF on the cookie endpoint,
 * and the public key set.
 */
class TokenLifecycleTest extends IntegrationTest {
    Fixtures.Clinic clinic;
    Fixtures.Account patient;

    @BeforeEach
    void setUp() {
        clinic = fx.clinic();
        patient = fx.patient(clinic, "P001");
    }

    MvcResult refresh(Cookie cookie) throws Exception {
        return mvc.perform(post("/api/v1/session/refresh").cookie(cookie).with(csrf())).andReturn();
    }

    @Test
    void accessTokenCarriesTheActorAndExpiresAfterFifteenMinutes() throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/session").with(csrf()).contentType("application/json")
                        .content("{\"login\":\"P001\",\"password\":\"%s\",\"clinicId\":\"%s\"}"
                                .formatted(Fixtures.PASSWORD, clinic.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.me.role").value("PATIENT"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
        String setCookie = r.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie).contains("CR_REFRESH=", "HttpOnly", "SameSite=Strict", "Path=/api/v1/session");

        Auth auth = auth(r);
        String payload = new String(Base64.getUrlDecoder().decode(auth.accessToken().split("\\.")[1]),
                StandardCharsets.UTF_8);
        assertThat(JsonPath.<String>read(payload, "$.sub")).isEqualTo(patient.userId().toString());
        assertThat(JsonPath.<String>read(payload, "$.clinic_id")).isEqualTo(clinic.id().toString());
        assertThat(JsonPath.<String>read(payload, "$.patient_id")).isEqualTo(patient.profileId().toString());
        assertThat(JsonPath.<String>read(payload, "$.iss")).isEqualTo("carerelay");

        clock.advance(Duration.ofMinutes(14));
        mvc.perform(get("/api/v1/me").with(auth)).andExpect(status().isOk());
        clock.advance(Duration.ofMinutes(2)); // 16 minutes: past expiry and the 30-second skew allowance
        mvc.perform(get("/api/v1/me").with(auth)).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"));
    }

    @Test
    void refreshRotatesTheTokenAndKeepsTheSession() throws Exception {
        Auth first = login(clinic.id(), "P001");
        clock.advance(Duration.ofMinutes(16));

        MvcResult r = refresh(first.refreshCookie());
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        Auth second = auth(r);
        assertThat(second.refreshCookie().getValue()).isNotEqualTo(first.refreshCookie().getValue());
        mvc.perform(get("/api/v1/me").with(second)).andExpect(status().isOk());

        assertThat(jdbc.sql("SELECT count(DISTINCT session_id) FROM refresh_token t JOIN auth_session s "
                + "ON s.id = t.session_id WHERE s.user_id = ?").param(patient.userId()).query(Long.class).single())
                .isEqualTo(1L);
        assertThat(jdbc.sql("SELECT count(*) FROM refresh_token WHERE token_hash = ?")
                .param(first.refreshCookie().getValue()).query(Long.class).single())
                .as("only the hash is stored").isZero();
    }

    @Test
    void reusingAnOldRefreshTokenRevokesTheWholeSession() throws Exception {
        Auth first = login(clinic.id(), "P001");
        Auth second = auth(refresh(first.refreshCookie()));

        clock.advance(Duration.ofMinutes(1)); // past the two-tab grace window
        MvcResult stolen = refresh(first.refreshCookie());
        assertThat(stolen.getResponse().getStatus()).isEqualTo(401);
        assertThat(stolen.getResponse().getHeader("Set-Cookie")).contains("Max-Age=0");

        // the legitimate holder is signed out too: both its access token and its newer refresh token fail
        mvc.perform(get("/api/v1/me").with(second)).andExpect(status().isUnauthorized());
        assertThat(refresh(second.refreshCookie()).getResponse().getStatus()).isEqualTo(401);
        assertThat(jdbc.sql("SELECT count(*) FROM decision_event WHERE event = 'REFRESH_TOKEN_REUSED' "
                + "AND actor_id = ?").param(patient.userId()).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    void aRaceBetweenTwoTabsDoesNotRevokeTheSession() throws Exception {
        Auth first = login(clinic.id(), "P001");
        Auth second = auth(refresh(first.refreshCookie()));
        assertThat(refresh(first.refreshCookie()).getResponse().getStatus()).isEqualTo(401); // within 10 s
        mvc.perform(get("/api/v1/me").with(second)).andExpect(status().isOk());
    }

    @Test
    void logoutMakesTheRefreshTokenUseless() throws Exception {
        Auth auth = login(clinic.id(), "P001");
        mvc.perform(delete("/api/v1/session").with(auth)).andExpect(status().isNoContent());
        assertThat(refresh(auth.refreshCookie()).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void refreshNeedsTheCsrfHeaderBecauseItUsesACookie() throws Exception {
        Auth auth = login(clinic.id(), "P001");
        mvc.perform(post("/api/v1/session/refresh").cookie(auth.refreshCookie())).andExpect(status().isForbidden());
    }

    @Test
    void aDisabledAccountCannotRefresh() throws Exception {
        Auth auth = login(clinic.id(), "P001");
        jdbc.sql("UPDATE user_account SET enabled = false WHERE id = ?").param(patient.userId()).update();
        assertThat(refresh(auth.refreshCookie()).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void publicKeysArePublishedWithoutThePrivatePart() throws Exception {
        String body = mvc.perform(get("/.well-known/jwks.json")).andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].kty").value("RSA"))
                .andExpect(jsonPath("$.keys[0].alg").value("RS256"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("\"d\"", "\"p\"", "\"q\"");
    }

    @Test
    void unknownRefreshTokenIsRejected() throws Exception {
        assertThat(refresh(new Cookie("CR_REFRESH", UUID.randomUUID().toString())).getResponse().getStatus())
                .isEqualTo(401);
    }
}
