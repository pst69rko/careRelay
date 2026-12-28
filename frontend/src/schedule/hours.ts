import type { Schedule, ScheduleRule } from '../api/types';
import { WEEKDAYS, addDays } from '../time/ist';

/** The weekly hours as the editor shows them: periods and breaks per weekday, 1 = Monday. No periods = closed. */
export interface Period { from: string; to: string; length: number; locationId: string | null }
export interface Break { from: string; to: string }
export interface DayPlan { periods: Period[]; breaks: Break[] }
export type Week = Record<number, DayPlan>;

const DAYS = [1, 2, 3, 4, 5, 6, 7];
const hm = (t: string) => t.slice(0, 5);
const byStart = <T extends { from: string }>(list: T[]) => [...list].sort((a, b) => a.from.localeCompare(b.from));
const minutes = (t: string) => Number(t.slice(0, 2)) * 60 + Number(t.slice(3, 5));

/** The hours in force on one date. */
export function weekOn(rules: ScheduleRule[], date: string): Week {
  const week = Object.fromEntries(DAYS.map((d) => [d, { periods: [], breaks: [] }])) as Week;
  for (const r of rules) {
    if (r.effectiveFrom > date || (r.effectiveTo && r.effectiveTo < date)) continue;
    week[r.weekday].periods.push({ from: hm(r.localStart), to: hm(r.localEnd), length: r.durationMinutes, locationId: r.locationId });
    week[r.weekday].breaks.push(...r.breaks.map((b) => ({ from: hm(b.localStart), to: hm(b.localEnd) })));
  }
  for (const d of DAYS) week[d] = { periods: byStart(week[d].periods), breaks: byStart(week[d].breaks) };
  return week;
}

/** What is wrong with the week, one sentence per problem. Empty means it can be published. */
export function weekProblems(week: Week): string[] {
  const out: string[] = [];
  for (const d of DAYS) {
    const { periods, breaks } = week[d];
    const day = WEEKDAYS[d];
    if (periods.some((p) => p.to <= p.from) || breaks.some((b) => b.to <= b.from)) {
      out.push(`${day}: the end must be after the start.`);
      continue;
    }
    const sorted = byStart(periods);
    if (sorted.some((p, i) => i > 0 && p.from < sorted[i - 1].to)) out.push(`${day}: the hours overlap.`);
    if (periods.some((p) => minutes(p.to) - minutes(p.from) < p.length)) out.push(`${day}: the hours are shorter than one visit.`);
    if (breaks.some((b) => !periods.some((p) => b.from >= p.from && b.to <= p.to))) out.push(`${day}: the break is outside the hours.`);
    const pauses = byStart(breaks);
    if (pauses.some((b, i) => i > 0 && b.from < pauses[i - 1].to)) out.push(`${day}: the breaks overlap.`);
  }
  return out;
}

/**
 * The full request for new hours that start on a date. The API replaces the whole schedule, so hours before that date
 * are sent back unchanged (cut off the day before), and so are holidays and manual blocks. Time off is kept by the server.
 */
export function publishRequest(schedule: Schedule, week: Week, start: string) {
  const dayBefore = addDays(start, -1);
  const before = schedule.rules
    .filter((r) => r.effectiveFrom < start)
    .map((r) => (r.effectiveTo && r.effectiveTo < start ? r : { ...r, effectiveTo: dayBefore }));
  const after: ScheduleRule[] = DAYS.flatMap((d) => week[d].periods.map((p) => ({
    weekday: d, localStart: p.from, localEnd: p.to, effectiveFrom: start, effectiveTo: null, durationMinutes: p.length, locationId: p.locationId,
    breaks: week[d].breaks.filter((b) => b.from >= p.from && b.to <= p.to).map((b) => ({ localStart: b.from, localEnd: b.to })),
  })));
  return { rules: [...before, ...after], exceptions: schedule.exceptions.filter((e) => !e.absenceId && e.kind !== 'LEAVE') };
}

const join = (list: string[]) => (list.length < 2 ? list.join('') : `${list.slice(0, -1).join(', ')} and ${list.at(-1)}`);

/** "09:00 to 12:00 and 14:00 to 17:00, break 10:00 to 10:30" */
export function describeDay({ periods, breaks }: DayPlan): string {
  if (periods.length === 0) return 'Closed';
  const pauses = breaks.length ? `, ${breaks.length === 1 ? 'break' : 'breaks'} ${join(breaks.map((b) => `${b.from} to ${b.to}`))}` : '';
  return join(periods.map((p) => `${p.from} to ${p.to}`)) + pauses;
}

/** Neighbouring days with the same hours share a line: ["Monday to Friday", "09:00 to 12:00 ..."]. */
export function describeWeek(week: Week): [string, string][] {
  const runs: { first: number; last: number; text: string }[] = [];
  for (const d of DAYS) {
    if (week[d].periods.length === 0) continue;
    const text = describeDay(week[d]);
    const prev = runs.at(-1);
    if (prev && prev.last === d - 1 && prev.text === text) prev.last = d;
    else runs.push({ first: d, last: d, text });
  }
  return runs.map((r) => [r.first === r.last ? WEEKDAYS[r.first] : `${WEEKDAYS[r.first]} to ${WEEKDAYS[r.last]}`, r.text]);
}
