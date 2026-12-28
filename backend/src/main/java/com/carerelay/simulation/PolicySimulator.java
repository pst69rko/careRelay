package com.carerelay.simulation;

import com.carerelay.waitlist.engine.Model.Channel;
import com.carerelay.waitlist.engine.Model.EntryStatus;
import com.carerelay.waitlist.engine.Model.EntryType;
import com.carerelay.waitlist.engine.Model.OfferHistory;
import com.carerelay.waitlist.engine.Model.PatientState;
import com.carerelay.waitlist.engine.Model.Vacancy;
import com.carerelay.waitlist.engine.Model.WaitEntry;
import com.carerelay.waitlist.engine.NextStep;
import com.carerelay.waitlist.engine.RecoveryEngine;
import com.carerelay.waitlist.engine.RecoveryPolicy;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;

/**
 * Policy simulation (F46, P1). Replays fictional days with a seeded random generator under three policies and
 * compares how many cancelled visits were recovered and attended. The waiting-list policies are driven by the
 * <b>same</b> pure {@link RecoveryEngine} the live system uses (imported through the Modulith named interface
 * "engine"), so a rule change shows up here without a second implementation.
 *
 * <p>All numbers are synthetic. Same seed and parameters, same result: the run is reproducible (stored with its
 * parameters in the experiment table).
 */
public final class PolicySimulator {

    public enum Policy { PUBLIC_ONLY, OFFER_5M, OFFER_15M }

    /** Knobs of the synthetic world; defaults are plausible guesses, not measurements. */
    public record Params(int days, int seeds, long firstSeed, int doctors, int slotsPerDoctorPerDay,
                         double cancelRate, double acceptRate, double meanReplyMinutes, int waitlistPerDoctor,
                         double publicFillPerHourOfLead, double showRateWaitlist, double showRatePublic) {
        public static Params defaults() {
            return new Params(30, 10, 1, 2, 12, 0.12, 0.55, 6, 6, 0.04, 0.92, 0.85);
        }
    }

    public record PolicyResult(Policy policy, int cancellations, int recovered, int attended, int offers,
                               int offersExpired, int offersDeclined, double recoveryRate, double attendanceRate,
                               double minAttendanceRate, double maxAttendanceRate) {}

    public record Result(Params params, List<PolicyResult> policies, String note) {}

    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final UUID PUBLIC = new UUID(0, 0);

    public Result run(Params p) {
        List<PolicyResult> out = new ArrayList<>();
        for (Policy policy : Policy.values()) {
            int cancel = 0, recovered = 0, attended = 0, offers = 0, expired = 0, declined = 0;
            double min = 1, max = 0;
            for (int s = 0; s < p.seeds(); s++) {
                Tally t = runSeed(p, policy, p.firstSeed() + s);
                cancel += t.cancellations;
                recovered += t.recovered;
                attended += t.attended;
                offers += t.offers;
                expired += t.expired;
                declined += t.declined;
                double rate = t.cancellations == 0 ? 0 : (double) t.attended / t.cancellations;
                min = Math.min(min, rate);
                max = Math.max(max, rate);
            }
            out.add(new PolicyResult(policy, cancel, recovered, attended, offers, expired, declined,
                    ratio(recovered, cancel), ratio(attended, cancel), round(min), round(max)));
        }
        return new Result(p, out, "Synthetic data only. Rates are attended (or recovered) visits per cancelled visit.");
    }

    private static final class Tally {
        int cancellations, recovered, attended, offers, expired, declined;
    }

    /**
     * One seed. The random stream for cancellations is shared between policies (same seed, same cancellations),
     * and each candidate's behaviour is a function of (seed, vacancy, patient), so policies are compared on the
     * same world rather than on different luck.
     */
    private Tally runSeed(Params p, Policy policy, long seed) {
        SplittableRandom world = new SplittableRandom(seed);
        RecoveryEngine engine = new RecoveryEngine(policyFor(policy));
        Tally t = new Tally();
        LocalDate day0 = LocalDate.of(2027, 6, 1);
        List<UUID> doctors = new ArrayList<>();
        for (int d = 0; d < p.doctors(); d++) doctors.add(new UUID(seed, d));

        for (int day = 0; day < p.days(); day++) {
            LocalDate date = day0.plusDays(day);
            Instant dayStart = date.atTime(LocalTime.of(9, 0)).atZone(ZONE).toInstant();
            Map<UUID, Integer> offersToday = new HashMap<>();
            for (UUID doctor : doctors) {
                List<WaitEntry> queue = waitlist(p, doctor, date, dayStart, world);
                Set<UUID> fulfilled = new HashSet<>();
                for (int slot = 0; slot < p.slotsPerDoctorPerDay(); slot++) {
                    Instant start = dayStart.plus(Duration.ofMinutes(30L * slot));
                    if (world.nextDouble() >= p.cancelRate()) continue;
                    t.cancellations++;
                    // Lead time between the cancellation and the visit: 15 minutes to 48 hours.
                    double leadHours = 0.25 + world.nextDouble() * 47.75;
                    Instant cancelledAt = start.minus(Duration.ofMinutes((long) (leadHours * 60)));
                    Vacancy vacancy = new Vacancy(new UUID(seed, 1000L * day + 100L * doctors.indexOf(doctor) + slot),
                            new UUID(~seed, 1000L * day + 100L * doctors.indexOf(doctor) + slot), doctor, start, start.plus(Duration.ofMinutes(30)));
                    Outcome o = policy == Policy.PUBLIC_ONLY
                            ? publicRelease(p, cancelledAt, start, behaviour(seed, vacancy.id(), PUBLIC))
                            : recover(p, engine, vacancy, cancelledAt, queue, fulfilled, offersToday, seed, t);
                    if (o != Outcome.EMPTY) {
                        t.recovered++;
                        double show = o == Outcome.WAITLIST ? p.showRateWaitlist() : p.showRatePublic();
                        if (behaviour(seed, vacancy.id(), vacancy.slotId()).nextDouble() < show) t.attended++;
                    }
                }
            }
        }
        return t;
    }

    private enum Outcome { WAITLIST, PUBLIC, EMPTY }

    /** Waiting-list recovery: the engine picks, the synthetic patient replies (or not) within the window. */
    private Outcome recover(Params p, RecoveryEngine engine, Vacancy vacancy, Instant now, List<WaitEntry> queue,
                            Set<UUID> fulfilled, Map<UUID, Integer> offersToday, long seed, Tally t) {
        Set<UUID> offered = new HashSet<>();
        Instant clock = now;
        for (int guard = 0; guard < 50; guard++) {
            Map<UUID, PatientState> states = new HashMap<>();
            List<WaitEntry> open = new ArrayList<>();
            for (WaitEntry e : queue) {
                if (fulfilled.contains(e.id())) continue;
                open.add(e);
                states.put(e.patientId(), new PatientState(e.patientId(), List.of(), false,
                        offersToday.getOrDefault(e.patientId(), 0)));
            }
            List<WaitEntry> ranked = engine.rankEligible(open, vacancy, states, new OfferHistory(offered));
            NextStep step = engine.nextStep(clock, vacancy, ranked);
            switch (step) {
                case NextStep.MakeOffer offer -> {
                    t.offers++;
                    UUID patient = offer.entry().patientId();
                    offered.add(patient);
                    offersToday.merge(patient, 1, Integer::sum);
                    SplittableRandom who = behaviour(seed, vacancy.id(), patient);
                    boolean accepts = who.nextDouble() < p.acceptRate();
                    double reply = -p.meanReplyMinutes() * Math.log(1 - who.nextDouble());
                    Instant repliedAt = clock.plus(Duration.ofSeconds((long) (reply * 60)));
                    if (repliedAt.isAfter(offer.expiresAt())) {
                        t.expired++;
                        clock = offer.expiresAt();
                    } else if (!accepts) {
                        t.declined++;
                        clock = repliedAt;
                    } else {
                        fulfilled.add(offer.entry().id());
                        return Outcome.WAITLIST;
                    }
                }
                case NextStep.ReleaseToPublic r -> {
                    return publicRelease(p, clock, vacancy.start(), behaviour(seed, vacancy.id(), PUBLIC));
                }
                case NextStep.WaitUntil w -> throw new IllegalStateException("simulated patients use the inbox");
                case NextStep.AwaitStartThenUnfilled a -> {
                    return Outcome.EMPTY;
                }
                case NextStep.CloseUnfilled c -> {
                    return Outcome.EMPTY;
                }
            }
        }
        return Outcome.EMPTY;
    }

    /** Public search fills an opening with a probability that grows with the time left before the cutoff. */
    private Outcome publicRelease(Params p, Instant now, Instant start, SplittableRandom world) {
        double hoursLeft = Duration.between(now, start.minus(Duration.ofMinutes(20))).toMinutes() / 60.0;
        if (hoursLeft <= 0) return Outcome.EMPTY;
        double fill = 1 - Math.pow(1 - p.publicFillPerHourOfLead(), hoursLeft);
        return world.nextDouble() < fill ? Outcome.PUBLIC : Outcome.EMPTY;
    }

    /** A synthetic waiting list for one doctor and day: NEW entries over the whole day, with random notice. */
    private List<WaitEntry> waitlist(Params p, UUID doctor, LocalDate date, Instant dayStart, SplittableRandom world) {
        List<WaitEntry> out = new ArrayList<>();
        for (int i = 0; i < p.waitlistPerDoctor(); i++) {
            int notice = new int[] {0, 30, 60, 120}[world.nextInt(4)];
            out.add(new WaitEntry(new UUID(world.nextLong(), world.nextLong()),
                    new UUID(world.nextLong(), world.nextLong()), doctor, EntryType.NEW, EntryStatus.ACTIVE,
                    true, date.minusDays(3), date.plusDays(3), List.of(), notice, Channel.INBOX,
                    dayStart.minus(Duration.ofDays(5)).plus(Duration.ofMinutes(i)), null));
        }
        return out;
    }

    private static SplittableRandom behaviour(long seed, UUID vacancy, UUID patient) {
        return new SplittableRandom(seed * 31 + vacancy.hashCode() * 17L + patient.hashCode());
    }

    private static RecoveryPolicy policyFor(Policy policy) {
        RecoveryPolicy base = RecoveryPolicy.defaults();
        return switch (policy) {
            case OFFER_5M -> base.withOfferWindow(Duration.ofMinutes(5));
            case OFFER_15M -> base.withOfferWindow(Duration.ofMinutes(15));
            case PUBLIC_ONLY -> base;
        };
    }

    private static double ratio(int a, int b) {
        return b == 0 ? 0 : round((double) a / b);
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
