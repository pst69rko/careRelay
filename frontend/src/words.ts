import type { BoardItem } from './api/types';

/** How a status reads: "on" for normal, "warn" for something waiting on a person, "quiet" for finished. */
export type Tone = 'on' | 'warn' | 'quiet';
type Word = [label: string, tone: Tone];

export function humanize(code: string | null | undefined): string {
  if (!code) return '';
  const s = code.toLowerCase().replace(/_/g, ' ');
  return s.charAt(0).toUpperCase() + s.slice(1);
}

const word = (map: Record<string, Word>, code: string): Word => map[code] ?? [humanize(code), 'quiet'];

const VISIT: Record<string, Word> = {
  BOOKED: ['Booked', 'on'],
  CHECKED_IN: ['Checked in', 'on'],
  IN_PROGRESS: ['With the doctor', 'on'],
  COMPLETED: ['Completed', 'quiet'],
  NO_SHOW: ['Missed', 'quiet'],
  LEFT_UNSEEN: ['Left before being seen', 'quiet'],
  CANCELLED_PATIENT: ['Cancelled by the patient', 'quiet'],
  CANCELLED_PROVIDER: ['Cancelled by the clinic', 'quiet'],
  MOVED: ['Moved', 'quiet'],
};
export const visitWord = (status: string) => word(VISIT, status);

/** The same status, addressed to the patient. */
export const myVisitWord = (status: string): Word =>
  status === 'CANCELLED_PATIENT' ? ['You cancelled', 'quiet'] : visitWord(status);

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
  NO_SHOW: 'Recorded as missed',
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
  DOCTOR_LEAVE: 'Doctor on leave',
  DOCTOR_SICK: 'Doctor unwell',
  PROVIDER_CANCEL: 'Clinic cancels one visit',
  CLINIC_CLOSURE: 'Clinic closed',
};
export const reasonWord = (code: string) => REASON[code] ?? humanize(code);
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
export const KIND: Record<string, string> = { CLINIC: 'Clinic', HOSPITAL: 'Hospital' };

const CONTACT_BY: Record<string, string> = { INBOX: 'inbox', CALL: 'phone', WHATSAPP: 'WhatsApp' };
export const contactBy = (channel: string | null) => CONTACT_BY[channel ?? 'INBOX'] ?? humanize(channel);

/** How one time on the clinic's day looks and reads, for the front desk grid and the one-day schedule. */
export type SlotLook = 'free' | 'booked' | 'in' | 'done' | 'hold' | 'review' | 'off';
export interface SlotWords { look: SlotLook; who: string; state: string; tone: Tone; short: string }

export function describeSlot(it: BoardItem, clock: (iso: string) => string): SlotWords {
  const v = it.visit;
  if (v) {
    const [label, tone] = visitWord(v.status);
    if (v.status === 'BOOKED' && it.slotStatus === 'BLOCKED')
      return { look: 'review', who: v.patientAlias, state: 'Needs a new time', tone: 'warn', short: 'New time' };
    if (it.flags.includes('OUTCOME_UNKNOWN'))
      return { look: 'review', who: v.patientAlias, state: 'Outcome not recorded', tone: 'warn', short: 'Record' };
    if (v.status === 'BOOKED') return { look: 'booked', who: v.patientAlias, state: label, tone, short: 'Booked' };
    if (v.status === 'CHECKED_IN' || v.status === 'IN_PROGRESS') {
      const late = it.flags.includes('OVERDUE');
      return { look: 'in', who: v.patientAlias, state: late ? `${label}, running over` : label, tone: late ? 'warn' : tone,
        short: v.status === 'CHECKED_IN' ? 'Arrived' : 'Being seen' };
    }
    if (v.status === 'CANCELLED_PROVIDER') return { look: 'off', who: v.patientAlias, state: label, tone, short: 'Cancelled' };
    return { look: 'done', who: v.patientAlias, state: label, tone,
      short: v.status === 'COMPLETED' ? 'Done' : v.status === 'NO_SHOW' ? 'Missed' : 'Left' };
  }
  const r = it.reservation;
  if (r) {
    const state = r.kind === 'OFFER' ? 'Offer open' : r.kind === 'PROPOSAL' ? 'New time suggested' : 'Booking now';
    return { look: 'hold', who: r.patientAlias, state, tone: 'warn', short: `Until ${clock(r.expiresAt)}` };
  }
  switch (it.slotStatus) {
    case 'AVAILABLE': return { look: 'free', who: '', state: 'Free', tone: 'quiet', short: '' };
    case 'REVIEW': return { look: 'review', who: 'Freed time', state: 'Waiting for a decision', tone: 'warn', short: 'Review' };
    case 'RECOVERY': return { look: 'hold', who: 'Freed time', state: 'Finding the next person', tone: 'warn', short: 'Refilling' };
    case 'OFFERED': return { look: 'hold', who: 'Held for the waiting list', state: 'Offer open', tone: 'warn', short: 'Offered' };
    case 'HELD': return { look: 'hold', who: 'Held for a patient', state: 'Booking now', tone: 'warn', short: 'Held' };
    case 'BLOCKED': return { look: 'off', who: '', state: 'Blocked', tone: 'quiet', short: '' };
    default: return { look: 'off', who: '', state: humanize(it.slotStatus), tone: 'quiet', short: '' };
  }
}
