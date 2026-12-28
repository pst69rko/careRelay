export type Role = 'PATIENT' | 'DOCTOR' | 'ADMIN' | 'PLATFORM_ADMIN';

export interface Me {
  userId: string;
  role: Role;
  clinicId: string | null;
  clinicName: string;
  clinicCity?: string | null;
  login: string;
  profile: { patientId?: string; alias?: string; doctorId?: string; displayName?: string; specialty?: string };
  serverNow: string;
}

export interface Specialty {
  id: string;
  name: string;
  active: boolean;
  version: number;
}

export interface Doctor {
  id: string;
  displayName: string;
  specialtyId: string | null;
  specialty: string | null;
  registrationNumber: string | null;
  hasSignIn: boolean;
  locationId: string;
  location: string;
  defaultDurationMinutes: number;
  durations: number[];
  active: boolean;
  version: number;
}

export interface ClinicLocation {
  id: string;
  name: string;
  addressLine: string | null;
  version: number;
}

export interface DayCount {
  date: string;
  free: number;
}

export interface SlotItem {
  id: string;
  startAt: string;
  endAt: string;
  durationMinutes: number;
  doctorId: string;
  doctorName: string;
  specialty: string | null;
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
  locationId: string | null;
  breaks: { localStart: string; localEnd: string }[];
}

export interface Schedule {
  doctorId: string;
  scheduleVersion: number;
  defaultDurationMinutes: number;
  rules: ScheduleRule[];
  exceptions: { id: string; kind: string; startAt: string; endAt: string; reasonCode: string; absenceId: string | null }[];
}

export interface SchedulePreview {
  added: { startAt: string }[];
  retired: { startAt: string }[];
  conflicts: { startAt: string; status: string }[];
  affectedBookings: number;
  unchanged: number;
}

export interface DaySlots {
  doctorId: string;
  date: string;
  items: { id: string; startAt: string; endAt: string; status: string }[];
}

// ---- Weeks 2-4 ---------------------------------------------------------------------------------------------

export interface CurrentVisit {
  id: string;
  startAt: string;
  endAt: string;
  status: string;
  referenceCode: string;
}

export interface Hold {
  holdId: string;
  kind: 'HOLD' | 'OFFER' | 'PROPOSAL';
  state: string;
  slotId: string;
  patientId: string;
  patientAlias: string;
  priorVisitId: string | null;
  caseId: string | null;
  expiresAt: string;
  serverNow: string;
  startAt: string;
  endAt: string;
  doctorId: string;
  doctorName: string;
  location: string;
  currentVisit: CurrentVisit | null;
}

export interface Booked {
  appointmentId: string;
  status: string;
  slotId: string;
  priorVisitId: string | null;
  referenceCode: string;
  startAt: string;
  endAt: string;
}

export interface Visit {
  id: string;
  referenceCode: string;
  status: string;
  startAt: string;
  endAt: string;
  durationMinutes: number;
  doctorId: string;
  doctorName: string;
  specialty: string | null;
  location: string;
  patientId: string;
  patientAlias: string;
  bookingChannel: string;
  priorId: string | null;
  earlierEntryId: string | null;
  openCase: boolean;
  version: number;
  purpose: string | null;
  messageStatus: string | null;
  outcomeCode?: string | null;
}

export interface TimelineItem {
  at: string;
  event: string;
  fromStatus: string | null;
  toStatus: string | null;
  reasonCode: string | null;
  actor: string | null;
}

export interface VisitDetail {
  visit: Visit;
  timeline: TimelineItem[];
  serverNow: string;
}

export interface WaitWindow {
  weekday: number;
  from: string;
  to: string;
}

export interface WaitEntry {
  id: string;
  type: 'NEW' | 'EARLIER';
  status: string;
  doctorId: string;
  doctorName: string;
  patientId: string;
  patientAlias: string;
  from: string;
  to: string;
  localWindows: WaitWindow[];
  noticeMinutes: number;
  channel: 'INBOX' | 'CALL' | 'WHATSAPP';
  optedIn: boolean;
  joinedAt: string;
  durationMinutes: number | null;
  originalVisit: { id: string; startAt: string; referenceCode: string } | null;
  pendingOfferId: string | null;
  version: number;
  whatsappNumber?: string | null;
  purpose?: string | null;
}

export interface Offer {
  id: string;
  status: string;
  type: 'NEW' | 'EARLIER';
  channel: string;
  offeredAt: string;
  expiresAt: string;
  startAt: string;
  endAt: string;
  durationMinutes: number;
  doctorId: string;
  doctorName: string;
  location: string;
  patientAlias: string;
  currentVisit: CurrentVisit | null;
  resultingVisitId: string | null;
  version: number;
  serverNow: string;
}

export interface InboxItem {
  id: string;
  kind: string;
  title: string;
  body: string;
  linkPath: string | null;
  createdAt: string;
  read: boolean;
}

export interface Inbox {
  items: InboxItem[];
  unreadCount: number;
  serverNow: string;
}

export interface Proposal {
  id: string;
  state: string;
  caseId: string;
  expiresAt: string;
  startAt: string;
  endAt: string;
  doctorName: string;
  location: string;
  originalVisitId: string;
  originalStartAt: string;
  referenceCode: string;
  serverNow: string;
}

export interface BoardItem {
  slotId: string;
  startAt: string;
  endAt: string;
  slotStatus: string;
  visit: { id: string; patientAlias: string; patientId: string; status: string; version: number;
    referenceCode: string; bookingChannel: string; purpose?: string | null; outcomeCode?: string | null } | null;
  reservation: { id: string; kind: string; patientAlias: string; expiresAt: string; offerId: string | null;
    channel: string | null } | null;
  vacancy: { id: string; status: string; cause: string; reviewDueAt: string | null } | null;
  flags: string[];
}

export interface Board {
  date: string;
  doctors: { doctorId: string; doctorName: string; specialty: string | null; items: BoardItem[] }[];
  openTasks: number;
  openCases: number;
  reviewVacancies: number;
  activeHolds: number;
  serverNow: string;
}

export interface Roster {
  doctorId: string;
  doctorName: string;
  date: string;
  items: { appointmentId: string; startAt: string; endAt: string; patientAlias: string; status: string;
    version: number; flags: string[]; patientId: string; purpose: string | null }[];
  serverNow: string;
}

export interface CallTask {
  id: string;
  kind: string;
  status: string;
  dueAt: string | null;
  attempts: number;
  outcome: string | null;
  offerId: string | null;
  offerStatus: string | null;
  vacancyId: string | null;
  patientId: string | null;
  patientAlias: string | null;
  slotStart: string | null;
  doctorName: string | null;
  entryType: string | null;
  version: number;
  createdAt: string;
  note: string | null;
  phone: string | null;
}

export interface Vacancy {
  id: string;
  status: string;
  cause: string;
  slotId: string;
  startAt: string;
  endAt: string;
  doctorId: string;
  doctorName: string;
  openedAt: string;
  reviewDueAt: string | null;
  releasedAt: string | null;
  filledChannel: string | null;
  sourcePatientAlias: string | null;
  pendingOfferPatientAlias: string | null;
  pendingOfferExpiresAt: string | null;
  offersMade: number;
  version: number;
  /** How many people could be asked about this time now. */
  waiting: number;
}

/** A cancelled time and the doctor's waiting list, the way the administrator chooses who to ask. */
export interface Refill {
  vacancyId: string;
  status: string;
  startAt: string;
  endAt: string;
  doctorId: string;
  open: boolean;
  asked: { offerId: string; patientId: string; name: string; channel: string; askedAt: string; expiresAt: string } | null;
  candidates: { entryId: string; patientId: string; name: string; whatsappNumber: string | null; purpose: string | null; localWindows: WaitWindow[];
    fits: boolean; standing: 'READY' | 'NO_ANSWER' | 'SAID_NO' | 'BUSY' | 'NOT_POSSIBLE' }[];
  serverNow: string;
}

export interface VisitReport {
  id: string;
  visitId: string;
  name: string;
  contentType: string;
  sizeBytes: number;
  addedAt: string;
}

export interface DisruptionCase {
  id: string;
  status: string;
  contactStatus: string;
  nextAction: string | null;
  ownerId: string | null;
  ownerLogin: string | null;
  resolution: string | null;
  followUpOutcome: string | null;
  visitId: string;
  visitStatus: string;
  patientId: string;
  patientAlias: string;
  startAt: string;
  endAt: string;
  referenceCode: string;
  doctorId: string;
  doctorName: string;
  absenceId: string;
  reasonCode: string;
  resolvedVisitId: string | null;
  resolvedStartAt: string | null;
  proposalId: string | null;
  proposalStartAt: string | null;
  proposalExpiresAt: string | null;
  createdAt: string;
  version: number;
}

export interface AffectedVisit {
  visitId: string;
  patientId: string;
  patientAlias: string;
  startAt: string;
  endAt: string;
  status: string;
  referenceCode: string;
}

export interface AbsencePreview {
  doctorId: string;
  from: string;
  to: string;
  freeSlots: number;
  holds: number;
  offers: number;
  visits: AffectedVisit[];
  activeSessions: AffectedVisit[];
  blocked: boolean;
}

export interface Absence {
  id: string;
  doctorId: string;
  doctorName: string;
  from: string;
  to: string;
  reasonCode: string;
  status: string;
  openCases: number;
  movedCases: number;
  closedCases: number;
  createdAt: string;
}

export interface Suggestion {
  caseId: string;
  visitId: string;
  patientAlias: string;
  originalStartAt: string;
  slotId: string | null;
  proposedStartAt: string | null;
  proposedEndAt: string | null;
  note: string | null;
}

export interface Ratio {
  numerator: number;
  denominator: number;
  percent: number | null;
}

export interface Report {
  from: string;
  to: string;
  evaluatedAt: string;
  utilisation: Ratio;
  providerRemovedSlots: number;
  bookingRecovery: Ratio;
  attendedRecovery: Ratio;
  replacementOutcomes: { completed: number; missed: number; unknown: number; upcoming: number };
  filledByChannel: Record<string, number>;
  earlierMoves: number;
  additionalVisits: number;
  medianDaysGained: number | null;
  offersByChannel: { channel: string; offers: number; accepted: number; declined: number; expired: number;
    revoked: number }[];
  callAttempts: number;
  uncoveredCallTasks: number;
  minutesToRefill: number | null;
  notificationsPerRecovered: number | null;
  openCases: number;
  openTasks: number;
  reviewOverdue: number;
}

export interface OpsJob {
  id: string;
  eventType: string;
  status: string;
  attempts: number;
  nextAttemptAt: string;
  lastError: string | null;
  createdAt: string;
}

export interface Ops {
  jobsByStatus: Record<string, number>;
  oldestOverdueSeconds: number | null;
  failed: OpsJob[];
  recent: OpsJob[];
  expiredHoldsAwaitingCleanup: number;
  openTasks: number;
  uncoveredCallTasks: number;
  workerPaused: boolean;
  emailEnabled: boolean;
  serverNow: string;
}

export interface WalkIn {
  id: string;
  position: number;
  patientId: string;
  patientAlias: string;
  doctorId: string | null;
  doctorName: string | null;
  note: string | null;
  status: string;
  arrivedAt: string;
  assignedVisitId: string | null;
  assignedStartAt: string | null;
  version: number;
}

export interface SimParams {
  days: number;
  seeds: number;
  firstSeed: number;
  doctors: number;
  slotsPerDoctorPerDay: number;
  cancelRate: number;
  acceptRate: number;
  meanReplyMinutes: number;
  waitlistPerDoctor: number;
  publicFillPerHourOfLead: number;
  showRateWaitlist: number;
  showRatePublic: number;
}

export interface SimPolicyResult {
  policy: 'PUBLIC_ONLY' | 'OFFER_5M' | 'OFFER_15M';
  cancellations: number;
  recovered: number;
  attended: number;
  offers: number;
  offersExpired: number;
  offersDeclined: number;
  recoveryRate: number;
  attendanceRate: number;
  minAttendanceRate: number;
  maxAttendanceRate: number;
}

export interface Experiment {
  id: string;
  createdAt: string;
  params: SimParams;
  result: { params: SimParams; policies: SimPolicyResult[]; note: string };
}

/** `alias` is the name to show: the full name, or the alias of a patient who only uses the app. */
export interface PatientSummary {
  id: string;
  alias: string;
  whatsappNumber: string | null;
  messages: 'ON' | 'OFF' | 'STOPPED';
  visits: number;
  lastVisitAt: string | null;
  nextVisitAt: string | null;
}

export interface PatientRecord {
  patient: PatientSummary;
  upcoming: Visit[];
  history: Visit[];
}

export interface Bill {
  id: string;
  number: string;
  patientId: string;
  patientName: string;
  visitId: string;
  visitReference: string;
  visitAt: string;
  doctorName: string;
  status: 'UNPAID' | 'PART_PAID' | 'PAID' | 'CANCELLED';
  total: number;
  paid: number;
  due: number;
  createdAt: string;
  cancelReason: string | null;
  items: { description: string; quantity: number; unitPrice: number }[];
  payments: { amount: number; method: string; at: string }[];
}

export interface Chat {
  patientId: string;
  patientName: string;
  number: string;
  lastText: string;
  lastAt: string;
  optedOut: boolean;
}

export interface Bubble {
  id: string | null;
  fromPatient: boolean;
  text: string;
  at: string;
  status: string | null;
  error: string | null;
  buttons: ('ACCEPT' | 'DECLINE' | 'CALL_ME')[];
  answered: string | null;
}

export interface DoctorHit {
  doctorId: string;
  doctorName: string;
  specialty: string | null;
  clinicId: string;
  clinicName: string;
  clinicKind: string;
  addressLine: string | null;
  city: string | null;
  phone: string | null;
  nextFreeAt: string | null;
  matched: 'DOCTOR' | 'SPECIALTY' | 'CLINIC';
}

export interface ClinicHit {
  clinicId: string;
  name: string;
  kind: string;
  addressLine: string | null;
  city: string | null;
  phone: string | null;
  specialties: string[];
  doctors: number;
}

export interface DoctorEntry {
  name: string;
  registrationNumber: string;
  specialtyId: string | null;
}

export interface ClinicForm {
  kind: string;
  name: string;
  registrationNumber: string;
  addressLine: string;
  city: string;
  phone: string;
  specialtyIds: string[];
  doctors: DoctorEntry[];
  adminName: string;
  adminEmail: string;
  adminWhatsapp: string;
}

export interface RequestStatus {
  status: 'PENDING' | 'NEEDS_INFO' | 'APPROVED' | 'REJECTED';
  note: string | null;
  form: ClinicForm;
  specialties: string[];
  passwordSet: boolean;
  submittedAt: string;
}

export interface ClinicRequest extends RequestStatus {
  id: string;
  decidedAt: string | null;
  version: number;
  clinicId: string | null;
  warnings: string[];
}

export interface PlatformClinic {
  id: string;
  name: string;
  kind: string;
  status: 'ACTIVE' | 'SUSPENDED';
  city: string | null;
  registrationNumber: string | null;
  phone: string | null;
  doctors: number;
  visitsThisMonth: number;
}

export interface DemoClock {
  now: string;
  offsetSeconds: number;
  adjustable: boolean;
}
