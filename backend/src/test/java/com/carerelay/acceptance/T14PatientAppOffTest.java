package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.carerelay.support.ClinicFirstTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

/** T14: one setting turns the patient role off for go-live; the clinic keeps working and WhatsApp answers still count. */
@TestPropertySource(properties = "carerelay.features.patient-app=false")
class T14PatientAppOffTest extends ClinicFirstTest {

    @Test
    void patientsCannotRegisterOrSignInButTheClinicCarriesOn() throws Exception {
        fx.patient(c, "PX");
        assertThatThrownByLogin("PX");
        var r = mvc.perform(post("/api/v1/patients").contentType(MediaType.APPLICATION_JSON)
                .content("{\"alias\":\"newpatient\",\"password\":\"some-password\",\"clinicId\":\"%s\"}".formatted(c.id()))).andReturn();
        assertThat(body(r)).contains("PATIENT_APP_OFF");
        assertThat(body(mvc.perform(get("/api/v1/public/config")).andReturn())).contains("\"patientApp\":false");
        assertThat(status(mvc.perform(get("/api/v1/public/search")).andReturn())).as("Find a doctor has its own switch").isEqualTo(200);

        UUID visit = uuid(bookFor(slot(ist(2027, 6, 11, 12, 0)), patient("First Test", number()), "Fever"), "$.appointmentId");
        String number = number();
        UUID p = patient("Waiting Test", number);
        waitFor(p, "2027-06-10", "2027-06-20");
        cancel(visit);
        UUID m = message(p, "TIME_OFFERED");
        webhook(tapJson("off" + m, number, m, "ACCEPT"));
        assertThat(offerStatus(p)).isEqualTo("ACCEPTED");
    }

    private void assertThatThrownByLogin(String alias) {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> login(c.id(), alias)).hasMessageContaining("PATIENT_APP_OFF");
    }
}
