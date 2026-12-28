package com.carerelay.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import com.carerelay.support.ClinicFirstTest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

/** T17: reports of a visit are seen by the clinic, that visit's doctor and that patient, and by nobody else. */
class T17VisitReportsTest extends ClinicFirstTest {
    private static final byte[] PDF = "%PDF-1.7\nnot much of a scan".getBytes(StandardCharsets.UTF_8);

    private MvcResult upload(Auth who, UUID visit, String name, byte[] content, String claimedType) throws Exception {
        return mvc.perform(multipart("/api/v1/admin/visits/" + visit + "/reports")
                .file(new MockMultipartFile("file", "scan.pdf", claimedType, content)).param("name", name).with(who)).andReturn();
    }

    @Test
    void whoMayAddAndOpenAReport() throws Exception {
        fx.patient(c, "P001");
        fx.patient(c, "P002");
        Auth own = login(c.id(), "P001");
        Auth stranger = login(c.id(), "P002");
        UUID visit = book(own, slot(ist(2027, 6, 11, 11, 0)), null);
        UUID patient = jdbc.sql("SELECT patient_id FROM appointment WHERE id = ?").param(visit).query(UUID.class).single();

        assertThat(status(upload(own, visit, "Blood test", PDF, "application/pdf"))).isEqualTo(403);
        assertThat(status(upload(desk, visit, "Blood test", "<html>".getBytes(StandardCharsets.UTF_8), "application/pdf")))
                .as("the content decides, not the claimed type").isEqualTo(422);
        MvcResult added = upload(desk, visit, " Blood/test ", PDF, "text/html");
        assertThat(status(added)).as(body(added)).isEqualTo(201);
        String file = "/api/v1/visit-reports/" + read(added, "$.id") + "/file";
        assertThat((String) read(added, "$.name")).isEqualTo("Blood test");

        assertThat((List<?>) read(getJson(desk, "/api/v1/visit-reports?patientId=" + patient), "$")).hasSize(1);
        assertThat((List<?>) read(getJson(own, "/api/v1/visit-reports"), "$")).hasSize(1);
        assertThat((List<?>) read(getJson(stranger, "/api/v1/visit-reports?patientId=" + patient), "$")).isEmpty();
        MvcResult opened = getJson(own, file);
        assertThat(opened.getResponse().getContentAsByteArray()).isEqualTo(PDF);
        assertThat(opened.getResponse().getContentType()).isEqualTo("application/pdf");
        assertThat(opened.getResponse().getHeader("Content-Disposition")).startsWith("attachment");
        assertThat(status(getJson(login(c.id(), "rao"), file))).isEqualTo(200);
        assertThat(status(getJson(stranger, file))).isEqualTo(404);
        fx.doctor(c, "iyer", "Dr Iyer");
        assertThat(status(getJson(login(c.id(), "iyer"), file))).as("not this doctor's visit").isEqualTo(404);
        var other = fx.clinic();
        fx.admin(other, "elsewhere");
        assertThat(status(getJson(login(other.id(), "elsewhere"), file))).isEqualTo(404);
        assertThat(count("SELECT count(*) FROM decision_event WHERE event = 'REPORT_OPENED' AND clinic_id = ?", c.id())).isEqualTo(2);
    }
}
