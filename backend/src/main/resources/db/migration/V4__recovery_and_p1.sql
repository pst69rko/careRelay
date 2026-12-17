-- Week 2-4 and P1 additions. Additive only (spec 20: prefer additive schema changes).

-- P1 (F44): walk-in queue, separate from bookings; serving a walk-in uses the normal hold + confirm.
CREATE TABLE walk_in (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  patient_id uuid NOT NULL REFERENCES patient(id),
  doctor_id uuid REFERENCES doctor(id),          -- preferred doctor, optional
  note text,
  status text NOT NULL DEFAULT 'WAITING' CHECK (status IN ('WAITING','ASSIGNED','LEFT')),
  arrived_at timestamptz NOT NULL,
  assigned_visit_id uuid REFERENCES appointment(id),
  closed_at timestamptz,
  created_by uuid NOT NULL REFERENCES user_account(id),
  version int NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX walk_in_queue_idx ON walk_in (clinic_id, status, arrived_at, id);
CREATE UNIQUE INDEX walk_in_one_waiting_per_patient ON walk_in (patient_id) WHERE status = 'WAITING';

-- P1 (F46): policy simulation runs (synthetic data only, results kept with their seeds).
CREATE TABLE experiment (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  clinic_id uuid NOT NULL REFERENCES clinic(id),
  created_by uuid NOT NULL REFERENCES user_account(id),
  params jsonb NOT NULL,
  result jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);

-- Board and report reads
CREATE INDEX vacancy_slot_idx ON vacancy (slot_id, opened_at DESC);
CREATE INDEX reservation_slot_state_idx ON reservation (slot_id, state);
CREATE INDEX reservation_prior_visit_idx ON reservation (prior_visit_id) WHERE state = 'ACTIVE';
CREATE INDEX appointment_slot_idx ON appointment (slot_id, created_at DESC);
CREATE INDEX offer_wait_entry_idx ON offer (wait_entry_id, status);
CREATE INDEX call_task_offer_idx ON call_task (offer_id);
