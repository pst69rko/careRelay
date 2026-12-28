package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.carerelay.support.ClinicFirstTest;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MvcResult;

/** T12: the patient's record, bills, and the wall between clinics. */
class T12PatientsAndBillsTest extends ClinicFirstTest {

    @Test
    void onePersonOneRecordAndAFamilySharesANumber() throws Exception {
        String number = number();
        UUID asha = patient("Asha Test", number);
        assertThat(patient("asha  test", number.replace("+91", "+91 "))).isEqualTo(asha);
        assertThat(patient("Rohan Test", number)).isNotEqualTo(asha);
        assertThat(body(getJson(desk, "/api/v1/admin/patients?q=" + number.substring(5)))).contains("Asha Test", "Rohan Test");
        assertThat(status(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/v1/session").with(org.springframework.security.test.web.servlet.request
                        .SecurityMockMvcRequestPostProcessors.csrf()).contentType("application/json")
                .content("{\"login\":\"%s\",\"password\":\"!\",\"clinicId\":\"%s\"}".formatted(jdbc.sql("SELECT alias FROM patient WHERE id = ?")
                        .param(asha).query(String.class).single(), c.id()))).andReturn()))
                .as("a patient added by the clinic cannot sign in").isEqualTo(401);

        // a new number starts without the old consent
        MvcResult moved = call(desk, put("/api/v1/admin/patients/" + asha), null, patientJson("Asha Test", number(), false));
        assertThat(ClinicRead.<String>at(moved, "$.messages")).isEqualTo("OFF");
    }

    @Test
    void historyShowsPurposeToTheRightPeopleOnly() throws Exception {
        UUID asha = patient("Asha Test", number());
        bookFor(slot(ist(2027, 6, 11, 12, 0)), asha, "Knee pain");
        assertThat(body(getJson(desk, "/api/v1/patients/" + asha + "/record"))).contains("Knee pain");
        assertThat(body(getJson(login(c.id(), "rao"), "/api/v1/patients/" + asha + "/record"))).contains("Knee pain");
        fx.doctor(c, "iyer", "Dr Iyer");
        assertThat(status(getJson(login(c.id(), "iyer"), "/api/v1/patients/" + asha + "/record"))).isEqualTo(404);
        assertThat(status(getJson(login(c.id(), "rao"), "/api/v1/admin/bills?patientId=" + asha))).isEqualTo(403);
        assertThat(count("SELECT count(*) FROM decision_event WHERE event = 'PATIENT_RECORD_VIEWED' AND subject_patient_id = ?",
                asha)).isEqualTo(2);
    }

    @Test
    void billFromFirstPaymentToPaidInFull() throws Exception {
        UUID asha = patient("Asha Test", number());
        UUID visit = uuid(bookFor(slot(ist(2027, 6, 11, 12, 0)), asha, "Knee pain"), "$.appointmentId");
        String bill = "{\"visitId\":\"%s\",\"items\":[{\"description\":\"Consultation\",\"quantity\":1,\"unitPrice\":500.10},"
                + "{\"description\":\"Dressing\",\"quantity\":3,\"unitPrice\":0.10}]}";
        MvcResult made = postJson(desk, "/api/v1/admin/bills", key(), bill.formatted(visit));
        assertThat(status(made)).as(body(made)).isEqualTo(201);
        assertThat(body(made)).contains("\"number\":\"B-0001\"", "\"total\":500.40", "\"status\":\"UNPAID\"");
        assertThat(status(postJson(desk, "/api/v1/admin/bills", key(), bill.formatted(visit)))).as("one live bill").isEqualTo(409);

        String url = "/api/v1/admin/bills/" + uuid(made, "$.id");
        String key = key();
        String pay = "{\"amount\":200,\"method\":\"UPI\"}";
        assertThat(body(postJson(desk, url + "/payments", key, pay))).contains("PART_PAID", "\"due\":300.40");
        assertThat(body(postJson(desk, url + "/payments", key, pay))).as("double click").contains("\"due\":300.4");
        assertThat(ClinicRead.<String>at(postJson(desk, url + "/payments", key(), "{\"amount\":300.41,\"method\":\"CASH\"}"), "$.code"))
                .isEqualTo("OVERPAID");
        // two people take the last payment at the same moment: only one is recorded
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> last = () -> status(postJson(desk, url + "/payments", key(), "{\"amount\":300.40,\"method\":\"CASH\"}"));
            var results = pool.invokeAll(java.util.List.of(last, last));
            assertThat(java.util.List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(body(getJson(desk, url.substring(0, url.lastIndexOf('/')) + "?patientId=" + asha))).contains("\"PAID\"");

        assertThat(body(postJson(desk, url + "/cancel", key(), "{\"reason\":\"Wrong visit\"}"))).contains("CANCELLED");
        assertThat(ClinicRead.<String>at(postJson(desk, url + "/payments", key(), pay), "$.code")).isEqualTo("BILL_CLOSED");
        assertThat(body(postJson(desk, "/api/v1/admin/bills", key(), bill.formatted(visit)))).contains("B-0002");
    }

    /** ADR 0010: even a query without any clinic filter returns only the signed-in clinic's rows. */
    @Test
    void theDatabaseItselfKeepsClinicsApart() throws Exception {
        patient("Ours Test", number());
        var other = fx.clinic();
        fx.patient(other, "THEIRS");
        long all = count("SELECT count(*) FROM patient");
        var actor = new com.carerelay.common.security.Actor(admin.userId(), c.id(), com.carerelay.common.security.Role.ADMIN,
                "reception", null, null);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new org.springframework.security.authentication.TestingAuthenticationToken(actor, null));
        SecurityContextHolder.setContext(context);
        try {
            assertThat(count("SELECT count(*) FROM patient")).isEqualTo(1).isLessThan(all);
            assertThat(jdbc.sql("UPDATE patient SET full_name = 'x' WHERE alias = 'THEIRS' AND clinic_id = ?").param(other.id())
                    .update()).isZero();
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(count("SELECT count(*) FROM patient")).as("the pooled connection was cleaned").isEqualTo(all);
    }

    static final class ClinicRead {
        static <T> T at(MvcResult r, String path) throws Exception {
            return com.carerelay.support.FlowTest.read(r, path);
        }
    }
}
