-- Multi-specialty hospitals, longer visits, staff-chosen refills and reports (docs/architecture/07-hospital.md).

-- ---- the kind of place, and its doctors before they can sign in ------------------------------------------------
ALTER TABLE clinic DROP CONSTRAINT clinic_kind_check;
ALTER TABLE clinic ADD CONSTRAINT clinic_kind_check CHECK (kind IN ('CLINIC','HOSPITAL','MULTI_SPECIALTY'));
ALTER TABLE clinic_request DROP CONSTRAINT clinic_request_kind_check;
ALTER TABLE clinic_request ADD CONSTRAINT clinic_request_kind_check CHECK (kind IN ('CLINIC','HOSPITAL','MULTI_SPECIALTY'));
ALTER TABLE clinic_request
  ADD COLUMN doctors jsonb NOT NULL DEFAULT '[]';   -- [{name, registrationNumber, specialtyId}], copied on approval

ALTER TABLE doctor
  ALTER COLUMN user_id DROP NOT NULL,               -- known from the registration; may get a sign-in later
  ALTER COLUMN specialty_id DROP NOT NULL,          -- a small clinic may have no specialties at all
  ADD COLUMN registration_number text;

ALTER TABLE user_account ADD COLUMN full_name text;  -- staff, for the greeting on their home page

-- ---- longer visits: neighbouring times joined into one (ADR 0014) ----------------------------------------------
ALTER TABLE slot
  ADD COLUMN own_end_at timestamptz,                -- the published end, kept while this time is joined with the next ones
  ADD COLUMN joined_into uuid REFERENCES slot(id),  -- set on the RETIRED neighbours; cleared when they are given back
  ADD CONSTRAINT slot_own_end CHECK (own_end_at IS NULL OR (own_end_at > start_at AND own_end_at < end_at));
CREATE INDEX slot_joined_idx ON slot (joined_into) WHERE joined_into IS NOT NULL;

-- ---- an administrator asks a chosen patient (ADR 0015) ----------------------------------------------------------
ALTER TABLE offer ADD COLUMN asked_by uuid REFERENCES user_account(id);   -- null: the engine chose
-- somebody who did not answer, or whose question was taken back, may be asked again; a "no" stays a no
ALTER TABLE offer DROP CONSTRAINT offer_vacancy_id_patient_id_key;
CREATE UNIQUE INDEX offer_one_answer_per_patient ON offer (vacancy_id, patient_id)
  WHERE status IN ('PENDING','ACCEPTED','DECLINED');

-- ---- reports of a visit (ADR 0016) ------------------------------------------------------------------------------
CREATE TABLE visit_report (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  patient_id uuid NOT NULL REFERENCES patient(id),
  visit_id uuid NOT NULL REFERENCES appointment(id),
  name text NOT NULL,
  content_type text NOT NULL CHECK (content_type IN ('application/pdf','image/jpeg','image/png')),
  size_bytes int NOT NULL CHECK (size_bytes BETWEEN 1 AND 10485760),
  content bytea NOT NULL,
  added_by uuid NOT NULL REFERENCES user_account(id),
  added_at timestamptz NOT NULL
);
ALTER TABLE visit_report ALTER COLUMN content SET STORAGE EXTERNAL;   -- PDF and JPEG are compressed already
CREATE INDEX visit_report_patient_idx ON visit_report (clinic_id, patient_id, added_at);
ALTER TABLE visit_report ENABLE ROW LEVEL SECURITY;
ALTER TABLE visit_report FORCE ROW LEVEL SECURITY;
CREATE POLICY clinic_isolation ON visit_report USING (app_clinic_allowed(clinic_id))
  WITH CHECK (app_clinic_allowed(clinic_id));

-- ---- one reminder, one hour before (it was 24 hours) --------------------------------------------------------------
UPDATE outbox_job j SET event_type = 'VISIT_REMINDER', next_attempt_at = a.start_at - interval '1 hour',
  payload = j.payload || '{"title":"Reminder: your visit is in one hour"}'
FROM appointment a WHERE a.id = j.aggregate_id AND j.event_type = 'REMINDER_24H' AND j.status = 'PENDING';
