package com.carerelay.documents;

import com.carerelay.common.audit.DecisionEventWriter;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reports of a visit. The file lives in the same row as its facts (ADR 0016): one transaction, one backup, and the
 * row-level lock between clinics covers the file as well. Lists never read the file itself.
 */
@Service
public class ReportFileService {
    static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final int MAX_PER_VISIT = 20;

    private final JdbcClient jdbc;
    private final DecisionEventWriter audit;
    private final ClinicTime time;

    ReportFileService(JdbcClient jdbc, DecisionEventWriter audit, ClinicTime time) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.time = time;
    }

    public record ReportView(UUID id, UUID visitId, String name, String contentType, int sizeBytes,
                             OffsetDateTime addedAt) {}

    record ReportFile(String name, FileKind kind, byte[] content) {}

    private static final String SELECT = "SELECT r.id, r.visit_id, r.name, r.content_type, r.size_bytes, r.added_at "
            + "FROM visit_report r JOIN appointment a ON a.id = r.visit_id ";

    /** All reports of one patient. A doctor sees those of their own visits, a patient only their own. */
    @Transactional(readOnly = true)
    public List<ReportView> list(Actor actor, UUID patientId) {
        UUID owner = actor.isPatient() ? actor.patientId() : patientId;
        if (owner == null) throw ApiException.invalid("patientId", "choose the patient");
        return jdbc.sql(SELECT + "WHERE r.clinic_id = :clinic AND r.patient_id = :owner "
                        + "AND (CAST(:doctor AS uuid) IS NULL OR a.doctor_id = :doctor) ORDER BY r.added_at, r.id")
                .param("clinic", actor.clinicId()).param("owner", owner)
                .param("doctor", actor.isDoctor() ? actor.doctorId() : null)
                .query((rs, n) -> new ReportView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), rs.getInt(5), time.local(rs.getTimestamp(6).toInstant()))).list();
    }

    @Transactional
    public ReportView add(Actor actor, UUID visitId, String name, byte[] content) {
        String title = name == null ? "" : name.trim().replaceAll("[\\p{Cntrl}/\\\\]+", " ");
        if (title.isEmpty() || title.length() > 120) throw ApiException.invalid("name", "give the report a name");
        if (content.length > MAX_BYTES) throw ApiException.invalid("file", "the file is larger than 10 MB");
        FileKind kind = FileKind.of(content).orElseThrow(() -> ApiException.invalid("file", "choose a PDF, JPG or PNG file"));
        record Visit(UUID patientId, String status) {}
        // the lock makes the count below exact when two uploads arrive together
        Visit v = jdbc.sql("SELECT patient_id, status FROM appointment WHERE id = ? AND clinic_id = ? FOR UPDATE")
                .params(visitId, actor.clinicId())
                .query((rs, n) -> new Visit(rs.getObject(1, UUID.class), rs.getString(2))).optional()
                .orElseThrow(ApiException::notFound);
        if (!List.of("BOOKED", "CHECKED_IN", "IN_PROGRESS", "COMPLETED").contains(v.status())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
                    "This visit did not take place, so it has no reports.");
        }
        if (jdbc.sql("SELECT count(*) FROM visit_report WHERE visit_id = ?").param(visitId).query(Integer.class).single()
                >= MAX_PER_VISIT) {
            throw ApiException.invalid("file", "a visit can have 20 reports");
        }
        UUID id = jdbc.sql("""
                INSERT INTO visit_report (clinic_id, patient_id, visit_id, name, content_type, size_bytes, content, added_by, added_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                .params(actor.clinicId(), v.patientId(), visitId, title, kind.contentType, content.length, content,
                        actor.userId(), Timestamp.from(time.now())).query(UUID.class).single();
        event(actor, v.patientId(), id, "REPORT_ADDED", visitId);
        return new ReportView(id, visitId, title, kind.contentType, content.length, time.serverNow());
    }

    /** Opening a report is recorded, like opening the patient's record. */
    @Transactional
    ReportFile open(Actor actor, UUID id) {
        record Row(UUID patientId, UUID doctorId, UUID visitId, String name, String type, byte[] content) {}
        Row r = jdbc.sql("""
                SELECT r.patient_id, a.doctor_id, r.visit_id, r.name, r.content_type, r.content
                FROM visit_report r JOIN appointment a ON a.id = r.visit_id WHERE r.id = ? AND r.clinic_id = ?""")
                .params(id, actor.clinicId())
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5), rs.getBytes(6))).optional()
                .filter(x -> !actor.isPatient() || x.patientId().equals(actor.patientId()))
                .filter(x -> !actor.isDoctor() || x.doctorId().equals(actor.doctorId()))
                .orElseThrow(ApiException::notFound);
        event(actor, r.patientId(), id, "REPORT_OPENED", r.visitId());
        return new ReportFile(r.name(), FileKind.byContentType(r.type()), r.content());
    }

    /** For a file added to the wrong visit. The audit trail keeps that it existed and who removed it. */
    @Transactional
    public void remove(Actor actor, UUID id) {
        record Gone(UUID patientId, UUID visitId) {}
        Gone g = jdbc.sql("DELETE FROM visit_report WHERE id = ? AND clinic_id = ? RETURNING patient_id, visit_id")
                .params(id, actor.clinicId())
                .query((rs, n) -> new Gone(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).optional()
                .orElseThrow(ApiException::notFound);
        event(actor, g.patientId(), id, "REPORT_REMOVED", g.visitId());
    }

    private void event(Actor actor, UUID patientId, UUID id, String event, UUID visitId) {
        audit.write(new DecisionEventWriter.Event(actor.clinicId(), actor.userId(), patientId, "REPORT", id, event, null,
                null, null, Map.of("visitId", visitId.toString())));
    }
}
