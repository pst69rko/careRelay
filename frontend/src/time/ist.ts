import { formatInTimeZone } from 'date-fns-tz';
import { addDays } from 'date-fns';
import { serverOffset } from '../api/client';

/** Every displayed time is clinic time (Asia/Kolkata) with an "IST" suffix, never the browser's zone. */
export const CLINIC_ZONE = 'Asia/Kolkata';

export function serverNow(): Date {
  return new Date(Date.now() + serverOffset());
}

/** "09:30" */
export function timeIst(iso: string): string {
  return formatInTimeZone(new Date(iso), CLINIC_ZONE, 'HH:mm');
}

/** "09:30-10:00 IST" */
export function rangeIst(startIso: string, endIso: string): string {
  return `${timeIst(startIso)}-${timeIst(endIso)} IST`;
}

/** "Monday 14 June" */
export function dayLabel(isoOrDate: string): string {
  const d = isoOrDate.length === 10 ? new Date(isoOrDate + 'T12:00:00+05:30') : new Date(isoOrDate);
  return formatInTimeZone(d, CLINIC_ZONE, 'EEEE d MMMM');
}

/** Clinic-local date key "2027-06-14" of an instant. */
export function istDate(iso: string | Date): string {
  return formatInTimeZone(typeof iso === 'string' ? new Date(iso) : iso, CLINIC_ZONE, 'yyyy-MM-dd');
}

/** The next n clinic-local dates starting today (by server time). */
export function nextIstDates(n: number, from: Date = serverNow()): string[] {
  const today = istDate(from);
  const noon = new Date(today + 'T12:00:00+05:30');
  return Array.from({ length: n }, (_, i) => istDate(addDays(noon, i)));
}

/** "Mon 14" for day pills. */
export function shortDay(date: string): string {
  return formatInTimeZone(new Date(date + 'T12:00:00+05:30'), CLINIC_ZONE, 'EEE d');
}

export function groupByIstDate<T extends { startAt: string }>(items: T[]): [string, T[]][] {
  const map = new Map<string, T[]>();
  for (const it of items) {
    const key = istDate(it.startAt);
    const list = map.get(key) ?? [];
    list.push(it);
    map.set(key, list);
  }
  return [...map.entries()];
}

export const WEEKDAYS = ['', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];

/** "Mon 14 Jun, 09:30 IST" */
export function whenIst(iso: string): string {
  return formatInTimeZone(new Date(iso), CLINIC_ZONE, 'EEE d MMM, HH:mm') + ' IST';
}

/** "Mon 14 Jun 09:30-10:00 IST" */
export function slotLabel(startIso: string, endIso: string): string {
  return formatInTimeZone(new Date(startIso), CLINIC_ZONE, 'EEE d MMM ') + rangeIst(startIso, endIso);
}

/** Today's clinic-local date by server time. */
export function todayIst(): string {
  return istDate(serverNow());
}
