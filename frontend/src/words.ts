import type { BoardItem, WaitWindow } from './api/types';

/** How a status reads: "on" for normal, "warn" for something waiting on a person, "quiet" for finished. */
export type Tone = 'on' | 'warn' | 'quiet';
type Word = [label: string, tone: Tone];

export function humanize(code: string | null | undefined): string {
  if (!code) return '';
  const s = code.toLowerCase().replace(/_/g, ' ');
  return s.charAt(0).toUpperCase() + s.slice(1);
}

const word = (map: Record<string, Word>, code: string): Word => map[code] ?? [humanize(code), 'quiet'];

/**
 * The clinic asked for three statuses and no more. The server keeps finer states (checked in, did not come, moved);
 * here each one reads as one of the three.
 */
const ACTIVE = ['BOOKED', 'CHECKED_IN', 'IN_PROGRESS'];
export const isActive = (status: string) => ACTIVE.includes(status);
export function visitWord(status: string): Word {
  if (isActive(status)) return ['Scheduled', 'on'];
  return status === 'COMPLETED' ? ['Completed', 'quiet'] : ['Cancelled', 'warn'];
}

/** The visit lengths a clinic can choose. */
export const LENGTHS = [30, 60, 90];
/** Those that a doctor's own times can be joined into. */
export function lengthsFor(base: number): number[] {
  const fit = LENGTHS.filter((n) => n % base === 0);
  return fit.length ? fit : [base];
}
export function lengthWord(minutes: number): string {
  return ({ 30: 'half an hour', 60: '1 hour', 90: '1½ hours' } as Record<number, string>)[minutes] ?? `${minutes} minutes`;
}

export const firstName = (name: string) => name.split(' ')[0];

const VISIT_EVENT: Record<string, string> = {
  VISIT_BOOKED: 'Visit booked',
  BOOKING_CONFIRMED: 'Visit booked',
  VISIT_MOVED: 'Moved to another time',
  BOOKING_MOVED: 'Moved to another time',
  VISIT_CANCELLED: 'Visit cancelled',
  BOOKING_CANCELLED: 'Visit cancelled',
  VISIT_CANCELLED_PROVIDER: 'Cancelled by the clinic',
  VISIT_DISRUPTED: 'The doctor became unavailable',
  VISIT_CHECKED_IN: 'Checked in',
  CHECKED_IN: 'Checked in',
  IN_PROGRESS: 'Visit started',
  COMPLETED: 'Visit completed',
  NO_SHOW: 'The patient did not come',
  LEFT_UNSEEN: 'Left before being seen',
};

/** One line of a visit's history: what happened, preferring the state it led to for plain transitions. */
export function visitEvent(event: string, toStatus: string | null): string {
  if (VISIT_EVENT[event]) return VISIT_EVENT[event];
  if (toStatus === 'BOOKED') return 'Check-in undone';
  return (toStatus && VISIT_EVENT[toStatus]) || humanize(event);
}

const REASON: Record<string, string> = {
  PATIENT_UNWELL: 'unwell',
  PATIENT_CONFLICT: 'something else came up',
  PATIENT_OTHER: 'other reason',
  DOCTOR_UNAVAILABLE: 'The doctor is not available',
  CLINIC_OTHER: 'Another reason',
  DID_NOT_COME: 'The patient did not come',
  DOCTOR_LEAVE: 'Doctor on leave',
  DOCTOR_SICK: 'Doctor unwell',
  PROVIDER_CANCEL: 'Clinic cancels one visit',
  CLINIC_CLOSURE: 'Clinic closed',
};
export const reasonWord = (code: string) => REASON[code] ?? humanize(code);
/** Why the administrator cancels an appointment. */
export const CANCEL_REASONS: [string, string][] = [
  ['PATIENT_OTHER', 'The patient asked to cancel'], ['DOCTOR_UNAVAILABLE', 'The doctor is not available'],
  ['DID_NOT_COME', 'The patient did not come'], ['CLINIC_OTHER', 'Another reason'],
];
export const ABSENCE_REASONS = ['DOCTOR_LEAVE', 'DOCTOR_SICK', 'PROVIDER_CANCEL', 'CLINIC_CLOSURE'];

const CHANNEL: Record<string, string> = {
  SELF: 'booked online',
  STAFF: 'booked by the clinic',
  WAITLIST: 'booked from the waiting list',
  PROPOSAL: 'booked from a suggested time',
  WALK_IN: 'walk-in',
};
export const bookedBy = (channel: string) => CHANNEL[channel] ?? humanize(channel);

export const CONTACT: [string, string][] = [
  ['NOT_CONTACTED', 'Not contacted'], ['ATTEMPTED', 'Attempted'], ['REACHED', 'Reached'],
];
export const FOLLOW_UP: [string, string][] = [
  ['PATIENT_WILL_CALL', 'Patient will call'], ['REFERRED_OTHER_DOCTOR', 'Referred to another doctor'],
  ['NO_FURTHER_ACTION', 'Nothing more to do'], ['PATIENT_UNREACHABLE', 'Could not reach the patient'],
];
export const CALL_OUTCOMES: [string, string][] = [
  ['REACHED_ACCEPTED', 'Yes, book it'], ['REACHED_DECLINED', 'No, pass it on'], ['NO_ANSWER', 'No answer'],
  ['LEFT_MESSAGE', 'Left a message'], ['WRONG_NUMBER', 'Wrong number'],
];
export const labelOf = (list: [string, string][], code: string | null) =>
  list.find(([c]) => c === code)?.[1] ?? humanize(code);

const JOB: Record<string, Word> = {
  PENDING: ['Waiting', 'quiet'],
  CLAIMED: ['Running', 'on'],
  DONE: ['Done', 'on'],
  FAILED: ['Failed', 'warn'],
  SKIPPED: ['Skipped', 'quiet'],
};
export const jobWord = (status: string) => word(JOB, status);

const MESSAGE: Record<string, Word> = {
  QUEUED: ['Sending', 'quiet'],
  SENT: ['Sent', 'on'],
  DELIVERED: ['Delivered', 'on'],
  READ: ['Read', 'on'],
  FAILED: ['Not delivered', 'warn'],
  SKIPPED: ['Not sent, no longer needed', 'quiet'],
};
export const messageWord = (status: string) => word(MESSAGE, status);

const BILL: Record<string, Word> = {
  UNPAID: ['Not paid', 'warn'],
  PART_PAID: ['Partly paid', 'warn'],
  PAID: ['Paid', 'on'],
  CANCELLED: ['Cancelled', 'quiet'],
};
export const billWord = (status: string) => word(BILL, status);
export const PAY_METHODS: [string, string][] = [['UPI', 'UPI'], ['CASH', 'Cash'], ['CARD', 'Card'], ['OTHER', 'Other']];
export const rupees = (n: number) => new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' }).format(n);

const REQUEST: Record<string, Word> = {
  PENDING: ['Waiting for a decision', 'warn'],
  NEEDS_INFO: ['Waiting for the clinic', 'quiet'],
  APPROVED: ['Approved', 'on'],
  REJECTED: ['Not approved', 'quiet'],
};
export const requestWord = (status: string) => word(REQUEST, status);
export const KIND: Record<string, string> = { CLINIC: 'Clinic', HOSPITAL: 'Hospital', MULTI_SPECIALTY: 'Multi-specialty hospital' };

const CONTACT_BY: Record<string, string> = { INBOX: 'inbox', CALL: 'phone', WHATSAPP: 'WhatsApp' };
export const contactBy = (channel: string | null) => CONTACT_BY[channel ?? 'INBOX'] ?? humanize(channel);

/** When someone on a waiting list can come. The desk offers three choices; a patient can name exact hours. */
export type WhenChoice = 'ANY' | 'MORNING' | 'AFTERNOON';
export const WHEN: [WhenChoice, string][] = [['ANY', 'Any time'], ['MORNING', 'Morning'], ['AFTERNOON', 'Afternoon']];
const NOON = '13:00';
export function windowsFor(when: WhenChoice): WaitWindow[] {
  if (when === 'ANY') return [];
  return [1, 2, 3, 4, 5, 6, 7].map((weekday) => ({ weekday, ...(when === 'MORNING' ? { from: '06:00', to: NOON } : { from: NOON, to: '22:00' }) }));
}
export function whenWord(windows: WaitWindow[]): string {
  if (windows.length === 0) return 'Any time';
  if (windows.every((w) => w.to.slice(0, 5) <= NOON)) return 'Morning';
  return windows.every((w) => w.from.slice(0, 5) >= '12:00') ? 'Afternoon' : 'Some times';
}

/** How one time on the clinic's day looks and reads, for the front desk, Bookings and the one-day schedule. */
export type SlotLook = 'free' | 'booked' | 'done' | 'canc' | 'asked' | 'off';
export interface SlotWords { look: SlotLook; who: string; state: string; tone: Tone; note: string }

export function describeSlot(it: BoardItem): SlotWords {
  const v = it.visit;
  const r = it.reservation;
  const cancelled = { look: 'canc' as const, state: 'Cancelled', tone: 'warn' as const };
  if (v && (isActive(v.status) || v.status === 'COMPLETED')) {
    if (v.status === 'BOOKED' && it.slotStatus === 'BLOCKED') return { ...cancelled, who: v.patientAlias, note: 'Needs a new time' };
    const [state, tone] = visitWord(v.status);
    return { look: v.status === 'COMPLETED' ? 'done' : 'booked', who: v.patientAlias, state, tone, note: '' };
  }
  if (r?.kind === 'OFFER') {
    return { ...cancelled, look: 'asked', who: v?.patientAlias ?? r.patientAlias,
      note: r.channel === 'CALL' ? `Call ${firstName(r.patientAlias)} about this time` : `${firstName(r.patientAlias)} is asked on WhatsApp` };
  }
  if (r) return { look: 'asked', who: r.patientAlias, state: r.kind === 'PROPOSAL' ? 'New time suggested' : 'Being booked now', tone: 'warn', note: '' };
  if (v) return { ...cancelled, who: v.patientAlias, note: it.vacancy?.status === 'RECOVERY' ? 'Choose someone from the waiting list' : '' };
  switch (it.slotStatus) {
    case 'AVAILABLE': return { look: 'free', who: '', state: 'Free', tone: 'quiet', note: '' };
    // freed because the patient moved: nobody cancelled, but the time is just as open to be filled
    case 'REVIEW': case 'RECOVERY': return { ...cancelled, who: 'Patient moved', note: 'Choose someone from the waiting list' };
    case 'BLOCKED': return { look: 'off', who: '', state: 'Time off', tone: 'quiet', note: '' };
    default: return { look: 'off', who: '', state: 'Not free', tone: 'quiet', note: '' };
  }
}
