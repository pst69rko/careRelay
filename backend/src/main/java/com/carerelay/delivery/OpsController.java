package com.carerelay.delivery;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Ops panel for administrators (F40): job backlog, oldest overdue job, failed deliveries, manual retry. */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class OpsController {
    private final JdbcClient jdbc;
    private final ClinicTime time;
    private final OutboxDispatcher dispatcher;
    private final SandboxEmailChannel email;

    public OpsController(JdbcClient jdbc, ClinicTime time, OutboxDispatcher dispatcher, SandboxEmailChannel email) {
        this.jdbc = jdbc;
        this.time = time;
        this.dispatcher = dispatcher;
        this.email = email;
    }

    public record JobView(UUID id, String eventType, String status, int attempts, OffsetDateTime nextAttemptAt,
                          String lastError, OffsetDateTime createdAt) {}

    public record Ops(Map<String, Integer> jobsByStatus, Integer oldestOverdueSeconds, List<JobView> failed,
                      List<JobView> recent, int expiredHoldsAwaitingCleanup, int openTasks, int uncoveredCallTasks,
                      boolean workerPaused, boolean emailEnabled, OffsetDateTime serverNow) {}

    @GetMapping("/ops")
    public Ops ops() {
        Actor actor = CurrentActor.require();
        Instant now = time.now();
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        for (String s : List.of("PENDING", "CLAIMED", "DONE", "SKIPPED", "FAILED")) byStatus.put(s, 0);
        jdbc.sql("SELECT status, count(*) FROM outbox_job WHERE clinic_id = ? GROUP BY status").param(actor.clinicId())
                .query((rs, n) -> byStatus.put(rs.getString(1), rs.getInt(2))).list();
        Integer oldest = jdbc.sql("""
                SELECT CAST(extract(epoch FROM (? - min(next_attempt_at))) AS int) FROM outbox_job
                WHERE clinic_id = ? AND status IN ('PENDING','CLAIMED') AND next_attempt_at < ?""")
                .params(Timestamp.from(now), actor.clinicId(), Timestamp.from(now)).query(Integer.class).optional()
                .orElse(null);
        int expiredHolds = jdbc.sql("SELECT count(*) FROM reservation WHERE clinic_id = ? AND state = 'ACTIVE' AND expires_at <= ?")
                .params(actor.clinicId(), Timestamp.from(now)).query(Integer.class).single();
        int openTasks = jdbc.sql("SELECT count(*) FROM call_task WHERE clinic_id = ? AND status = 'OPEN'")
                .param(actor.clinicId()).query(Integer.class).single();
        int uncovered = jdbc.sql("SELECT count(*) FROM call_task WHERE clinic_id = ? AND status = 'EXPIRED' AND attempts = 0")
                .param(actor.clinicId()).query(Integer.class).single();
        return new Ops(byStatus, oldest, jobs(actor.clinicId(), "status = 'FAILED'", 50),
                jobs(actor.clinicId(), "true", 30), expiredHolds, openTasks, uncovered, dispatcher.isPaused(),
                email.enabled(), time.serverNow());
    }

    /** Manual retry: the job runs again and its handler rechecks relevance first. */
    @PostMapping("/jobs/{id}/retry")
    @Transactional
    public JobView retry(@PathVariable UUID id) {
        Actor actor = CurrentActor.require();
        int n = jdbc.sql("""
                UPDATE outbox_job SET status = 'PENDING', attempts = 0, next_attempt_at = ?, last_error = NULL
                WHERE id = ? AND clinic_id = ? AND status = 'FAILED'""")
                .params(Timestamp.from(time.now()), id, actor.clinicId()).update();
        if (n == 0) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION, "Only a failed job can be retried.");
        }
        return jobs(actor.clinicId(), "id = '" + id + "'", 1).getFirst();
    }

    public record PauseBody(boolean paused) {}

    /** Pause or resume the background worker (restart exercise, T08). */
    @PostMapping("/ops/worker")
    public Map<String, Boolean> worker(@RequestBody PauseBody b) {
        CurrentActor.require();
        dispatcher.setPaused(b.paused());
        return Map.of("paused", dispatcher.isPaused());
    }

    @GetMapping("/sandbox-mail")
    public List<SandboxEmailChannel.Sent> sandboxMail() {
        CurrentActor.require();
        return email.recent();
    }

    private List<JobView> jobs(UUID clinicId, String where, int limit) {
        return jdbc.sql("SELECT id, event_type, status, attempts, next_attempt_at, last_error, created_at FROM outbox_job "
                        + "WHERE clinic_id = ? AND " + where + " ORDER BY created_at DESC LIMIT " + limit)
                .param(clinicId)
                .query((rs, n) -> new JobView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getInt(4), time.local(rs.getTimestamp(5).toInstant()), rs.getString(6),
                        time.local(rs.getTimestamp(7).toInstant())))
                .list();
    }
}
