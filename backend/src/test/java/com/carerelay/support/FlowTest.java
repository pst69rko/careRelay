package com.carerelay.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.carerelay.booking.ReservationExpirer;
import com.carerelay.delivery.OutboxDispatcher;
import com.carerelay.waitlist.VacancyService;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Integration tests of whole flows (Weeks 2-4). Workers are switched off in tests
 * ({@code carerelay.workers-enabled=false}); a test moves the clock and then runs a worker by hand, so every
 * deadline is exact and repeatable.
 */
public abstract class FlowTest extends IntegrationTest {
    @Autowired protected OutboxDispatcher dispatcher;
    @Autowired protected ReservationExpirer expirer;
    @Autowired protected VacancyService vacancies;

    protected Fixtures.Clinic c;
    protected Fixtures.Account admin;
    protected Fixtures.Account rao;

    /** A clinic with one admin and Dr Rao. */
    protected void baseClinic() {
        c = fx.clinic();
        admin = fx.admin(c, "reception");
        rao = fx.doctor(c, "rao", "Dr Rao");
    }

    protected UUID slot(Instant start) {
        return fx.slot(c, rao.profileId(), start, start.plusSeconds(1800), "AVAILABLE");
    }

    protected MvcResult call(Auth auth, MockHttpServletRequestBuilder b, String key, String json) throws Exception {
        b = b.with(auth);
        if (key != null) b = b.header("Idempotency-Key", key);
        if (json != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(b).andReturn();
    }

    protected MvcResult postJson(Auth auth, String url, String key, String json) throws Exception {
        return call(auth, post(url), key, json);
    }

    protected MvcResult getJson(Auth auth, String url) throws Exception {
        return call(auth, get(url), null, null);
    }

    protected static int status(MvcResult r) {
        return r.getResponse().getStatus();
    }

    protected static String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString();
    }

    protected static <T> T read(MvcResult r, String path) throws Exception {
        return JsonPath.read(body(r), path);
    }

    protected static UUID uuid(MvcResult r, String path) throws Exception {
        return UUID.fromString(read(r, path));
    }

    protected static String key() {
        return UUID.randomUUID().toString();
    }

    /** Hold + confirm, as the patient (or as staff for patientId). Returns the new visit id. */
    protected UUID book(Auth auth, UUID slotId, UUID patientId) throws Exception {
        String extra = patientId == null ? "" : ",\"patientId\":\"%s\"".formatted(patientId);
        MvcResult hold = postJson(auth, "/api/v1/holds", key(), "{\"slotId\":\"%s\"%s}".formatted(slotId, extra));
        if (status(hold) != 201) throw new AssertionError("hold " + status(hold) + " " + body(hold));
        MvcResult ok = postJson(auth, "/api/v1/holds/" + uuid(hold, "$.holdId") + "/confirm", key(), null);
        if (status(ok) != 201) throw new AssertionError("confirm " + status(ok) + " " + body(ok));
        return uuid(ok, "$.appointmentId");
    }

    protected String slotStatus(UUID slotId) {
        return jdbc.sql("SELECT status FROM slot WHERE id = ?").param(slotId).query(String.class).single();
    }

    protected String visitStatus(UUID visitId) {
        return jdbc.sql("SELECT status FROM appointment WHERE id = ?").param(visitId).query(String.class).single();
    }

    protected long count(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(Long.class).single();
    }

    /** Spec 14.2: the cross-table diagnostic must return zero rows. */
    protected void assertIntegrity(Auth adminAuth) throws Exception {
        MvcResult r = getJson(adminAuth, "/api/v1/admin/diagnostics/integrity");
        if (status(r) != 200) throw new AssertionError("integrity " + status(r) + " " + body(r));
        Integer rows = read(r, "$.violations.length()");
        if (rows != 0) throw new AssertionError("integrity violations: " + body(r));
    }
}
