package com.carerelay.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base for integration tests: real PostgreSQL 17 in Testcontainers with the real Flyway migrations, a settable
 * clock (fixed at 10:00 IST on Thursday 10 June 2027, spec section 19) and MockMvc with real sessions.
 * Each test builds its own clinic (workspace), so tests never see each other's data.
 */
@SpringBootTest(properties = {"carerelay.generator-cron=-", "spring.main.lazy-initialization=false"})
@AutoConfigureMockMvc
@Import(IntegrationTest.Config.class)
public abstract class IntegrationTest {
    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    public static final Instant T0 = LocalDateTime.of(2027, 6, 10, 10, 0).atZone(IST).toInstant();

    @SuppressWarnings("resource")
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(T0);
        }

        @Bean
        Fixtures fixtures(JdbcClient jdbc, org.springframework.security.crypto.password.PasswordEncoder encoder) {
            return new Fixtures(jdbc, encoder);
        }
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected MutableClock clock;
    @Autowired protected Fixtures fx;
    @Autowired protected Clock injectedClock;

    @BeforeEach
    void resetClock() {
        clock.set(T0);
    }

    public static Instant ist(int y, int m, int d, int h, int min) {
        return LocalDateTime.of(y, m, d, h, min).atZone(IST).toInstant();
    }

    /** Signs in through the real endpoint and returns the session cookie. */
    protected Cookie login(UUID clinicId, String login) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\":\"%s\",\"password\":\"%s\",\"clinicId\":\"%s\"}"
                                .formatted(login, Fixtures.PASSWORD, clinicId)))
                .andReturn();
        if (r.getResponse().getStatus() != 200) {
            throw new AssertionError("login failed: " + r.getResponse().getStatus() + " "
                    + r.getResponse().getContentAsString());
        }
        Cookie c = r.getResponse().getCookie("SESSION");
        if (c == null) throw new AssertionError("no SESSION cookie");
        return c;
    }

    /** Adds the session cookie and a valid CSRF token, as the browser would. */
    protected static MockHttpServletRequestBuilder as(Cookie session, MockHttpServletRequestBuilder b) {
        return b.cookie(session).with(csrf());
    }
}
