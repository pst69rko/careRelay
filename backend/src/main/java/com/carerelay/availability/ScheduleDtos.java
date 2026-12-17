package com.carerelay.availability;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Request and response shapes of the schedule API (spec section 15, Calendar). Times are clinic-local. */
public final class ScheduleDtos {
    private ScheduleDtos() {}

    public record BreakDto(@NotNull LocalTime localStart, @NotNull LocalTime localEnd) {}

    public record RuleDto(@NotNull Integer weekday, @NotNull LocalTime localStart, @NotNull LocalTime localEnd,
                          @NotNull LocalDate effectiveFrom, LocalDate effectiveTo, Integer durationMinutes,
                          UUID locationId, @Valid List<BreakDto> breaks) {}

    /** HOLIDAY and MANUAL_BLOCK only; LEAVE comes from the absence workflow (Week 3). */
    public record ExceptionDto(UUID id,
                               @NotNull @Pattern(regexp = "HOLIDAY|MANUAL_BLOCK|LEAVE") String kind,
                               @NotNull OffsetDateTime startAt, @NotNull OffsetDateTime endAt,
                               @NotBlank String reasonCode, UUID absenceId) {}

    public record ScheduleRequest(@NotNull @Valid List<RuleDto> rules, @Valid List<ExceptionDto> exceptions) {}

    public record ScheduleView(UUID doctorId, int scheduleVersion, int defaultDurationMinutes, List<RuleDto> rules,
                               List<ExceptionDto> exceptions) {}

    public record SlotRef(UUID slotId, OffsetDateTime startAt, OffsetDateTime endAt, String status) {}

    public record PreviewResult(List<SlotRef> added, List<SlotRef> retired, List<SlotRef> conflicts,
                                int affectedBookings, int unchanged) {}

    public record PublishResult(int scheduleVersion, int added, int retired, int unchanged) {}
}
