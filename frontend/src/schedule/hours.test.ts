import { describe, expect, it } from 'vitest';
import type { Schedule, ScheduleRule } from '../api/types';
import { describeWeek, publishRequest, weekOn, weekProblems } from './hours';

const rule = (weekday: number, localStart: string, localEnd: string, more: Partial<ScheduleRule> = {}): ScheduleRule =>
  ({ weekday, localStart, localEnd, effectiveFrom: '2027-06-01', effectiveTo: null, durationMinutes: 30, locationId: 'l1', breaks: [], ...more });

const schedule: Schedule = {
  doctorId: 'd1', scheduleVersion: 3, defaultDurationMinutes: 30,
  rules: [
    ...[1, 2, 3, 4, 5].flatMap((d) => [
      rule(d, '09:00:00', '12:00:00', { breaks: [{ localStart: '10:00:00', localEnd: '10:30:00' }] }),
      rule(d, '14:00:00', '17:00:00'),
    ]),
    rule(6, '09:00:00', '11:00:00', { effectiveFrom: '2027-07-01' }),
    rule(6, '09:00:00', '11:00:00', { effectiveFrom: '2027-05-01', effectiveTo: '2027-05-31' }),
  ],
  exceptions: [
    { id: 'x1', kind: 'HOLIDAY', startAt: '2027-06-20T00:00:00+05:30', endAt: '2027-06-21T00:00:00+05:30', reasonCode: 'HOLIDAY', absenceId: null },
    { id: 'x2', kind: 'LEAVE', startAt: '2027-06-22T00:00:00+05:30', endAt: '2027-06-23T00:00:00+05:30', reasonCode: 'DOCTOR_LEAVE', absenceId: 'a1' },
  ],
};

describe('weekly hours', () => {
  it('reads the hours in force on a date and says them in a line', () => {
    expect(describeWeek(weekOn(schedule.rules, '2027-06-10'))).toEqual([
      ['Monday to Friday', '09:00 to 12:00 and 14:00 to 17:00, break 10:00 to 10:30'],
    ]);
    expect(describeWeek(weekOn(schedule.rules, '2027-07-05'))).toHaveLength(2); // Saturdays have started
  });

  it('starts new hours on a date without touching the days before it', () => {
    const week = weekOn(schedule.rules, '2027-06-28');
    week[5] = { periods: [], breaks: [] }; // Fridays off
    const { rules } = publishRequest(schedule, week, '2027-06-28');
    const old = rules.filter((r) => r.effectiveFrom < '2027-06-28');
    const next = rules.filter((r) => r.effectiveFrom === '2027-06-28');
    expect(old.filter((r) => r.weekday === 5).map((r) => r.effectiveTo)).toEqual(['2027-06-27', '2027-06-27']);
    expect(old.find((r) => r.weekday === 6)?.effectiveTo).toBe('2027-05-31'); // already ended, unchanged
    expect(next.map((r) => r.weekday)).toEqual([1, 1, 2, 2, 3, 3, 4, 4]);
    expect(next[0].breaks).toEqual([{ localStart: '10:00', localEnd: '10:30' }]);
    expect(rules).toHaveLength(old.length + next.length); // the change planned for July is replaced
  });

  it('sends holidays back, because the API replaces them, but not time off', () => {
    const { exceptions } = publishRequest(schedule, weekOn(schedule.rules, '2027-06-28'), '2027-06-28');
    expect(exceptions.map((e) => e.id)).toEqual(['x1']);
  });

  it('explains what cannot be published', () => {
    const week = weekOn(schedule.rules, '2027-06-28');
    expect(weekProblems(week)).toEqual([]);
    week[1].breaks = [{ from: '12:30', to: '13:00' }];
    week[2].periods[1].from = '11:30';
    week[3].periods[0].to = '08:00';
    expect(weekProblems(week)).toEqual(['Monday: the break is outside the hours.', 'Tuesday: the hours overlap.', 'Wednesday: the end must be after the start.']);
  });
});
