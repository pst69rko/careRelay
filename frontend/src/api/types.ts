export type Role = 'PATIENT' | 'DOCTOR' | 'ADMIN';

export interface Me {
  userId: string;
  role: Role;
  clinicId: string;
  clinicName: string;
  login: string;
  profile: { patientId?: string; alias?: string; doctorId?: string; displayName?: string; specialty?: string };
  serverNow: string;
}

export interface Specialty {
  id: string;
  name: string;
  active: boolean;
}

export interface Doctor {
  id: string;
  displayName: string;
  specialtyId: string;
  specialty: string;
  location: string;
  durations: number[];
  active: boolean;
}

export interface SlotItem {
  id: string;
  startAt: string;
  endAt: string;
  durationMinutes: number;
  doctorId: string;
  doctorName: string;
  specialty: string;
  location: string;
}

export interface SlotPage {
  items: SlotItem[];
  nextCursor: string | null;
  serverNow: string;
}

export interface ScheduleRule {
  weekday: number;
  localStart: string;
  localEnd: string;
  effectiveFrom: string;
  effectiveTo: string | null;
  durationMinutes: number;
  breaks: { localStart: string; localEnd: string }[];
}

export interface Schedule {
  doctorId: string;
  scheduleVersion: number;
  defaultDurationMinutes: number;
  rules: ScheduleRule[];
  exceptions: { id: string; kind: string; startAt: string; endAt: string; reasonCode: string }[];
}

export interface DaySlots {
  doctorId: string;
  date: string;
  items: { id: string; startAt: string; endAt: string; status: string }[];
}
