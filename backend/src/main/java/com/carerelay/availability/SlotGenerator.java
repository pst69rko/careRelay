package com.carerelay.availability;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pure slot generation (spec section 5.2). No Spring, no database: rules and closures in, candidate slots out,
 * then a diff against the slots that already exist. All intervals are half-open [start, end).
 */
public final class SlotGenerator {
    private SlotGenerator() {}

    public record Break(LocalTime start, LocalTime end) {}

    public record Rule(UUID id, int weekday, LocalTime start, LocalTime end, LocalDate effectiveFrom,
                       LocalDate effectiveTo, int durationMinutes, UUID locationId, List<Break> breaks) {
        boolean appliesOn(LocalDate date) {
            return date.getDayOfWeek().getValue() == weekday && !date.isBefore(effectiveFrom)
                    && (effectiveTo == null || !date.isAfter(effectiveTo));
        }
    }

    /** Holiday, leave or manual block. A closure always wins over an opening. */
    public record Closure(Instant start, Instant end) {}

    public record Candidate(Instant start, Instant end, UUID locationId, UUID ruleId) {
        Key key() { return new Key(start, end, locationId); }
    }

    public record Existing(UUID id, Instant start, Instant end, UUID locationId, String status) {
        Key key() { return new Key(start, end, locationId); }
    }

    record Key(Instant start, Instant end, UUID locationId) {}

    /**
     * @param toInsert  new AVAILABLE slots
     * @param toRetire  existing AVAILABLE slots that are no longer published
     * @param conflicts existing held, offered, booked or recovering slots that the new hours would remove;
     *                  a publish with any conflict is rejected as a whole
     * @param unchanged existing slots reused as they are
     */
    public record Plan(List<Candidate> toInsert, List<Existing> toRetire, List<Existing> conflicts, int unchanged) {
        public boolean hasConflicts() { return !conflicts.isEmpty(); }
    }

    /** Every candidate slot for {@code days} clinic-local dates starting at {@code firstDate}. */
    public static List<Candidate> candidates(List<Rule> rules, List<Closure> closures, LocalDate firstDate, int days,
                                             ZoneId zone, Instant now) {
        List<Candidate> out = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            LocalDate date = firstDate.plusDays(i);
            for (Rule rule : rules) {
                if (!rule.appliesOn(date)) continue;
                LocalTime t = rule.start();
                while (true) {
                    LocalTime end = t.plusMinutes(rule.durationMinutes());
                    // stop at the end of the window; a final partial interval is dropped (and midnight wrap)
                    if (end.isAfter(rule.end()) || !end.isAfter(t)) break;
                    if (!overlapsBreak(rule, t, end)) {
                        Instant s = LocalDateTime.of(date, t).atZone(zone).toInstant();
                        Instant e = LocalDateTime.of(date, end).atZone(zone).toInstant();
                        if (!s.isBefore(now) && closures.stream().noneMatch(c -> overlaps(s, e, c.start(), c.end()))) {
                            out.add(new Candidate(s, e, rule.locationId(), rule.id()));
                        }
                    }
                    t = end;
                    if (t.equals(rule.end())) break;
                }
            }
        }
        out.sort(Comparator.comparing(Candidate::start));
        return out;
    }

    /** Compares candidates with the existing non-retired slots of one doctor that have not ended, in the same horizon. */
    public static Plan diff(List<Candidate> candidates, List<Existing> existing, Instant now) {
        Map<Key, Existing> byKey = new HashMap<>();
        for (Existing e : existing) byKey.put(e.key(), e);
        Set<Key> wanted = new HashSet<>();
        for (Candidate c : candidates) wanted.add(c.key());

        List<Existing> retire = new ArrayList<>();
        List<Existing> conflicts = new ArrayList<>();
        List<Existing> kept = new ArrayList<>();
        int unchanged = 0;
        for (Existing e : existing) {
            if (e.start().isBefore(now)) {
                unchanged++;
                kept.add(e); // going on now: no new hours can change it, and a long visit still covers later times
            } else if (wanted.contains(e.key())) {
                unchanged++;
            } else if (joined(e, candidates)) {
                unchanged++;
                kept.add(e); // its parts must not be generated a second time underneath it
            } else if ("AVAILABLE".equals(e.status())) {
                retire.add(e);
            } else if ("BLOCKED".equals(e.status())) {
                kept.add(e); // owned by the absence workflow; generation never touches it
            } else {
                conflicts.add(e);
                kept.add(e);
            }
        }
        List<Candidate> insert = new ArrayList<>();
        for (Candidate c : candidates) {
            if (byKey.containsKey(c.key())) continue;
            boolean clashes = kept.stream().anyMatch(k -> overlaps(c.start(), c.end(), k.start(), k.end()));
            if (!clashes) insert.add(c);
        }
        conflicts.sort(Comparator.comparing(Existing::start));
        retire.sort(Comparator.comparing(Existing::start));
        return new Plan(insert, retire, conflicts, unchanged);
    }

    /** A longer visit occupies several published times in a row (ADR 0014); it fits while all of them are published. */
    private static boolean joined(Existing e, List<Candidate> candidates) {
        long covered = candidates.stream().filter(c -> c.locationId().equals(e.locationId())
                        && !c.start().isBefore(e.start()) && !c.end().isAfter(e.end()))
                .mapToLong(c -> Duration.between(c.start(), c.end()).toMinutes()).sum();
        return covered == Duration.between(e.start(), e.end()).toMinutes();
    }

    static boolean overlaps(Instant aStart, Instant aEnd, Instant bStart, Instant bEnd) {
        return aStart.isBefore(bEnd) && bStart.isBefore(aEnd);
    }

    private static boolean overlapsBreak(Rule rule, LocalTime s, LocalTime e) {
        for (Break b : rule.breaks()) {
            if (s.isBefore(b.end()) && b.start().isBefore(e)) return true;
        }
        return false;
    }

    /** Rule validation shared by preview and publish: no overnight rules, breaks inside, no overlapping rules. */
    public static List<String[]> validate(List<Rule> rules) {
        List<String[]> errors = new ArrayList<>();
        for (int i = 0; i < rules.size(); i++) {
            Rule r = rules.get(i);
            String p = "rules[" + i + "]";
            if (r.weekday() < 1 || r.weekday() > 7) errors.add(new String[]{p + ".weekday", "must be 1 (Monday) to 7"});
            if (!r.end().isAfter(r.start())) errors.add(new String[]{p + ".localEnd", "must be after the start (no overnight hours)"});
            if (!Set.of(15, 30, 60).contains(r.durationMinutes())) errors.add(new String[]{p + ".durationMinutes", "must be 15, 30 or 60"});
            if (r.effectiveTo() != null && r.effectiveTo().isBefore(r.effectiveFrom())) errors.add(new String[]{p + ".effectiveTo", "must not be before effectiveFrom"});
            for (int b = 0; b < r.breaks().size(); b++) {
                Break br = r.breaks().get(b);
                if (!br.end().isAfter(br.start()) || br.start().isBefore(r.start()) || br.end().isAfter(r.end())) {
                    errors.add(new String[]{p + ".breaks[" + b + "]", "must end after it starts and sit inside the working hours"});
                }
            }
            for (int j = 0; j < i; j++) {
                Rule o = rules.get(j);
                boolean sameDay = o.weekday() == r.weekday();
                boolean timeOverlap = r.start().isBefore(o.end()) && o.start().isBefore(r.end());
                boolean dateOverlap = (o.effectiveTo() == null || !r.effectiveFrom().isAfter(o.effectiveTo()))
                        && (r.effectiveTo() == null || !o.effectiveFrom().isAfter(r.effectiveTo()));
                if (sameDay && timeOverlap && dateOverlap) {
                    errors.add(new String[]{p, "overlaps rules[" + j + "] on " + DayOfWeek.of(r.weekday())});
                }
            }
        }
        return errors;
    }
}
