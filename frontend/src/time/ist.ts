import { formatInTimeZone } from 'date-fns-tz';
import { serverOffset } from '../api/client';

/** Every displayed time is clinic time (Asia/Kolkata), never the browser's zone. The account menu says so once. */
export const CLINIC_ZONE = 'Asia/Kolkata';

export function serverNow(): Date {
  return new Date(Date.now() + serverOffset());
}

/** An instant, or a clinic-local date ("2027-06-14", read as midday so no zone can shift it). */
function instant(isoOrDate: string): Date {
  return isoOrDate.length === 10 ? new Date(isoOrDate + 'T12:00:00+05:30') : new Date(isoOrDate);
}

const format = (isoOrDate: string, pattern: string) => formatInTimeZone(instant(isoOrDate), CLINIC_ZONE, pattern);

/** "09:30" */
export function timeIst(iso: string): string {
  return format(iso, 'HH:mm');
}

/** "Monday 14 June" */
export function dayLabel(isoOrDate: string): string {
  return format(isoOrDate, 'EEEE d MMMM');
}

/** "Mon 14 June" */
export function shortDay(isoOrDate: string): string {
  return format(isoOrDate, 'EEE d MMMM');
}

/** "Monday 14 June, 09:30" */
export function whenIst(iso: string): string {
  return format(iso, 'EEEE d MMMM, HH:mm');
}

/** "Monday 14 June at 09:30", inside a sentence. */
export function dayAt(iso: string): string {
  return `${dayLabel(iso)} at ${timeIst(iso)}`;
}

/** "Mon 14 June, 09:30" */
export function shortWhen(iso: string): string {
  return format(iso, 'EEE d MMMM, HH:mm');
}

/** Clinic-local date key "2027-06-14" of an instant. */
export function istDate(iso: string | Date): string {
  return formatInTimeZone(typeof iso === 'string' ? new Date(iso) : iso, CLINIC_ZONE, 'yyyy-MM-dd');
}

/** Today's clinic-local date by server time. */
export function todayIst(): string {
  return istDate(serverNow());
}

export const addMinutes = (iso: string, n: number) => new Date(new Date(iso).getTime() + n * 60_000);

/** Minutes since midnight, clinic time; a time that ends at midnight counts as the end of the day. */
export function minuteOf(iso: string, end = false): number {
  const m = Number(timeIst(iso).slice(0, 2)) * 60 + Number(timeIst(iso).slice(3));
  return end && m === 0 ? 1440 : m;
}

/** Adds whole days to a clinic-local date. */
export function addDays(date: string, n: number): string {
  const d = new Date(date + 'T00:00:00Z');
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}


export function greeting(): string {
  const hour = Math.floor(minuteOf(serverNow().toISOString()) / 60);
  return hour < 12 ? 'Good morning' : hour < 17 ? 'Good afternoon' : 'Good evening';
}

/** "today at 11:30", "tomorrow at 09:00" or "on Monday 14 June at 09:30" */
export function relativeWhen(iso: string): string {
  const day = istDate(iso);
  const today = todayIst();
  const lead = day === today ? 'today' : day === addDays(today, 1) ? 'tomorrow' : `on ${dayLabel(iso)}`;
  return `${lead} at ${timeIst(iso)}`;
}

/** "Today, 10 June" for today, otherwise "Mon 14 June"; used by the date fields. */
export function dateFieldLabel(date: string): string {
  return date === todayIst() ? `Today, ${format(date, 'd MMMM')}` : shortDay(date);
}

export const WEEKDAYS = ['', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
