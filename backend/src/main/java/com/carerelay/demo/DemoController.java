package com.carerelay.demo;

import com.carerelay.availability.SlotGenerationJob;
import com.carerelay.common.CareRelayProperties;
import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import com.carerelay.common.time.OffsetClock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Demo operation (F42), present only when {@code carerelay.demo.enabled=true} (the "demo" profile). The bean does
 * not exist otherwise, so these routes answer 404 on an ordinary deployment ("never on ordinary public endpoints").
 */
@RestController
@ConditionalOnProperty(prefix = "carerelay.demo", name = "enabled", havingValue = "true")
@PreAuthorize("hasRole('ADMIN')")
public class DemoController {
    private final Clock clock;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final SlotGenerationJob generation;
    private final CareRelayProperties props;
    private final DemoHistory history;
    private final DemoDay day;

    public DemoController(Clock clock, JdbcClient jdbc, TransactionTemplate tx, SlotGenerationJob generation,
                          CareRelayProperties props, DemoHistory history, DemoDay day) {
        this.day = day;
        this.history = history;
        this.props = props;
        this.clock = clock;
        this.jdbc = jdbc;
        this.tx = tx;
        this.generation = generation;
    }

    public record ClockView(Instant now, long offsetSeconds, boolean adjustable) {}

    /** Either {@code setTo} (an instant) or {@code advanceMinutes}; {@code reset=true} returns to real time. */
    public record ClockChange(Instant setTo, Long advanceMinutes, Boolean reset) {}

    @GetMapping("/api/v1/demo/clock")
    public ClockView clock() {
        return view();
    }

    @PostMapping("/api/v1/demo/clock")
    public ClockView change(@RequestBody ClockChange change) {
        CurrentActor.require();
        if (!props.demo().clockControls()) throw ApiException.notFound();
        if (!(clock instanceof OffsetClock adjustable)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.BAD_REQUEST, "This clock cannot be moved.");
        }
        if (Boolean.TRUE.equals(change.reset())) adjustable.reset();
        else if (change.setTo() != null) adjustable.setNow(change.setTo());
        else if (change.advanceMinutes() != null) {
            if (change.advanceMinutes() < 0 || change.advanceMinutes() > 60 * 24 * 14) {
                throw ApiException.invalid("advanceMinutes", "Move forward by 0 to 20160 minutes.");
            }
            adjustable.advance(Duration.ofMinutes(change.advanceMinutes()));
        } else throw ApiException.invalid("setTo", "Give setTo, advanceMinutes or reset.");
        return view();
    }

    private ClockView view() {
        boolean adjustable = clock instanceof OffsetClock && props.demo().clockControls();
        long offset = adjustable ? ((OffsetClock) clock).offset().toSeconds() : 0;
        return new ClockView(clock.instant(), offset, adjustable);
    }

    public record ResetResult(int slotsGenerated) {}

    /**
     * Workspace reset (spec 17): removes every operational row of the caller's demo clinic in foreign-key order,
     * keeps accounts, doctors and schedules, then fills in the sample history and day again.
     * With {@code keepClock} the sample day is the one the demo clock shows. Refused for a non-demo clinic.
     */
    @PostMapping("/api/v1/demo/reset")
    public ResetResult reset(@RequestParam(defaultValue = "false") boolean keepClock) {
        Actor actor = CurrentActor.require();
        UUID c = actor.clinicId();
        boolean demo = jdbc.sql("SELECT is_demo FROM clinic WHERE id = ?").param(c).query(Boolean.class).single();
        if (!demo) throw ApiException.forbidden();
        tx.executeWithoutResult(s -> {
            String[] steps = {
                "DELETE FROM request_result WHERE clinic_id = :c",
                "DELETE FROM outbox_job WHERE clinic_id = :c",
                "DELETE FROM inbox_item WHERE clinic_id = :c",
                "DELETE FROM decision_event WHERE clinic_id = :c",
                "DELETE FROM call_task WHERE clinic_id = :c",
                "DELETE FROM whatsapp_inbound WHERE clinic_id = :c",
                "DELETE FROM whatsapp_message WHERE clinic_id = :c",
                "DELETE FROM visit_report WHERE clinic_id = :c",
                "DELETE FROM bill_payment WHERE clinic_id = :c",
                "DELETE FROM bill_item WHERE clinic_id = :c",
                "DELETE FROM bill WHERE clinic_id = :c",
                "UPDATE clinic SET last_bill_number = 0 WHERE id = :c",
                "DELETE FROM offer_skip WHERE vacancy_id IN (SELECT id FROM vacancy WHERE clinic_id = :c)",
                "DELETE FROM offer WHERE clinic_id = :c",
                "DELETE FROM walk_in WHERE clinic_id = :c",
                "UPDATE vacancy SET source_vacancy_id = NULL WHERE clinic_id = :c",
                "DELETE FROM vacancy WHERE clinic_id = :c",
                "DELETE FROM wait_window WHERE entry_id IN (SELECT id FROM wait_entry WHERE clinic_id = :c)",
                "DELETE FROM wait_entry WHERE clinic_id = :c",
                "DELETE FROM reservation WHERE clinic_id = :c",
                "UPDATE disruption_case SET resolved_visit_id = NULL WHERE clinic_id = :c",
                "DELETE FROM disruption_case WHERE clinic_id = :c",
                "UPDATE appointment SET prior_id = NULL WHERE clinic_id = :c",
                "DELETE FROM appointment WHERE clinic_id = :c",
                "DELETE FROM schedule_exception WHERE clinic_id = :c AND absence_id IS NOT NULL",
                "DELETE FROM absence WHERE clinic_id = :c",
                "DELETE FROM experiment WHERE clinic_id = :c",
                "DELETE FROM slot WHERE clinic_id = :c",
            };
            for (String sql : steps) jdbc.sql(sql).param("c", c).update();
            if (!keepClock && clock instanceof OffsetClock adjustable) adjustable.reset();
            history.seed(c);
            day.past(c);
        });
        int slots = generation.runAll();
        day.ahead(c);
        return new ResetResult(slots);
    }
}
