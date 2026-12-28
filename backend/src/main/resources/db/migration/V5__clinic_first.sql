-- Clinic-first version: many clinics on one platform, onboarding by request, patients known by WhatsApp number,
-- WhatsApp messages, purpose of visit and bills. Additive: existing rows stay valid.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- ---- clinics ------------------------------------------------------------------------------------------------
ALTER TABLE clinic
  ADD COLUMN kind text NOT NULL DEFAULT 'CLINIC' CHECK (kind IN ('CLINIC','HOSPITAL')),
  ADD COLUMN status text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','SUSPENDED')),
  ADD COLUMN registration_number text,          -- null only for clinics created before onboarding existed
  ADD COLUMN address_line text,
  ADD COLUMN city text,
  ADD COLUMN phone text,
  ADD COLUMN last_bill_number int NOT NULL DEFAULT 0;
CREATE INDEX clinic_name_trgm ON clinic USING gin (lower(name) gin_trgm_ops);

-- One shared list, so "ortho", "orthopaedic" and "bone doctor" all find the same specialty.
CREATE TABLE specialty_catalogue (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  name text NOT NULL UNIQUE,
  synonyms text[] NOT NULL DEFAULT '{}'          -- lower case
);
INSERT INTO specialty_catalogue (name, synonyms) VALUES
  ('General Medicine', '{general physician,physician,family doctor,gp,fever}'),
  ('Orthopedics', '{orthopedic,orthopaedic,orthopaedics,ortho,bone doctor,bones,joint,fracture}'),
  ('Dermatology', '{dermatologist,skin,skin doctor,hair}'),
  ('Cardiology', '{cardiologist,heart,heart doctor}'),
  ('Pediatrics', '{pediatric,paediatric,paediatrics,pediatrician,child,child doctor,children}'),
  ('Gynecology', '{gynaecology,gynecologist,gynaecologist,obstetrics,pregnancy,women}'),
  ('ENT', '{ear nose throat,otolaryngology,ear,nose,throat}'),
  ('Ophthalmology', '{ophthalmologist,eye,eye doctor,eyes}'),
  ('Dentistry', '{dentist,dental,teeth,tooth}'),
  ('Neurology', '{neurologist,brain,nerves}'),
  ('Psychiatry', '{psychiatrist,mental health}'),
  ('Gastroenterology', '{gastroenterologist,stomach,digestion,gastro}'),
  ('Urology', '{urologist,urine}'),
  ('Nephrology', '{nephrologist,kidney}'),
  ('Pulmonology', '{pulmonologist,chest,lungs,lung}'),
  ('Endocrinology', '{endocrinologist,diabetes,thyroid,hormones}'),
  ('Oncology', '{oncologist,cancer}'),
  ('Physiotherapy', '{physiotherapist,physio}'),
  ('General Surgery', '{surgeon,surgery}'),
  ('Radiology', '{radiologist,x-ray,xray,scan}');

ALTER TABLE specialty ADD COLUMN catalogue_id uuid REFERENCES specialty_catalogue(id);
UPDATE specialty s SET catalogue_id = c.id FROM specialty_catalogue c WHERE lower(c.name) = lower(s.name);
CREATE INDEX doctor_name_trgm ON doctor USING gin (lower(display_name) gin_trgm_ops);

-- ---- accounts -----------------------------------------------------------------------------------------------
ALTER TABLE user_account ADD COLUMN email text, ALTER COLUMN clinic_id DROP NOT NULL;
CREATE UNIQUE INDEX user_account_email_uq ON user_account (lower(email));
ALTER TABLE user_account DROP CONSTRAINT user_account_role_check;
ALTER TABLE user_account ADD CONSTRAINT user_account_role_check
  CHECK (role IN ('PATIENT','DOCTOR','ADMIN','PLATFORM_ADMIN'));
-- a platform administrator belongs to no clinic; everybody else belongs to exactly one
ALTER TABLE user_account ADD CONSTRAINT user_account_clinic_role_check
  CHECK ((role = 'PLATFORM_ADMIN') = (clinic_id IS NULL));
ALTER TABLE auth_session ALTER COLUMN clinic_id DROP NOT NULL;
ALTER TABLE decision_event ALTER COLUMN clinic_id DROP NOT NULL;

-- ---- onboarding ---------------------------------------------------------------------------------------------
CREATE TABLE clinic_request (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  kind text NOT NULL CHECK (kind IN ('CLINIC','HOSPITAL')),
  name text NOT NULL,
  registration_number text NOT NULL,
  address_line text NOT NULL,
  city text NOT NULL,
  phone text NOT NULL,
  specialty_ids uuid[] NOT NULL,                 -- specialty_catalogue ids
  admin_name text NOT NULL, admin_email text NOT NULL, admin_whatsapp text NOT NULL,
  status text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','NEEDS_INFO','APPROVED','REJECTED')),
  decision_note text,
  decided_by uuid REFERENCES user_account(id), decided_at timestamptz,
  clinic_id uuid REFERENCES clinic(id),          -- set on approval
  admin_user_id uuid REFERENCES user_account(id),
  link_hash char(64) NOT NULL UNIQUE,            -- SHA-256 of the applicant's private link
  link_expires_at timestamptz NOT NULL,
  password_set_at timestamptz,
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL, updated_at timestamptz NOT NULL,
  CHECK ((status = 'APPROVED') = (clinic_id IS NOT NULL))
);
CREATE INDEX clinic_request_status_idx ON clinic_request (status, created_at);
CREATE UNIQUE INDEX clinic_request_open_uq ON clinic_request (lower(admin_email)) WHERE status IN ('PENDING','NEEDS_INFO');

-- ---- patients and visits ------------------------------------------------------------------------------------
ALTER TABLE patient
  ADD COLUMN full_name text,
  ADD COLUMN whatsapp_number text CHECK (whatsapp_number ~ '^\+[1-9][0-9]{7,14}$'),
  ADD COLUMN whatsapp_consent_at timestamptz,
  ADD COLUMN whatsapp_consent_by uuid REFERENCES user_account(id),
  ADD COLUMN whatsapp_opt_out_at timestamptz,
  ADD COLUMN display_name text GENERATED ALWAYS AS (COALESCE(full_name, alias)) STORED;
-- not unique: a family often shares one number
CREATE INDEX patient_number_idx ON patient (whatsapp_number, clinic_id);
ALTER TABLE patient DROP CONSTRAINT patient_default_channel_check;
ALTER TABLE patient ADD CONSTRAINT patient_default_channel_check CHECK (default_channel IN ('INBOX','CALL','WHATSAPP'));
ALTER TABLE appointment ADD COLUMN purpose text;
ALTER TABLE wait_entry ADD COLUMN purpose text;
ALTER TABLE wait_entry DROP CONSTRAINT wait_entry_channel_check;
ALTER TABLE wait_entry ADD CONSTRAINT wait_entry_channel_check CHECK (channel IN ('INBOX','CALL','WHATSAPP'));
ALTER TABLE offer DROP CONSTRAINT offer_channel_check;
ALTER TABLE offer ADD CONSTRAINT offer_channel_check CHECK (channel IN ('INBOX','CALL','WHATSAPP'));

-- ---- WhatsApp -----------------------------------------------------------------------------------------------
CREATE TABLE whatsapp_message (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  patient_id uuid NOT NULL REFERENCES patient(id),
  to_number text NOT NULL,
  template text,                                 -- null for a free-text reply inside the 24-hour window
  params text[] NOT NULL DEFAULT '{}',
  body text NOT NULL,                            -- the text as the patient reads it
  buttons text[] NOT NULL DEFAULT '{}',          -- ACCEPT, DECLINE, CALL_ME
  dedupe_key text NOT NULL UNIQUE,
  visit_id uuid REFERENCES appointment(id),
  offer_id uuid REFERENCES offer(id),
  proposal_id uuid REFERENCES reservation(id),
  status text NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED','SENT','DELIVERED','READ','FAILED','SKIPPED')),
  provider_id text UNIQUE,
  error text,
  created_at timestamptz NOT NULL, sent_at timestamptz, updated_at timestamptz NOT NULL
);
CREATE INDEX whatsapp_message_patient_idx ON whatsapp_message (clinic_id, patient_id, created_at);
CREATE INDEX whatsapp_message_visit_idx ON whatsapp_message (visit_id);

-- Idempotent consumer: the provider's message id is the key, so a webhook delivered twice acts once.
CREATE TABLE whatsapp_inbound (
  provider_id text PRIMARY KEY,
  from_number text NOT NULL,
  body text,
  button text,
  message_id uuid REFERENCES whatsapp_message(id),  -- the message whose button was tapped
  clinic_id uuid REFERENCES clinic(id),
  patient_id uuid REFERENCES patient(id),
  outcome text NOT NULL,
  received_at timestamptz NOT NULL
);
CREATE INDEX whatsapp_inbound_patient_idx ON whatsapp_inbound (clinic_id, patient_id, received_at);

ALTER TABLE call_task ADD COLUMN whatsapp_message_id uuid REFERENCES whatsapp_message(id), ADD COLUMN note text;
ALTER TABLE call_task DROP CONSTRAINT call_task_kind_check;
ALTER TABLE call_task ADD CONSTRAINT call_task_kind_check CHECK (kind IN ('OFFER_CALL','DISRUPTION_CONTACT',
  'LATE_CANCEL_ALERT','REVIEW_OVERDUE','MESSAGE_FAILED','CALL_BACK'));
CREATE UNIQUE INDEX call_task_message_uq ON call_task (whatsapp_message_id);

-- ---- bills --------------------------------------------------------------------------------------------------
-- Records only: no online payment and no tax invoice. Money is numeric, never a float.
CREATE TABLE bill (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  patient_id uuid NOT NULL REFERENCES patient(id),
  visit_id uuid NOT NULL REFERENCES appointment(id),
  number int NOT NULL,                           -- 1, 2, 3... inside each clinic
  total numeric(12,2) NOT NULL CHECK (total > 0),
  cancelled_at timestamptz, cancelled_by uuid REFERENCES user_account(id), cancel_reason text,
  created_by uuid NOT NULL REFERENCES user_account(id),
  created_at timestamptz NOT NULL,
  UNIQUE (clinic_id, number),
  CHECK ((cancelled_at IS NULL) = (cancel_reason IS NULL))
);
CREATE UNIQUE INDEX bill_one_live_per_visit ON bill (visit_id) WHERE cancelled_at IS NULL;
CREATE INDEX bill_patient_idx ON bill (clinic_id, patient_id, created_at DESC);
CREATE TABLE bill_item (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  bill_id uuid NOT NULL REFERENCES bill(id),
  position smallint NOT NULL,
  description text NOT NULL,
  quantity int NOT NULL CHECK (quantity BETWEEN 1 AND 999),
  unit_price numeric(10,2) NOT NULL CHECK (unit_price >= 0),
  UNIQUE (bill_id, position)
);
-- Append-only ledger: what is paid is always the sum of these rows, never a number that can drift.
CREATE TABLE bill_payment (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  bill_id uuid NOT NULL REFERENCES bill(id),
  amount numeric(12,2) NOT NULL CHECK (amount > 0),
  method text NOT NULL CHECK (method IN ('CASH','UPI','CARD','OTHER')),
  received_by uuid NOT NULL REFERENCES user_account(id),
  received_at timestamptz NOT NULL
);
CREATE INDEX bill_payment_bill_idx ON bill_payment (bill_id);
