-- CareRelay 2.0 baseline schema (build spec section 13.3). All instants are UTC timestamptz.
CREATE EXTENSION IF NOT EXISTS btree_gist;
CREATE EXTENSION IF NOT EXISTS pgcrypto;   -- gen_random_uuid()
CREATE TABLE clinic (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  name text NOT NULL,
  time_zone text NOT NULL DEFAULT 'Asia/Kolkata',
  is_demo boolean NOT NULL DEFAULT false,
  demo_expires_at timestamptz,               -- workspace expiry (daily)
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE user_account (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  login text NOT NULL,                        -- alias for patients
  password_hash text NOT NULL,
  role text NOT NULL CHECK (role IN ('PATIENT','DOCTOR','ADMIN')),
  enabled boolean NOT NULL DEFAULT true,
  failed_logins int NOT NULL DEFAULT 0,
  locked_until timestamptz,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX user_account_login_uq ON user_account (clinic_id, lower(login));
CREATE TABLE specialty (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  name text NOT NULL, active boolean NOT NULL DEFAULT true,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (clinic_id, name)
);
CREATE TABLE location (                       -- A-10
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  name text NOT NULL, address_line text,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (clinic_id, name)
);
CREATE TABLE doctor (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  user_id uuid NOT NULL UNIQUE REFERENCES user_account(id),
  specialty_id uuid NOT NULL REFERENCES specialty(id),
  default_location_id uuid NOT NULL REFERENCES location(id),
  display_name text NOT NULL,                 -- e.g. 'Dr Rao'
  default_duration_minutes smallint NOT NULL DEFAULT 30 CHECK (default_duration_minutes IN (15,30,60)),
  active boolean NOT NULL DEFAULT true,
  schedule_version int NOT NULL DEFAULT 0,    -- If-Match for schedule publish
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE patient (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  user_id uuid NOT NULL UNIQUE REFERENCES user_account(id),
  alias text NOT NULL,                        -- fictional, e.g. 'P03'
  default_channel text NOT NULL DEFAULT 'INBOX' CHECK (default_channel IN ('INBOX','CALL')),
  default_notice_minutes int NOT NULL DEFAULT 0 CHECK (default_notice_minutes >= 0),
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (clinic_id, alias)
);
CREATE TABLE schedule_rule (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  doctor_id uuid NOT NULL REFERENCES doctor(id),
  weekday smallint NOT NULL CHECK (weekday BETWEEN 1 AND 7),   -- ISO, 1 = Monday
  local_start time NOT NULL, local_end time NOT NULL CHECK (local_end > local_start), -- no overnight
  effective_from date NOT NULL, effective_to date CHECK (effective_to IS NULL OR effective_to >= effective_from),
  duration_minutes smallint NOT NULL DEFAULT 30 CHECK (duration_minutes IN (15,30,60)),
  location_id uuid REFERENCES location(id),   -- overrides doctor default
  revision int NOT NULL,                      -- doctor.schedule_version when written
  active boolean NOT NULL DEFAULT true,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
-- overlapping rules are rejected in the service (same doctor, weekday, overlapping time and date ranges)
CREATE TABLE rule_break (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  rule_id uuid NOT NULL REFERENCES schedule_rule(id),
  local_start time NOT NULL, local_end time NOT NULL CHECK (local_end > local_start)
);
CREATE TABLE absence (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  doctor_id uuid NOT NULL REFERENCES doctor(id),
  start_at timestamptz NOT NULL, end_at timestamptz NOT NULL CHECK (end_at > start_at),
  reason_code text NOT NULL,                  -- DOCTOR_LEAVE, DOCTOR_SICK, PROVIDER_CANCEL, CLINIC_CLOSURE...
  status text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','LIFTED')),
  created_by uuid NOT NULL REFERENCES user_account(id),
  lifted_at timestamptz,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE schedule_exception (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  doctor_id uuid NOT NULL REFERENCES doctor(id),
  kind text NOT NULL CHECK (kind IN ('HOLIDAY','LEAVE','MANUAL_BLOCK')),
  start_at timestamptz NOT NULL, end_at timestamptz NOT NULL CHECK (end_at > start_at),
  reason_code text NOT NULL,
  absence_id uuid REFERENCES absence(id),
  active boolean NOT NULL DEFAULT true,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE slot (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  doctor_id uuid NOT NULL REFERENCES doctor(id),
  location_id uuid NOT NULL REFERENCES location(id),   -- copied at generation (A-10)
  start_at timestamptz NOT NULL, end_at timestamptz NOT NULL CHECK (end_at > start_at),
  status text NOT NULL CHECK (status IN
    ('AVAILABLE','HELD','OFFERED','BOOKED','RECOVERY','REVIEW','BLOCKED','RETIRED')),
  rule_id uuid REFERENCES schedule_rule(id),
  retired_at timestamptz,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT slot_no_doctor_overlap EXCLUDE USING gist
    (doctor_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&) WHERE (status <> 'RETIRED')
);
CREATE INDEX slot_search_idx ON slot (clinic_id, doctor_id, status, start_at, id);
CREATE INDEX slot_status_start_idx ON slot (clinic_id, status, start_at);
CREATE TABLE disruption_case (                -- defined before reservation (hold.case_id)
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  absence_id uuid NOT NULL REFERENCES absence(id),
  source_visit_id uuid NOT NULL UNIQUE,       -- FK added after appointment
  owner_id uuid REFERENCES user_account(id),  -- default: clinic admin
  status text NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','RESOLVED')),
  contact_status text NOT NULL DEFAULT 'NOT_CONTACTED'
    CHECK (contact_status IN ('NOT_CONTACTED','ATTEMPTED','REACHED')),
  next_action text NOT NULL DEFAULT 'CONTACT_PATIENT',
  resolution text CHECK (resolution IN ('MOVED','CANCELLED_PROVIDER')),
  follow_up_outcome text,                     -- e.g. PATIENT_WILL_CALL, REFERRED_OTHER_DOCTOR, NO_FURTHER_ACTION
  resolved_visit_id uuid,                     -- successor visit when MOVED
  resolved_at timestamptz, resolved_by uuid REFERENCES user_account(id),
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX case_open_idx ON disruption_case (clinic_id, status, created_at);
CREATE TABLE appointment (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  slot_id uuid NOT NULL REFERENCES slot(id),
  patient_id uuid NOT NULL REFERENCES patient(id),
  doctor_id uuid NOT NULL REFERENCES doctor(id),
  start_at timestamptz NOT NULL, end_at timestamptz NOT NULL,  -- immutable copy of slot
  status text NOT NULL CHECK (status IN ('BOOKED','CHECKED_IN','IN_PROGRESS','COMPLETED',
    'CANCELLED_PATIENT','CANCELLED_PROVIDER','MOVED','NO_SHOW','DISRUPTED','LEFT_UNSEEN')),
  prior_id uuid UNIQUE REFERENCES appointment(id),   -- predecessor when created by a move
  reference_code text NOT NULL,               -- A-15, e.g. CR-7KQ2-9M
  booked_by uuid NOT NULL REFERENCES user_account(id),  -- actor (patient or admin)
  booking_channel text NOT NULL CHECK (booking_channel IN ('SELF','STAFF','WAITLIST','PROPOSAL','WALK_IN')),
  source_vacancy_id uuid,                     -- vacancy filled by this visit (attribution)
  cause_code text,                            -- why it was created (e.g. EARLIER_OFFER, PATIENT_MOVE)
  outcome_code text,                          -- why it ended (reason code of terminal transition)
  checked_in_at timestamptz, started_at timestamptz, ended_at timestamptz,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (clinic_id, reference_code),
  CONSTRAINT appt_no_patient_overlap EXCLUDE USING gist
    (patient_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&)
    WHERE (status IN ('BOOKED','CHECKED_IN','IN_PROGRESS'))
);
CREATE UNIQUE INDEX appt_one_active_per_slot ON appointment (slot_id)
  WHERE status IN ('BOOKED','CHECKED_IN','IN_PROGRESS');
CREATE INDEX appt_patient_start_idx ON appointment (clinic_id, patient_id, start_at);
CREATE INDEX appt_doctor_start_idx ON appointment (clinic_id, doctor_id, start_at);
ALTER TABLE disruption_case ADD FOREIGN KEY (source_visit_id) REFERENCES appointment(id);
ALTER TABLE disruption_case ADD FOREIGN KEY (resolved_visit_id) REFERENCES appointment(id);
CREATE TABLE reservation (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  slot_id uuid NOT NULL REFERENCES slot(id),
  patient_id uuid NOT NULL REFERENCES patient(id),
  kind text NOT NULL CHECK (kind IN ('HOLD','OFFER','PROPOSAL')),
  prior_visit_id uuid REFERENCES appointment(id),   -- move binding
  case_id uuid REFERENCES disruption_case(id),      -- disruption move binding
  actor_id uuid NOT NULL REFERENCES user_account(id),
  expires_at timestamptz NOT NULL,
  state text NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE','CONSUMED','RELEASED','REVOKED','EXPIRED')),
  closed_at timestamptz, close_reason text,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX resv_one_active_per_slot ON reservation (slot_id) WHERE state = 'ACTIVE';
CREATE UNIQUE INDEX resv_one_active_per_patient ON reservation (patient_id) WHERE state = 'ACTIVE';
CREATE INDEX resv_active_expiry_idx ON reservation (expires_at) WHERE state = 'ACTIVE';
CREATE TABLE wait_entry (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  patient_id uuid NOT NULL REFERENCES patient(id),
  doctor_id uuid NOT NULL REFERENCES doctor(id),     -- DECIDED: always required
  type text NOT NULL CHECK (type IN ('NEW','EARLIER')),
  original_visit_id uuid REFERENCES appointment(id),
  duration_minutes smallint,                  -- EARLIER only, copied from original visit
  range_from date NOT NULL, range_to date NOT NULL CHECK (range_to >= range_from),  -- IST dates, inclusive
  notice_minutes int NOT NULL DEFAULT 0 CHECK (notice_minutes >= 0),
  channel text NOT NULL CHECK (channel IN ('INBOX','CALL')),
  opted_in boolean NOT NULL DEFAULT true,
  status text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','FULFILLED','WITHDRAWN','EXPIRED')),
  joined_at timestamptz NOT NULL,
  closed_at timestamptz,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CHECK ((type = 'EARLIER') = (original_visit_id IS NOT NULL)),
  CHECK ((type = 'EARLIER') = (duration_minutes IS NOT NULL))
);
CREATE INDEX wait_rank_idx ON wait_entry (clinic_id, doctor_id, status, joined_at, id);
CREATE UNIQUE INDEX wait_one_earlier_per_visit ON wait_entry (original_visit_id) WHERE status = 'ACTIVE';  -- A-16
CREATE TABLE wait_window (                    -- A-14 weekday windows; none = any time
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  entry_id uuid NOT NULL REFERENCES wait_entry(id),
  weekday smallint NOT NULL CHECK (weekday BETWEEN 1 AND 7),
  local_from time NOT NULL, local_to time NOT NULL CHECK (local_to > local_from)
);
CREATE TABLE vacancy (                        -- A-06 (decision log D1)
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  slot_id uuid NOT NULL REFERENCES slot(id),
  source_visit_id uuid UNIQUE REFERENCES appointment(id),  -- null for NEW_CAPACITY
  source_vacancy_id uuid REFERENCES vacancy(id),           -- MOVE_RELEASE: vacancy whose fill freed this slot
  cause text NOT NULL CHECK (cause IN ('PATIENT_CANCEL','MOVE_RELEASE','NEW_CAPACITY')),
  status text NOT NULL CHECK (status IN
    ('RECOVERY','REVIEW','PUBLIC','FILLED','UNFILLED','CLOSED_LATE','REVOKED')),
  filled_visit_id uuid REFERENCES appointment(id),
  filled_channel text CHECK (filled_channel IN ('WAITLIST','PUBLIC','STAFF')),
  review_due_at timestamptz,                  -- REVIEW only, A-01
  opened_at timestamptz NOT NULL, released_at timestamptz, closed_at timestamptz,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX vacancy_one_open_per_slot ON vacancy (slot_id) WHERE status IN ('RECOVERY','REVIEW','PUBLIC');
CREATE INDEX vacancy_status_idx ON vacancy (clinic_id, status, opened_at);
CREATE TABLE offer (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  vacancy_id uuid NOT NULL REFERENCES vacancy(id),
  wait_entry_id uuid NOT NULL REFERENCES wait_entry(id),
  patient_id uuid NOT NULL REFERENCES patient(id),
  reservation_id uuid NOT NULL UNIQUE REFERENCES reservation(id),
  channel text NOT NULL CHECK (channel IN ('INBOX','CALL')),
  offered_at timestamptz NOT NULL, expires_at timestamptz NOT NULL,
  status text NOT NULL DEFAULT 'PENDING' CHECK (status IN
    ('PENDING','ACCEPTED','DECLINED','EXPIRED','REVOKED','DELIVERY_FAILED')),
  replied_at timestamptz, replied_by uuid REFERENCES user_account(id),
  call_outcome text,                          -- staff-recorded
  resulting_visit_id uuid REFERENCES appointment(id),
  offered_local_date date NOT NULL,           -- IST date of offered_at, for daily limit
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (vacancy_id, patient_id)
);
CREATE UNIQUE INDEX offer_one_pending_per_vacancy ON offer (vacancy_id) WHERE status = 'PENDING';
CREATE INDEX offer_patient_day_idx ON offer (patient_id, offered_local_date);
CREATE INDEX offer_pending_expiry_idx ON offer (expires_at) WHERE status = 'PENDING';
CREATE TABLE offer_skip (                     -- audit of TOO_LITTLE_TIME skips / exclusions
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  vacancy_id uuid NOT NULL REFERENCES vacancy(id),
  wait_entry_id uuid NOT NULL REFERENCES wait_entry(id),
  reason text NOT NULL, evaluated_at timestamptz NOT NULL
);
CREATE TABLE call_task (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  kind text NOT NULL CHECK (kind IN ('OFFER_CALL','DISRUPTION_CONTACT','LATE_CANCEL_ALERT','REVIEW_OVERDUE')),
  offer_id uuid UNIQUE REFERENCES offer(id),
  case_id uuid REFERENCES disruption_case(id),
  vacancy_id uuid REFERENCES vacancy(id),
  patient_id uuid REFERENCES patient(id),
  due_at timestamptz,
  status text NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','DONE','EXPIRED','CANCELLED')),
  attempts int NOT NULL DEFAULT 0,
  outcome text,                               -- REACHED_ACCEPTED, REACHED_DECLINED, NO_ANSWER, LEFT_MESSAGE, WRONG_NUMBER
  assignee_id uuid REFERENCES user_account(id),
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX call_task_open_idx ON call_task (clinic_id, status, due_at);
CREATE TABLE inbox_item (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  recipient_id uuid NOT NULL REFERENCES user_account(id),
  event_key text NOT NULL,                    -- e.g. OFFER_CREATED:O17:1
  kind text NOT NULL,
  title text NOT NULL, body text NOT NULL,
  link_path text,                             -- e.g. /inbox/offers/{id}
  created_at timestamptz NOT NULL DEFAULT now(), read_at timestamptz,
  UNIQUE (recipient_id, event_key)
);
CREATE INDEX inbox_recipient_idx ON inbox_item (recipient_id, created_at DESC);
CREATE TABLE outbox_job (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  event_type text NOT NULL,                   -- BOOKING_CONFIRMED, REMINDER_24H, OFFER_CREATED, RECOVERY_NEXT...
  aggregate_type text NOT NULL, aggregate_id uuid NOT NULL, revision int NOT NULL,
  dedupe_key text NOT NULL UNIQUE,
  payload jsonb NOT NULL DEFAULT '{}',
  status text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','CLAIMED','DONE','FAILED','SKIPPED')),
  attempts int NOT NULL DEFAULT 0,
  next_attempt_at timestamptz NOT NULL,
  lease_until timestamptz, last_error text,
  created_at timestamptz NOT NULL DEFAULT now(), done_at timestamptz
);
CREATE INDEX outbox_claim_idx ON outbox_job (next_attempt_at) WHERE status IN ('PENDING','CLAIMED');
CREATE TABLE decision_event (                 -- audit trail
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  actor_id uuid REFERENCES user_account(id),  -- null = system worker
  subject_patient_id uuid REFERENCES patient(id),
  entity_type text NOT NULL, entity_id uuid NOT NULL,
  event text NOT NULL,
  from_status text, to_status text, reason_code text,
  correlation_id text NOT NULL,
  occurred_at timestamptz NOT NULL,
  details jsonb NOT NULL DEFAULT '{}'
);
CREATE INDEX decision_entity_idx ON decision_event (entity_type, entity_id, occurred_at);
CREATE INDEX decision_patient_idx ON decision_event (subject_patient_id, occurred_at);
CREATE TABLE request_result (                 -- idempotency / replay, kept 24 h
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  actor_id uuid NOT NULL REFERENCES user_account(id),
  command text NOT NULL,                      -- e.g. 'POST /holds'
  request_key text NOT NULL,
  target_id uuid,
  request_hash text NOT NULL,                 -- SHA-256 of canonical body
  status_code int, response_body jsonb,       -- null while in progress
  created_at timestamptz NOT NULL DEFAULT now(), expires_at timestamptz NOT NULL,
  UNIQUE (actor_id, command, request_key)
);
