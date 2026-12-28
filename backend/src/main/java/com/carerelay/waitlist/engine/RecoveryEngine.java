package com.carerelay.waitlist.engine;

import com.carerelay.waitlist.engine.Model.EntryType;
import com.carerelay.waitlist.engine.Model.OfferHistory;
import com.carerelay.waitlist.engine.Model.PatientState;
import com.carerelay.waitlist.engine.Model.Vacancy;
import com.carerelay.waitlist.engine.Model.WaitEntry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Cancellation recovery engine (spec 8): three pure, side-effect-free functions plus the deadline rule.
 * <ul>
 *   <li>{@link #offerDeadline}: how long one candidate may have to reply (Strategy: the policy's numbers);</li>
 *   <li>{@link #exclusionFor}: the eleven eligibility checks (Chain of Responsibility, {@link EligibilityRule});</li>
 *   <li>{@link #rankEligible}: FIFO by join time, one entry per patient (Strategy: shared or split queue, A-03);</li>
 *   <li>{@link #nextStep}: offer to the first candidate with enough time, else release to public.</li>
 * </ul>
 */
public final class RecoveryEngine {
    private final RecoveryPolicy policy;

    public RecoveryEngine(RecoveryPolicy policy) {
        this.policy = policy;
    }

    public RecoveryPolicy policy() {
        return policy;
    }

    /**
     * latestReply = start - max(cutoff, notice); expiry = min(now + window, latestReply). Fewer than the minimum
     * reply minutes left: skip (exactly the minimum still gets an offer, A-05).
     */
    public Deadline offerDeadline(Instant now, Instant slotStart, int noticeMinutes) {
        return offerDeadline(now, slotStart, noticeMinutes, Model.Channel.INBOX);
    }

    public Deadline offerDeadline(Instant now, Instant slotStart, int noticeMinutes, Model.Channel channel) {
        if (!now.isBefore(slotStart.minus(policy.bookingCutoff()))) return new Deadline.CutoffPassed();
        Duration lead = Duration.ofMinutes(noticeMinutes);
        if (lead.compareTo(policy.bookingCutoff()) < 0) lead = policy.bookingCutoff();
        Instant latestReply = slotStart.minus(lead);
        Instant byWindow = now.plus(policy.windowFor(channel));
        Instant expiry = byWindow.isBefore(latestReply) ? byWindow : latestReply;
        Duration remaining = Duration.between(now, expiry);
        if (remaining.compareTo(policy.minReplyTime()) < 0) return new Deadline.Skip(remaining);
        return new Deadline.OfferUntil(expiry);
    }

    public boolean recoveryCutoffPassed(Instant now, Instant start) {
        return !now.isBefore(start.minus(policy.bookingCutoff()));
    }

    public Optional<Exclusion> exclusionFor(WaitEntry entry, Vacancy vacancy, PatientState patient,
                                            OfferHistory history) {
        return EligibilityRule.firstFailure(new EligibilityRule.Candidate(entry, vacancy,
                patient == null ? PatientState.empty(entry.patientId()) : patient, history, policy));
    }

    /** The hours somebody can come and the daily limit guide the engine; an administrator may ask regardless. */
    private static final Set<Exclusion> STAFF_JUDGES = Set.of(Exclusion.OUTSIDE_WINDOWS, Exclusion.DAILY_LIMIT);

    /** Why an administrator cannot ask this person. {@code history} holds only those who said no. */
    public Optional<Exclusion> exclusionForStaff(WaitEntry entry, Vacancy vacancy, PatientState patient,
                                                 OfferHistory history) {
        return EligibilityRule.firstFailure(new EligibilityRule.Candidate(entry, vacancy, patient, history, policy),
                STAFF_JUDGES);
    }

    /** The time lies inside the hours this person said they can come. */
    public boolean fitsWindows(WaitEntry entry, Vacancy vacancy) {
        return !EligibilityRule.Rules.outsideWindows(new EligibilityRule.Candidate(entry, vacancy, null, null, policy));
    }

    /** Staff may ask until the time starts; only an answer that could not come in time is pointless. */
    public Deadline staffDeadline(Instant now, Instant slotStart, Duration window) {
        Instant expiry = now.plus(window).isBefore(slotStart) ? now.plus(window) : slotStart;
        Duration remaining = Duration.between(now, expiry);
        return remaining.compareTo(policy.minReplyTime()) < 0 ? new Deadline.Skip(remaining)
                : new Deadline.OfferUntil(expiry);
    }

    /**
     * Eligible entries in queue order: joined_at then id (R1). If a patient has several eligible entries only the
     * earliest-joined one is kept (A-22). With a split queue, NEW entries come before EARLIER ones (A-03 off).
     */
    public List<WaitEntry> rankEligible(List<WaitEntry> entries, Vacancy vacancy, Map<UUID, PatientState> patients,
                                        OfferHistory history) {
        Comparator<WaitEntry> fifo = Comparator.comparing(WaitEntry::joinedAt).thenComparing(WaitEntry::id);
        Comparator<WaitEntry> order = policy.sharedQueue() ? fifo
                : Comparator.<WaitEntry, Boolean>comparing(e -> e.type() == EntryType.EARLIER).thenComparing(fifo);
        Set<UUID> seen = new HashSet<>();
        List<WaitEntry> out = new ArrayList<>();
        for (WaitEntry e : entries.stream().sorted(order).toList()) {
            if (exclusionFor(e, vacancy, patients.get(e.patientId()), history).isPresent()) continue;
            if (seen.add(e.patientId())) out.add(e);
        }
        return out;
    }

    /** What to do with a vacancy right now. Runs on vacancy creation and after each offer closes. */
    public NextStep nextStep(Instant now, Vacancy vacancy, List<WaitEntry> rankedEligible) {
        if (!now.isBefore(vacancy.start())) return new NextStep.CloseUnfilled();
        if (recoveryCutoffPassed(now, vacancy.start())) return new NextStep.AwaitStartThenUnfilled();
        List<WaitEntry> skipped = new ArrayList<>();
        for (WaitEntry e : rankedEligible) {
            switch (offerDeadline(now, vacancy.start(), e.noticeMinutes(), e.channel())) {
                case Deadline.OfferUntil(Instant expiresAt) -> {
                    Optional<Instant> quietEnds = e.channel() == Model.Channel.WHATSAPP
                            ? policy.quiet().endAfter(now, policy.zone()) : Optional.empty();
                    if (quietEnds.isPresent()) {
                        Instant morning = quietEnds.get();
                        // worth waiting for only if this patient still has time to answer then
                        if (offerDeadline(morning, vacancy.start(), e.noticeMinutes(), e.channel())
                                instanceof Deadline.OfferUntil) return new NextStep.WaitUntil(morning);
                        skipped.add(e);
                        continue;
                    }
                    return new NextStep.MakeOffer(e, expiresAt, e.channel(), List.copyOf(skipped));
                }
                case Deadline.Skip s -> skipped.add(e);
                case Deadline.CutoffPassed c -> {
                    return new NextStep.AwaitStartThenUnfilled();
                }
            }
        }
        return new NextStep.ReleaseToPublic(List.copyOf(skipped));
    }
}
