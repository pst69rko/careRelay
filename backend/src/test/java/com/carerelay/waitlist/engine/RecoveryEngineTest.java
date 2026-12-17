package com.carerelay.waitlist.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.carerelay.waitlist.engine.Model.Channel;
import com.carerelay.waitlist.engine.Model.EntryStatus;
import com.carerelay.waitlist.engine.Model.EntryType;
import com.carerelay.waitlist.engine.Model.LocalWindow;
import com.carerelay.waitlist.engine.Model.OfferHistory;
import com.carerelay.waitlist.engine.Model.OriginalVisit;
import com.carerelay.waitlist.engine.Model.PatientState;
import com.carerelay.waitlist.engine.Model.Vacancy;
import com.carerelay.waitlist.engine.Model.VisitInterval;
import com.carerelay.waitlist.engine.Model.WaitEntry;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Plain unit tests of the pure engine (spec 8 test tables D, F and R). No Spring, no database: each runs in
 * microseconds, which is the point of keeping the rules pure (ADR 0006).
 */
class RecoveryEngineTest {
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final UUID DOCTOR = UUID.randomUUID();
    static final RecoveryEngine ENGINE = new RecoveryEngine(RecoveryPolicy.defaults());

    static Instant ist(int day, int h, int m) {
        return LocalDateTime.of(2027, 6, day, h, m).atZone(IST).toInstant();
    }

    static Vacancy vacancy(Instant start) {
        return new Vacancy(UUID.randomUUID(), UUID.randomUUID(), DOCTOR, start, start.plus(Duration.ofMinutes(30)));
    }

    static WaitEntry entry(Instant joined, int notice) {
        return new WaitEntry(UUID.randomUUID(), UUID.randomUUID(), DOCTOR, EntryType.NEW, EntryStatus.ACTIVE, true,
                LocalDate.of(2027, 6, 1), LocalDate.of(2027, 6, 30), List.of(), notice, Channel.INBOX, joined, null);
    }

    static WaitEntry with(WaitEntry e, EntryType type, OriginalVisit original) {
        return new WaitEntry(e.id(), e.patientId(), e.doctorId(), type, e.status(), e.optedIn(), e.rangeFrom(),
                e.rangeTo(), e.windows(), e.noticeMinutes(), e.channel(), e.joinedAt(), original);
    }

    @Nested
    class Deadlines {
        @Test
        void d1_farAwayVisitGetsTheFullTenMinutes() {
            Instant now = ist(10, 10, 0);
            assertThat(ENGINE.offerDeadline(now, ist(11, 11, 0), 0))
                    .isEqualTo(new Deadline.OfferUntil(now.plus(Duration.ofMinutes(10))));
        }

        @Test
        void d2_cutoffShortensTheWindow() {
            // start 10:35: latest reply = 10:15 (start - 20 min), earlier than 10:10 + 10 min
            assertThat(ENGINE.offerDeadline(ist(10, 10, 10), ist(10, 10, 35), 0))
                    .isEqualTo(new Deadline.OfferUntil(ist(10, 10, 15)));
        }

        @Test
        void d3_patientNoticeLongerThanCutoffWins() {
            // 60 minutes' notice: latest reply = 11:00 for an 12:00 visit
            assertThat(ENGINE.offerDeadline(ist(10, 10, 55), ist(10, 12, 0), 60))
                    .isEqualTo(new Deadline.OfferUntil(ist(10, 11, 0)));
        }

        @Test
        void d4_exactlyThreeMinutesStillGetsAnOffer_A05() {
            assertThat(ENGINE.offerDeadline(ist(10, 10, 12), ist(10, 10, 35), 0))
                    .isEqualTo(new Deadline.OfferUntil(ist(10, 10, 15)));
        }

        @Test
        void d5_underThreeMinutesIsSkipped() {
            Instant now = ist(10, 10, 12).plusSeconds(1);
            assertThat(ENGINE.offerDeadline(now, ist(10, 10, 35), 0)).isInstanceOf(Deadline.Skip.class);
        }

        @Test
        void d6_atTheCutoffNoOfferIsPossible() {
            assertThat(ENGINE.offerDeadline(ist(10, 10, 15), ist(10, 10, 35), 0))
                    .isInstanceOf(Deadline.CutoffPassed.class);
        }

        @Test
        void d7_longNoticeSkipsButShortNoticeCandidateStillGetsOne() {
            Instant now = ist(10, 10, 0);
            Vacancy v = vacancy(ist(10, 11, 0));
            WaitEntry longNotice = entry(ist(1, 9, 0), 120);
            WaitEntry shortNotice = entry(ist(1, 9, 5), 0);
            NextStep step = ENGINE.nextStep(now, v, List.of(longNotice, shortNotice));
            assertThat(step).isInstanceOfSatisfying(NextStep.MakeOffer.class, o -> {
                assertThat(o.entry()).isEqualTo(shortNotice);
                assertThat(o.skipped()).containsExactly(longNotice);
                assertThat(o.expiresAt()).isEqualTo(now.plus(Duration.ofMinutes(10)));
            });
        }
    }

    @Nested
    class Eligibility {
        final Vacancy v = vacancy(ist(14, 11, 0)); // Monday 14 June 11:00 IST

        Exclusion why(WaitEntry e, PatientState p, OfferHistory h) {
            return ENGINE.exclusionFor(e, v, p, h).orElse(null);
        }

        @Test
        void f1_activeOptedInSameDoctorIsEligible() {
            assertThat(why(entry(ist(1, 9, 0), 0), null, OfferHistory.none())).isNull();
        }

        @Test
        void f2_inactiveEntry() {
            WaitEntry e = entry(ist(1, 9, 0), 0);
            e = new WaitEntry(e.id(), e.patientId(), DOCTOR, EntryType.NEW, EntryStatus.WITHDRAWN, true, e.rangeFrom(),
                    e.rangeTo(), List.of(), 0, Channel.INBOX, e.joinedAt(), null);
            assertThat(why(e, null, OfferHistory.none())).isEqualTo(Exclusion.ENTRY_INACTIVE);
        }

        @Test
        void f3_otherDoctor() {
            WaitEntry e = entry(ist(1, 9, 0), 0);
            e = new WaitEntry(e.id(), e.patientId(), UUID.randomUUID(), EntryType.NEW, EntryStatus.ACTIVE, true,
                    e.rangeFrom(), e.rangeTo(), List.of(), 0, Channel.INBOX, e.joinedAt(), null);
            assertThat(why(e, null, OfferHistory.none())).isEqualTo(Exclusion.DOCTOR_MISMATCH);
        }

        @Test
        void f4_earlierEntryNeedsTheSameLength() {
            WaitEntry e = with(entry(ist(1, 9, 0), 0), EntryType.EARLIER,
                    new OriginalVisit(UUID.randomUUID(), ist(20, 11, 0), 45, true));
            assertThat(why(e, null, OfferHistory.none())).isEqualTo(Exclusion.DURATION_MISMATCH);
        }

        @Test
        void f5_dateRangeUsesTheIstDate() {
            // 00:00 IST on 1 July is 18:30 UTC on 30 June: outside a range ending 30 June
            Vacancy midnight = vacancy(LocalDateTime.of(2027, 7, 1, 0, 0).atZone(IST).toInstant());
            assertThat(ENGINE.exclusionFor(entry(ist(1, 9, 0), 0), midnight, null, OfferHistory.none()))
                    .contains(Exclusion.OUTSIDE_DATE_RANGE);
        }

        @Test
        void f6_windowMustContainTheWholeVisit() {
            WaitEntry base = entry(ist(1, 9, 0), 0);
            WaitEntry tight = new WaitEntry(base.id(), base.patientId(), DOCTOR, EntryType.NEW, EntryStatus.ACTIVE,
                    true, base.rangeFrom(), base.rangeTo(),
                    List.of(new LocalWindow(DayOfWeek.MONDAY, LocalTime.of(10, 0), LocalTime.of(11, 15))), 0,
                    Channel.INBOX, base.joinedAt(), null);
            WaitEntry fits = new WaitEntry(base.id(), base.patientId(), DOCTOR, EntryType.NEW, EntryStatus.ACTIVE,
                    true, base.rangeFrom(), base.rangeTo(),
                    List.of(new LocalWindow(DayOfWeek.MONDAY, LocalTime.of(10, 0), LocalTime.of(11, 30))), 0,
                    Channel.INBOX, base.joinedAt(), null);
            assertThat(why(tight, null, OfferHistory.none())).isEqualTo(Exclusion.OUTSIDE_WINDOWS);
            assertThat(why(fits, null, OfferHistory.none())).isNull();
        }

        @Test
        void f7_earlierMeansStrictlyBeforeTheCurrentVisit() {
            WaitEntry later = with(entry(ist(1, 9, 0), 0), EntryType.EARLIER,
                    new OriginalVisit(UUID.randomUUID(), ist(14, 11, 0), 30, true));
            WaitEntry cancelled = with(entry(ist(1, 9, 0), 0), EntryType.EARLIER,
                    new OriginalVisit(UUID.randomUUID(), ist(20, 11, 0), 30, false));
            assertThat(why(later, null, OfferHistory.none())).isEqualTo(Exclusion.NOT_EARLIER);
            assertThat(why(cancelled, null, OfferHistory.none())).isEqualTo(Exclusion.NOT_EARLIER);
        }

        @Test
        void f8_overlappingVisitExcludesButOwnVisitDoesNot() {
            UUID own = UUID.randomUUID();
            WaitEntry e = with(entry(ist(1, 9, 0), 0), EntryType.EARLIER,
                    new OriginalVisit(own, ist(20, 11, 0), 30, true));
            PatientState busy = new PatientState(e.patientId(),
                    List.of(new VisitInterval(UUID.randomUUID(), ist(14, 11, 15), ist(14, 11, 45))), false, 0);
            PatientState onlyOwn = new PatientState(e.patientId(),
                    List.of(new VisitInterval(own, ist(20, 11, 0), ist(20, 11, 30))), false, 0);
            PatientState touching = new PatientState(e.patientId(),
                    List.of(new VisitInterval(UUID.randomUUID(), ist(14, 11, 30), ist(14, 12, 0))), false, 0);
            assertThat(why(e, busy, OfferHistory.none())).isEqualTo(Exclusion.VISIT_CONFLICT);
            assertThat(why(e, onlyOwn, OfferHistory.none())).isNull();
            assertThat(why(e, touching, OfferHistory.none())).isNull(); // half-open: 11:30 end meets 11:30 start
        }

        @Test
        void f9_liveReservationAlreadyOfferedAndDailyLimit() {
            WaitEntry e = entry(ist(1, 9, 0), 0);
            assertThat(why(e, new PatientState(e.patientId(), List.of(), true, 0), OfferHistory.none()))
                    .isEqualTo(Exclusion.LIVE_RESERVATION);
            assertThat(why(e, null, new OfferHistory(Set.of(e.patientId())))).isEqualTo(Exclusion.ALREADY_OFFERED);
            assertThat(why(e, new PatientState(e.patientId(), List.of(), false, 2), OfferHistory.none()))
                    .isEqualTo(Exclusion.DAILY_LIMIT);
            assertThat(why(e, new PatientState(e.patientId(), List.of(), false, 1), OfferHistory.none())).isNull();
        }

        @Test
        void f10_firstFailureInChainOrderIsReported() {
            WaitEntry e = entry(ist(1, 9, 0), 0);
            e = new WaitEntry(e.id(), e.patientId(), UUID.randomUUID(), EntryType.NEW, EntryStatus.ACTIVE, false,
                    e.rangeFrom(), e.rangeTo(), List.of(), 0, Channel.INBOX, e.joinedAt(), null);
            assertThat(why(e, null, OfferHistory.none())).isEqualTo(Exclusion.OPTED_OUT);
            assertThat(Exclusion.VISIT_CONFLICT.isLive()).isTrue();
            assertThat(Exclusion.NOT_EARLIER.isLive()).isFalse();
        }
    }

    @Nested
    class Ranking {
        final Vacancy v = vacancy(ist(14, 11, 0));

        @Test
        void r1_fifoByJoinTimeThenId() {
            WaitEntry second = entry(ist(2, 9, 0), 0);
            WaitEntry first = entry(ist(1, 9, 0), 0);
            assertThat(ENGINE.rankEligible(List.of(second, first), v, Map.of(), OfferHistory.none()))
                    .containsExactly(first, second);
        }

        @Test
        void r2_onePlacePerPatient_A22() {
            WaitEntry a = entry(ist(1, 9, 0), 0);
            WaitEntry sameP = new WaitEntry(UUID.randomUUID(), a.patientId(), DOCTOR, EntryType.NEW,
                    EntryStatus.ACTIVE, true, a.rangeFrom(), a.rangeTo(), List.of(), 0, Channel.CALL,
                    ist(3, 9, 0), null);
            assertThat(ENGINE.rankEligible(List.of(sameP, a), v, Map.of(), OfferHistory.none())).containsExactly(a);
        }

        @Test
        void r3_splitQueuePutsNewBeforeEarlier_A03() {
            RecoveryEngine split = new RecoveryEngine(new RecoveryPolicy(Duration.ofMinutes(10),
                    Duration.ofMinutes(20), Duration.ofMinutes(3), 2, IST, false));
            WaitEntry earlier = with(entry(ist(1, 9, 0), 0), EntryType.EARLIER,
                    new OriginalVisit(UUID.randomUUID(), ist(25, 11, 0), 30, true));
            WaitEntry fresh = entry(ist(2, 9, 0), 0);
            assertThat(ENGINE.rankEligible(List.of(fresh, earlier), v, Map.of(), OfferHistory.none()))
                    .containsExactly(earlier, fresh);
            assertThat(split.rankEligible(List.of(fresh, earlier), v, Map.of(), OfferHistory.none()))
                    .containsExactly(fresh, earlier);
        }

        @Test
        void r4_noCandidatesMeansPublicRelease() {
            assertThat(ENGINE.nextStep(ist(10, 10, 0), v, List.of())).isInstanceOf(NextStep.ReleaseToPublic.class);
        }

        @Test
        void r5_afterCutoffWaitThenCloseUnfilled() {
            Vacancy soon = vacancy(ist(10, 10, 30));
            assertThat(ENGINE.nextStep(ist(10, 10, 15), soon, List.of(entry(ist(1, 9, 0), 0))))
                    .isInstanceOf(NextStep.AwaitStartThenUnfilled.class);
            assertThat(ENGINE.nextStep(ist(10, 10, 30), soon, List.of()))
                    .isInstanceOf(NextStep.CloseUnfilled.class);
        }

        @ParameterizedTest(name = "offer window {0} min, now 10:{1} → expires 10:{2}")
        @CsvSource({"5, 00, 05", "10, 00, 10", "15, 00, 15", "15, 05, 15"})
        void r6_policyVariantsOnlyChangeTheWindow(int window, int nowMin, int expMin) {
            RecoveryEngine e = new RecoveryEngine(RecoveryPolicy.defaults().withOfferWindow(Duration.ofMinutes(window)));
            Vacancy at1035 = vacancy(ist(10, 10, 35));
            assertThat(e.offerDeadline(ist(10, 10, nowMin), at1035.start(), 0))
                    .isEqualTo(new Deadline.OfferUntil(ist(10, 10, expMin)));
        }
    }
}
