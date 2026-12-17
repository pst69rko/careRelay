package com.carerelay.reporting;

import com.carerelay.common.security.CurrentActor;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The diagnostic query of spec 14.2, scoped to the caller's clinic. It must return zero rows after every race
 * test and fixture reset; the concurrency tests call it too.
 */
@RestController
public class IntegrityController {
    private final JdbcClient jdbc;

    public IntegrityController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Violation(UUID slotId, String problem) {}

    public record Report(boolean ok, List<Violation> violations) {}

    public static final String QUERY = """
            SELECT slot_id, 'MULTI_ACTIVE_VISIT' FROM appointment
             WHERE clinic_id = :clinic AND status IN ('BOOKED','CHECKED_IN','IN_PROGRESS')
             GROUP BY slot_id HAVING count(*) > 1
            UNION ALL
            SELECT r.slot_id, 'RESERVATION_ON_OCCUPIED' FROM reservation r JOIN appointment a ON a.slot_id = r.slot_id
             WHERE r.clinic_id = :clinic AND r.state = 'ACTIVE' AND a.status IN ('BOOKED','CHECKED_IN','IN_PROGRESS')
            UNION ALL
            SELECT s.id, 'BOOKED_WITHOUT_VISIT' FROM slot s
             WHERE s.clinic_id = :clinic AND s.status = 'BOOKED' AND NOT EXISTS (SELECT 1 FROM appointment a
               WHERE a.slot_id = s.id AND a.status IN ('BOOKED','CHECKED_IN','IN_PROGRESS','COMPLETED','NO_SHOW','LEFT_UNSEEN'))
            UNION ALL
            SELECT s.id, 'SLOT_RESERVATION_MISMATCH' FROM slot s
             LEFT JOIN reservation r ON r.slot_id = s.id AND r.state = 'ACTIVE'
             WHERE s.clinic_id = :clinic AND (s.status IN ('HELD','OFFERED')) <> (r.id IS NOT NULL)""";

    @GetMapping("/api/v1/admin/diagnostics/integrity")
    @PreAuthorize("hasRole('ADMIN')")
    public Report integrity() {
        List<Violation> rows = jdbc.sql(QUERY).param("clinic", CurrentActor.require().clinicId())
                .query((rs, n) -> new Violation(rs.getObject(1, UUID.class), rs.getString(2))).list();
        return new Report(rows.isEmpty(), rows);
    }
}
