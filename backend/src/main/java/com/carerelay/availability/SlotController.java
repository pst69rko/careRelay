package com.carerelay.availability;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.security.Actor;
import com.carerelay.common.security.CurrentActor;
import com.carerelay.common.time.ClinicTime;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class SlotController {
    private final SlotSearchService search;
    private final JdbcClient jdbc;
    private final ClinicTime time;

    public SlotController(SlotSearchService search, JdbcClient jdbc, ClinicTime time) {
        this.search = search;
        this.jdbc = jdbc;
        this.time = time;
    }

    /** Patient and staff search. Doctors see their roster instead (spec section 3). */
    @GetMapping("/slots")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public SlotSearchService.SearchResult slots(@RequestParam(required = false) UUID doctorId,
                                                @RequestParam(required = false) UUID specialtyId,
                                                @RequestParam(required = false)
                                                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                                @RequestParam(required = false) Integer minutes,
                                                @RequestParam(required = false) String cursor) {
        return search.search(CurrentActor.require(), doctorId, specialtyId, date, minutes, cursor);
    }

    /** Free times per day, so the calendar can show which days are worth opening. */
    @GetMapping("/slots/days")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public List<SlotSearchService.DayCount> slotDays(@RequestParam(required = false) UUID doctorId,
                                                     @RequestParam(required = false) UUID specialtyId,
                                                     @RequestParam(required = false) Integer minutes) {
        return search.days(CurrentActor.require(), doctorId, specialtyId, minutes);
    }

    /** The first free time of each doctor. */
    @GetMapping("/slots/next")
    @PreAuthorize("hasAnyRole('PATIENT','ADMIN')")
    public List<SlotSearchService.NextFree> nextFree() {
        return search.nextFree(CurrentActor.require());
    }

    public record DaySlot(UUID id, OffsetDateTime startAt, OffsetDateTime endAt, String status) {}

    public record DayView(UUID doctorId, LocalDate date, List<DaySlot> items, OffsetDateTime serverNow) {}

    /**
     * Every generated slot of one doctor on one clinic-local date, in any state except RETIRED. Lets doctors and
     * staff see the published capacity (Week 1 exit criterion); the full board arrives with visits in Week 2.
     */
    @GetMapping("/doctors/{doctorId}/slots")
    @PreAuthorize("hasAnyRole('DOCTOR','ADMIN')")
    public DayView daySlots(@PathVariable UUID doctorId,
                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        Actor actor = CurrentActor.require();
        if (actor.isDoctor() && !doctorId.equals(actor.doctorId())) throw ApiException.forbidden();
        boolean exists = jdbc.sql("SELECT count(*) FROM doctor WHERE id = ? AND clinic_id = ?")
                .params(doctorId, actor.clinicId()).query(Long.class).single() > 0;
        if (!exists) throw ApiException.notFound();
        List<DaySlot> items = jdbc.sql("""
                SELECT id, start_at, end_at, status FROM slot
                WHERE doctor_id = ? AND status <> 'RETIRED' AND start_at >= ? AND start_at < ?
                ORDER BY start_at""")
                .params(doctorId, Timestamp.from(time.startOfDay(date)), Timestamp.from(time.startOfDay(date.plusDays(1))))
                .query((rs, n) -> new DaySlot(rs.getObject(1, UUID.class), time.local(rs.getTimestamp(2).toInstant()),
                        time.local(rs.getTimestamp(3).toInstant()), rs.getString(4)))
                .list();
        return new DayView(doctorId, date, items, time.serverNow());
    }
}
