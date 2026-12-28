package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.carerelay.support.Fixtures;
import com.carerelay.support.FlowTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/** T10: a clinic asks to join, the platform administrator decides, the hospital administrator signs in. */
class T10OnboardingTest extends FlowTest {
    Auth platform;
    String email;
    String name;

    @BeforeEach
    void platformAdmin() throws Exception {
        platform = auth(loginByEmail(fx.platformAdmin(), Fixtures.PASSWORD));
        email = "admin-" + UUID.randomUUID() + "@clinic.example";
        name = "Hillside " + UUID.randomUUID();
    }

    String form() {
        UUID ortho = jdbc.sql("SELECT id FROM specialty_catalogue WHERE name = 'Orthopedics'").query(UUID.class).single();
        return """
                {"kind":"HOSPITAL","name":"%s","registrationNumber":"MH-%s","addressLine":"5 Hill Road","city":"Pune",
                 "phone":"020 5550 7788","specialtyIds":["%s"],
                 "doctors":[{"name":"meera bhosale","registrationNumber":"MMC-18204"}],"adminName":"Test Admin","adminEmail":"%s",
                 "adminWhatsapp":"98765 43210"}""".formatted(name, name, ortho, email);
    }

    MvcResult open(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b, String json) throws Exception {
        if (json != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(b).andReturn();
    }

    MvcResult decide(UUID id, String decision, String note, int version) throws Exception {
        return postJson(platform, "/api/v1/platform/requests/" + id + "/decision", null,
                "{\"decision\":\"%s\",\"note\":\"%s\",\"version\":%d}".formatted(decision, note, version));
    }

    @Test
    void fromRequestToFirstSignIn() throws Exception {
        MvcResult sent = open(post("/api/v1/public/clinic-requests"), form());
        assertThat(status(sent)).as(body(sent)).isEqualTo(201);
        String token = read(sent, "$.token");
        UUID id = uuid(sent, "$.id");
        assertThat(count("SELECT count(*) FROM clinic_request WHERE link_hash = ?", token)).as("only the hash is stored").isZero();

        // no password before approval; more information is asked for and given
        String link = "/api/v1/public/clinic-requests/" + token;
        assertThat(status(open(post(link + "/password"), "{\"password\":\"a-good-password\"}"))).isEqualTo(404);
        assertThat(status(decide(id, "ASK", "", 0))).as("a reason is needed").isEqualTo(422);
        assertThat(status(decide(id, "ASK", "Please check the registration number", 0))).isEqualTo(200);
        MvcResult seen = open(get(link), null);
        assertThat(ClinicFirst.<String>at(seen, "$.status")).isEqualTo("NEEDS_INFO");
        assertThat(ClinicFirst.<String>at(seen, "$.note")).contains("registration number");
        assertThat(status(open(put(link), form()))).isEqualTo(200);
        assertThat(status(decide(id, "APPROVE", "", 1))).as("decided on an old version").isEqualTo(412);
        MvcResult approved = decide(id, "APPROVE", "", 2);
        assertThat(status(approved)).as(body(approved)).isEqualTo(200);
        assertThat(status(decide(id, "REJECT", "too late", 3))).as("a decision is final").isEqualTo(409);

        // the administrator chooses a password once, and signs in with the email alone
        assertThat(status(loginByEmail(email, "a-good-password"))).isEqualTo(401);
        assertThat(status(open(post(link + "/password"), "{\"password\":\"a-good-password\"}"))).isEqualTo(200);
        assertThat(status(open(post(link + "/password"), "{\"password\":\"another-password\"}"))).isEqualTo(404);
        MvcResult in = loginByEmail(email.toUpperCase(), "a-good-password");
        assertThat(ClinicFirst.<String>at(in, "$.me.role")).isEqualTo("ADMIN");
        assertThat(ClinicFirst.<String>at(in, "$.me.clinicName")).isEqualTo(name);
        assertThat(body(getJson(auth(in), "/api/v1/specialties"))).contains("Orthopedics");

        // doctors of such a clinic need an email
        UUID spec = uuid(getJson(auth(in), "/api/v1/specialties"), "$[0].id");
        UUID loc = uuid(getJson(auth(in), "/api/v1/locations"), "$[0].id");
        String doctor = "{\"login\":\"%s\",\"password\":\"doctor-password\",\"displayName\":\"Dr Test\",\"specialtyId\":\"%s\",\"defaultLocationId\":\"%s\"}";
        assertThat(status(postJson(auth(in), "/api/v1/doctors", null, doctor.formatted("test", spec, loc)))).isEqualTo(422);
        assertThat(status(postJson(auth(in), "/api/v1/doctors", null, doctor.formatted("dr-" + email, spec, loc)))).isEqualTo(201);

        // suspending ends the session at once; resuming lets them back in
        UUID clinic = jdbc.sql("SELECT clinic_id FROM clinic_request WHERE id = ?").param(id).query(UUID.class).single();
        assertThat(status(postJson(platform, "/api/v1/platform/clinics/" + clinic + "/suspend", null, null))).isEqualTo(204);
        assertThat(status(getJson(auth(in), "/api/v1/me"))).isEqualTo(401);
        assertThat(ClinicFirst.<String>at(loginByEmail(email, "a-good-password"), "$.code")).isEqualTo("CLINIC_SUSPENDED");
        assertThat(status(postJson(platform, "/api/v1/platform/clinics/" + clinic + "/resume", null, null))).isEqualTo(204);
        assertThat(status(loginByEmail(email, "a-good-password"))).isEqualTo(200);

        // a new link lets a locked-out administrator choose again, and the old one is dead
        String fresh = read(postJson(platform, "/api/v1/platform/requests/" + id + "/link", null, null), "$.token");
        assertThat(status(open(get(link), null))).isEqualTo(404);
        assertThat(status(open(post("/api/v1/public/clinic-requests/" + fresh + "/password"), "{\"password\":\"third-password\"}")))
                .isEqualTo(200);
        assertThat(status(loginByEmail(email, "third-password"))).isEqualTo(200);
    }

    @Test
    void duplicatesAndExpiredLinks() throws Exception {
        MvcResult first = open(post("/api/v1/public/clinic-requests"), form());
        assertThat(status(open(post("/api/v1/public/clinic-requests"), form()))).as("one open request per email").isEqualTo(409);
        UUID id = uuid(first, "$.id");
        assertThat(status(decide(id, "REJECT", "Not a clinic", 0))).isEqualTo(200);
        assertThat(count("SELECT count(*) FROM clinic WHERE name = ?", name)).isZero();
        assertThat(status(open(post("/api/v1/public/clinic-requests"), form()))).as("may ask again after a no").isEqualTo(201);
        clock.set(T0.plusSeconds(31L * 24 * 3600));
        MvcResult late = open(get("/api/v1/public/clinic-requests/" + ClinicFirst.<String>at(first, "$.token")), null);
        assertThat(ClinicFirst.<String>at(late, "$.code")).isEqualTo("LINK_ENDED");
    }

    @Test
    void platformAndClinicStayApart() throws Exception {
        baseClinic();
        Auth desk = login(c.id(), "reception");
        assertThat(status(getJson(desk, "/api/v1/platform/requests"))).isEqualTo(403);
        assertThat(status(getJson(platform, "/api/v1/platform/clinics"))).isEqualTo(200);
        for (String url : new String[] {"/api/v1/admin/patients", "/api/v1/admin/bills", "/api/v1/admin/whatsapp/chats"}) {
            assertThat(status(getJson(platform, url))).as(url).isEqualTo(403);
        }
    }

    /** Typed reads, so that assertThat picks the right overload. */
    static final class ClinicFirst {
        static <T> T at(MvcResult r, String path) throws Exception {
            return FlowTest.read(r, path);
        }
    }

    @Test
    void aMultiSpecialtyHospitalArrivesWithItsDoctors() throws Exception {
        UUID ortho = specialty("Orthopedics");
        UUID skin = specialty("Dermatology");
        String doctors = "[{\"name\":\"Dr. Meera Bhosale\",\"registrationNumber\":\"MMC-1\",\"specialtyId\":\"%s\"},"
                + "{\"name\":\"imran  qureshi\",\"registrationNumber\":\"MMC-2\",\"specialtyId\":\"%s\"}]";
        assertThat(status(open(post("/api/v1/public/clinic-requests"), hospital(ortho, skin, "[]"))))
                .as("at least one doctor").isEqualTo(422);
        MvcResult wrong = open(post("/api/v1/public/clinic-requests"),
                hospital(ortho, skin, doctors.formatted(ortho, specialty("Cardiology"))));
        assertThat(body(wrong)).contains("doctors[1].specialtyId");

        MvcResult sent = open(post("/api/v1/public/clinic-requests"), hospital(ortho, skin, doctors.formatted(ortho, skin)));
        assertThat(status(sent)).as(body(sent)).isEqualTo(201);
        UUID id = uuid(sent, "$.id");
        MvcResult review = getJson(platform, "/api/v1/platform/requests/" + id);
        assertThat((String) read(review, "$.form.doctors[1].name")).isEqualTo("Dr imran qureshi");
        UUID clinic = uuid(decide(id, "APPROVE", "", 0), "$.clinicId");

        String token = read(sent, "$.token");
        open(post("/api/v1/public/clinic-requests/" + token + "/password"), "{\"password\":\"a-good-password\"}");
        Auth admin = auth(loginByEmail(email, "a-good-password"));
        MvcResult list = getJson(admin, "/api/v1/doctors");
        assertThat((Integer) read(list, "$.length()")).isEqualTo(2);
        assertThat((String) read(list, "$[0].specialty")).isEqualTo("Orthopedics");
        assertThat((Boolean) read(list, "$[0].hasSignIn")).isFalse();

        // the doctor gets a sign-in later, once
        String url = "/api/v1/doctors/" + read(list, "$[0].id") + "/sign-in";
        String login = "{\"login\":\"doc-%s\",\"password\":\"another-password\"}".formatted(email);
        assertThat(status(postJson(admin, url, null, login))).isEqualTo(200);
        assertThat(status(postJson(admin, url, null, login))).isEqualTo(409);
        assertThat(loginByEmail("doc-" + email, "another-password").getResponse().getStatus()).isEqualTo(200);
        assertThat(count("SELECT count(*) FROM doctor WHERE clinic_id = ? AND user_id IS NOT NULL", clinic)).isEqualTo(1);
    }

    @Test
    void aSmallClinicMayHaveNoSpecialty() throws Exception {
        String json = form().replaceAll("\"specialtyIds\":\\[[^]]*]", "\"specialtyIds\":[]").replace("HOSPITAL", "CLINIC");
        MvcResult sent = open(post("/api/v1/public/clinic-requests"), json);
        assertThat(status(sent)).as(body(sent)).isEqualTo(201);
        UUID clinic = uuid(decide(uuid(sent, "$.id"), "APPROVE", "", 0), "$.clinicId");
        assertThat(count("SELECT count(*) FROM doctor WHERE clinic_id = ? AND specialty_id IS NULL", clinic)).isEqualTo(1);
    }

    private UUID specialty(String name) {
        return jdbc.sql("SELECT id FROM specialty_catalogue WHERE name = ?").param(name).query(UUID.class).single();
    }

    private String hospital(UUID a, UUID b, String doctors) {
        return """
                {"kind":"MULTI_SPECIALTY","name":"%s","registrationNumber":"MH-%s","addressLine":"5 Hill Road","city":"Pune",
                 "phone":"020 5550 7788","specialtyIds":["%s","%s"],"doctors":%s,"adminName":"Test Admin","adminEmail":"%s",
                 "adminWhatsapp":"98765 43210"}""".formatted(name, name, a, b, doctors, email);
    }
}
