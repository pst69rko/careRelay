package com.carerelay.availability;

import static org.assertj.core.api.Assertions.assertThat;

import com.carerelay.availability.SlotGenerator.Break;
import com.carerelay.availability.SlotGenerator.Candidate;
import com.carerelay.availability.SlotGenerator.Closure;
import com.carerelay.availability.SlotGenerator.Existing;
import com.carerelay.availability.SlotGenerator.Rule;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Generator unit tests (spec section 19): pure, no Spring context. */
class SlotGeneratorTest {
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final LocalDate MONDAY = LocalDate.of(2027, 6, 14);
    static final Instant NOW = LocalDateTime.of(2027, 6, 10, 10, 0).atZone(IST).toInstant();
    static final UUID LOC = UUID.randomUUID();

    static Rule rule(int weekday, String start, String end, int duration, List<Break> breaks) {
        return new Rule(UUID.randomUUID(), weekday, LocalTime.parse(start), LocalTime.parse(end),
                LocalDate.of(2027, 1, 1), null, duration, LOC, breaks);
    }

    static List<LocalTime> starts(List<Candidate> cs, LocalDate date) {
        return cs.stream().map(c -> LocalDateTime.ofInstant(c.start(), IST))
                .filter(t -> t.toLocalDate().equals(date)).map(LocalDateTime::toLocalTime).toList();
    }

    static List<Candidate> generate(List<Rule> rules, List<Closure> closures) {
        return SlotGenerator.candidates(rules, closures, MONDAY, 1, IST, NOW);
    }

    @Test
    void workedExampleFromSpecGivesFiveStarts() {
        Rule r = rule(1, "09:00", "12:00", 30, List.of(new Break(LocalTime.of(10, 0), LocalTime.of(10, 30))));
        assertThat(starts(generate(List.of(r), List.of()), MONDAY)).containsExactly(
                LocalTime.of(9, 0), LocalTime.of(9, 30), LocalTime.of(10, 30), LocalTime.of(11, 0), LocalTime.of(11, 30));
    }

    @Test
    void visitEndingExactlyAtBreakStaysValid() {
        Rule r = rule(1, "09:00", "11:00", 30, List.of(new Break(LocalTime.of(10, 0), LocalTime.of(10, 30))));
        assertThat(starts(generate(List.of(r), List.of()), MONDAY)).contains(LocalTime.of(9, 30));
    }

    @Test
    void finalPartialIntervalIsDropped() {
        Rule r = rule(1, "09:00", "10:45", 30, List.of());
        assertThat(starts(generate(List.of(r), List.of()), MONDAY))
                .containsExactly(LocalTime.of(9, 0), LocalTime.of(9, 30), LocalTime.of(10, 0));
    }

    @Test
    void breakRemovesEveryIntervalItTouches() {
        Rule r = rule(1, "09:00", "11:00", 60, List.of(new Break(LocalTime.of(9, 45), LocalTime.of(10, 15))));
        assertThat(starts(generate(List.of(r), List.of()), MONDAY)).isEmpty();
    }

    @Test
    void closureWinsOverOpening() {
        Rule r = rule(1, "09:00", "12:00", 30, List.of());
        Instant s = LocalDateTime.of(MONDAY, LocalTime.of(10, 15)).atZone(IST).toInstant();
        Instant e = LocalDateTime.of(MONDAY, LocalTime.of(11, 0)).atZone(IST).toInstant();
        assertThat(starts(generate(List.of(r), List.of(new Closure(s, e))), MONDAY))
                .containsExactly(LocalTime.of(9, 0), LocalTime.of(9, 30), LocalTime.of(11, 0), LocalTime.of(11, 30));
    }

    @Test
    void effectiveDatesAreInclusive() {
        Rule r = new Rule(UUID.randomUUID(), 1, LocalTime.of(9, 0), LocalTime.of(10, 0), MONDAY.plusDays(7),
                MONDAY.plusDays(14), 60, LOC, List.of());
        List<Candidate> cs = SlotGenerator.candidates(List.of(r), List.of(), MONDAY, 28, IST, NOW);
        assertThat(cs).extracting(c -> LocalDate.ofInstant(c.start(), IST))
                .containsExactly(MONDAY.plusDays(7), MONDAY.plusDays(14));
    }

    @Test
    void pastStartsAreNotGenerated() {
        Rule thursday = rule(4, "09:00", "11:00", 30, List.of());
        List<Candidate> cs = SlotGenerator.candidates(List.of(thursday), List.of(), LocalDate.of(2027, 6, 10), 1, IST, NOW);
        assertThat(starts(cs, LocalDate.of(2027, 6, 10))).containsExactly(LocalTime.of(10, 0), LocalTime.of(10, 30));
    }

    @Test
    void earlyMorningIstFallsOnPreviousUtcDate() {
        Rule r = rule(1, "00:00", "01:00", 30, List.of());
        List<Candidate> cs = generate(List.of(r), List.of());
        assertThat(cs.getFirst().start()).isEqualTo(Instant.parse("2027-06-13T18:30:00Z"));
    }

    @Test
    void overnightAndOverlappingRulesAreRejected() {
        List<Rule> rules = List.of(rule(1, "18:00", "09:00", 30, List.of()),
                rule(2, "09:00", "12:00", 30, List.of()), rule(2, "11:00", "13:00", 30, List.of()),
                rule(3, "09:00", "12:00", 45, List.of()));
        assertThat(SlotGenerator.validate(rules)).extracting(e -> e[0])
                .containsExactlyInAnyOrder("rules[0].localEnd", "rules[2]", "rules[3].durationMinutes");
    }

    @Test
    void sameDayRulesWithSeparateDatesDoNotOverlap() {
        Rule a = new Rule(null, 1, LocalTime.of(9, 0), LocalTime.of(12, 0), LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 6, 30), 30, LOC, List.of());
        Rule b = new Rule(null, 1, LocalTime.of(9, 0), LocalTime.of(12, 0), LocalDate.of(2027, 7, 1), null, 60, LOC,
                List.of());
        assertThat(SlotGenerator.validate(List.of(a, b))).isEmpty();
    }

    @Test
    void secondRunIsIdempotent() {
        Rule r = rule(1, "09:00", "12:00", 30, List.of(new Break(LocalTime.of(10, 0), LocalTime.of(10, 30))));
        List<Candidate> first = generate(List.of(r), List.of());
        List<Existing> existing = new ArrayList<>();
        first.forEach(c -> existing.add(new Existing(UUID.randomUUID(), c.start(), c.end(), c.locationId(), "AVAILABLE")));
        SlotGenerator.Plan plan = SlotGenerator.diff(generate(List.of(r), List.of()), existing, NOW);
        assertThat(plan.toInsert()).isEmpty();
        assertThat(plan.toRetire()).isEmpty();
        assertThat(plan.unchanged()).isEqualTo(5);
    }

    @Test
    void removedFreeSlotIsRetiredButBookedSlotIsAConflict() {
        Rule thirty = rule(1, "09:00", "10:00", 30, List.of());
        List<Candidate> old = generate(List.of(thirty), List.of());
        List<Existing> existing = List.of(
                new Existing(UUID.randomUUID(), old.get(0).start(), old.get(0).end(), LOC, "AVAILABLE"),
                new Existing(UUID.randomUUID(), old.get(1).start(), old.get(1).end(), LOC, "BOOKED"));
        Rule sixty = rule(1, "09:00", "10:00", 60, List.of());
        SlotGenerator.Plan plan = SlotGenerator.diff(generate(List.of(sixty), List.of()), existing, NOW);
        assertThat(plan.toRetire()).hasSize(1);
        assertThat(plan.conflicts()).extracting(Existing::status).containsExactly("BOOKED");
        assertThat(plan.toInsert()).isEmpty(); // would overlap the booked 09:30 visit
    }

    @Test
    void aLongerVisitOverPublishedTimesIsNoConflict() {
        List<Candidate> cs = generate(List.of(rule(1, "09:00", "11:00", 30, List.of())), List.of());
        Existing hour = new Existing(UUID.randomUUID(), cs.get(1).start(), cs.get(2).end(), LOC, "BOOKED");
        SlotGenerator.Plan plan = SlotGenerator.diff(cs, List.of(hour), NOW);
        assertThat(plan.conflicts()).isEmpty();
        assertThat(plan.toInsert()).extracting(Candidate::start).containsExactly(cs.get(0).start(), cs.get(3).start());
        // hours that end in the middle of it are refused, as for any booked time
        List<Candidate> shorter = generate(List.of(rule(1, "09:00", "10:00", 30, List.of())), List.of());
        assertThat(SlotGenerator.diff(shorter, List.of(hour), NOW).conflicts()).containsExactly(hour);
    }

    @Test
    void aLongVisitThatIsGoingOnStillCoversItsLaterTimes() {
        List<Rule> rules = List.of(rule(1, "09:00", "11:00", 30, List.of()));
        List<Candidate> day = generate(rules, List.of());
        Existing visit = new Existing(UUID.randomUUID(), day.get(0).start(), day.get(2).end(), LOC, "BOOKED");
        var now = day.get(0).start().plusSeconds(600);
        SlotGenerator.Plan plan = SlotGenerator.diff(SlotGenerator.candidates(rules, List.of(), MONDAY, 1, IST, now), List.of(visit), now);
        assertThat(plan.conflicts()).isEmpty();
        assertThat(plan.toInsert()).extracting(Candidate::start).containsExactly(day.get(3).start());
    }

    @Test
    void blockedSlotsAreLeftToTheAbsenceWorkflow() {
        Rule r = rule(1, "09:00", "10:00", 30, List.of());
        List<Candidate> cs = generate(List.of(r), List.of());
        Existing blocked = new Existing(UUID.randomUUID(), cs.get(0).start(), cs.get(0).end().plusSeconds(60), LOC, "BLOCKED");
        SlotGenerator.Plan plan = SlotGenerator.diff(cs, List.of(blocked), NOW);
        assertThat(plan.conflicts()).isEmpty();
        assertThat(plan.toRetire()).isEmpty();
        assertThat(plan.toInsert()).isEmpty(); // both candidates overlap the blocked range
    }
}
