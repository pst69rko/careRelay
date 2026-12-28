package com.carerelay.availability;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F11: nightly rolling generation at 00:15 IST (A-17), and once at start-up so a fresh run is never stale. */
@Component
public class SlotGenerationJob {
    private static final Logger log = LoggerFactory.getLogger(SlotGenerationJob.class);

    private final JdbcClient jdbc;
    private final ScheduleService schedules;

    public SlotGenerationJob(JdbcClient jdbc, ScheduleService schedules) {
        this.jdbc = jdbc;
        this.schedules = schedules;
    }

    @Scheduled(cron = "${carerelay.generator-cron:0 15 0 * * *}", zone = "${carerelay.clinic-zone:Asia/Kolkata}")
    public void nightly() {
        runAll();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        runAll();
    }

    public int runAll() {
        return run(null);
    }

    /** One clinic, or every clinic when {@code clinicId} is null. A signed-in user may only fill their own (ADR 0010). */
    public int run(UUID clinicId) {
        record Doc(UUID clinicId, UUID id) {}
        List<Doc> doctors = jdbc.sql("SELECT clinic_id, id FROM doctor WHERE active "
                        + "AND (CAST(:clinic AS uuid) IS NULL OR clinic_id = :clinic) ORDER BY clinic_id, id").param("clinic", clinicId)
                .query((rs, n) -> new Doc(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).list();
        int added = 0;
        for (Doc d : doctors) {
            try {
                added += schedules.regenerate(d.clinicId(), d.id()).toInsert().size();
            } catch (RuntimeException e) {
                log.error("Slot generation failed for doctor {}", d.id(), e); // one doctor never blocks the rest
            }
        }
        log.info("Slot generation: {} doctors, {} slots added", doctors.size(), added);
        return added;
    }
}
