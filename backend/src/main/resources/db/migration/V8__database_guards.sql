-- Rules the application already followed, now kept by PostgreSQL as well (ADR 0017), and the indexes that were missing.

-- ---- indexes ----------------------------------------------------------------------------------------------------
-- A patient belongs to one clinic, so an index that starts with the patient also serves "this clinic, this patient".
CREATE INDEX appointment_patient_idx ON appointment (patient_id, start_at);
DROP INDEX appt_patient_start_idx;
CREATE INDEX reservation_patient_idx ON reservation (patient_id, created_at);
CREATE INDEX whatsapp_message_by_patient_idx ON whatsapp_message (patient_id, created_at);
DROP INDEX whatsapp_message_patient_idx;
CREATE INDEX wait_entry_patient_idx ON wait_entry (patient_id, joined_at);
CREATE INDEX offer_vacancy_idx ON offer (vacancy_id);              -- V7 replaced the full index with a partial one
CREATE INDEX schedule_rule_doctor_idx ON schedule_rule (doctor_id);
CREATE INDEX rule_break_rule_idx ON rule_break (rule_id);
CREATE INDEX wait_window_entry_idx ON wait_window (entry_id);
CREATE INDEX schedule_exception_doctor_idx ON schedule_exception (doctor_id, start_at);
CREATE INDEX absence_doctor_idx ON absence (doctor_id, start_at);
CREATE INDEX disruption_case_absence_idx ON disruption_case (absence_id);
CREATE INDEX visit_report_visit_idx ON visit_report (visit_id);
DROP INDEX call_task_offer_idx;                                    -- the same as the unique one on offer_id
-- for the hourly clean-up
CREATE INDEX request_result_expiry_idx ON request_result (expires_at);
CREATE INDEX auth_session_expiry_idx ON auth_session (expires_at);
CREATE INDEX outbox_finished_idx ON outbox_job (done_at) WHERE status IN ('DONE','SKIPPED');

-- ---- a patient is on a doctor's waiting list once for any day --------------------------------------------------------
-- Existing doubles: keep the one with a question out, else the one that joined first. The others are withdrawn.
DO $$
DECLARE w record;
BEGIN
  CREATE TEMP TABLE kept ON COMMIT DROP AS SELECT patient_id, doctor_id, range_from, range_to FROM wait_entry WHERE false;
  FOR w IN SELECT e.* FROM wait_entry e WHERE e.status = 'ACTIVE'
           ORDER BY EXISTS (SELECT 1 FROM offer o WHERE o.wait_entry_id = e.id AND o.status = 'PENDING') DESC, e.joined_at, e.id
  LOOP
    IF EXISTS (SELECT 1 FROM kept k WHERE k.patient_id = w.patient_id AND k.doctor_id = w.doctor_id
               AND k.range_from <= w.range_to AND w.range_from <= k.range_to) THEN
      UPDATE wait_entry SET status = 'WITHDRAWN', closed_at = now(), version = version + 1, updated_at = now() WHERE id = w.id;
    ELSE
      INSERT INTO kept VALUES (w.patient_id, w.doctor_id, w.range_from, w.range_to);
    END IF;
  END LOOP;
END $$;
ALTER TABLE wait_entry ADD CONSTRAINT wait_once_per_doctor_and_day EXCLUDE USING gist
  (patient_id WITH =, doctor_id WITH =, daterange(range_from, range_to, '[]') WITH &&) WHERE (status = 'ACTIVE');

-- ---- a row can only point at rows of its own clinic ------------------------------------------------------------------
-- One person may be a patient at many clinics: each clinic has its own patient row for them, and links only to that one.
DO $$
DECLARE
  parents text[] := ARRAY['patient','doctor','location','specialty','slot','schedule_rule','absence','appointment',
    'reservation','disruption_case','wait_entry','vacancy','offer','whatsapp_message','bill'];
  p text;
  f record;
BEGIN
  FOREACH p IN ARRAY parents || ARRAY['user_account'] LOOP
    EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I UNIQUE (id, clinic_id)', p, p || '_id_clinic_key');
  END LOOP;
  FOR f IN
    SELECT c.conname, child.relname AS child, a.attname AS col, parent.relname AS parent, own.attnotnull AS always_a_clinic
    FROM pg_constraint c
    JOIN pg_class child ON child.oid = c.conrelid JOIN pg_class parent ON parent.oid = c.confrelid
    JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
    JOIN pg_attribute own ON own.attrelid = c.conrelid AND own.attname = 'clinic_id'
    WHERE c.contype = 'f' AND cardinality(c.conkey) = 1 AND c.connamespace = current_schema()::regnamespace
      AND (parent.relname = ANY (parents)
        -- who did something may be a platform administrator, who has no clinic; who a record is about may not
        OR (parent.relname = 'user_account' AND (child.relname, a.attname) IN
             (('patient','user_id'), ('doctor','user_id'), ('inbox_item','recipient_id'))))
  LOOP
    EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I FOREIGN KEY (%I, clinic_id) REFERENCES %I (id, clinic_id)',
      f.child, f.child || '_' || f.col || '_same_clinic', f.col, f.parent);
    -- a row without a clinic is not checked by the pair, so there the plain key stays beside it
    IF f.always_a_clinic THEN EXECUTE format('ALTER TABLE %I DROP CONSTRAINT %I', f.child, f.conname); END IF;
  END LOOP;
END $$;

-- ---- the lock between clinics (ADR 0010) on every other table of a clinic ------------------------------------------------
DO $$
DECLARE t text;
BEGIN
  -- private to the clinic, for reading and writing
  FOREACH t IN ARRAY ARRAY['user_account','auth_session','request_result','outbox_job','absence','schedule_exception','experiment']
  LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format('CREATE POLICY clinic_isolation ON %I USING (app_clinic_allowed(clinic_id)) '
      || 'WITH CHECK (app_clinic_allowed(clinic_id))', t);
  END LOOP;
  -- public in "Find a doctor", which a signed-in user may use too: everybody reads, only the own clinic writes
  FOREACH t IN ARRAY ARRAY['clinic','doctor','location','specialty','slot','schedule_rule']
  LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format('CREATE POLICY public_read ON %I FOR SELECT USING (true)', t);
    EXECUTE format('CREATE POLICY clinic_isolation ON %I USING (app_clinic_allowed(%2$I)) WITH CHECK (app_clinic_allowed(%2$I))',
      t, CASE t WHEN 'clinic' THEN 'id' ELSE 'clinic_id' END);
  END LOOP;
  -- parts of another row follow that row
  FOREACH t IN ARRAY ARRAY['refresh_token','rule_break','wait_window','offer_skip'] LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
  END LOOP;
END $$;
CREATE POLICY clinic_isolation ON refresh_token USING (EXISTS (
  SELECT 1 FROM auth_session p WHERE p.id = session_id AND app_clinic_allowed(p.clinic_id)));
CREATE POLICY clinic_isolation ON rule_break USING (EXISTS (
  SELECT 1 FROM schedule_rule p WHERE p.id = rule_id AND app_clinic_allowed(p.clinic_id)));
CREATE POLICY clinic_isolation ON wait_window USING (EXISTS (
  SELECT 1 FROM wait_entry p WHERE p.id = entry_id AND app_clinic_allowed(p.clinic_id)));
CREATE POLICY clinic_isolation ON offer_skip USING (EXISTS (
  SELECT 1 FROM vacancy p WHERE p.id = vacancy_id AND app_clinic_allowed(p.clinic_id)));

-- ---- audit history, bills and payments are only ever added ---------------------------------------------------------------
-- The one exception is the reset button of a demo clinic, whose data is made up.
CREATE FUNCTION keep_forever() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' AND EXISTS (SELECT 1 FROM clinic c WHERE c.id = OLD.clinic_id AND c.is_demo) THEN RETURN OLD; END IF;
  RAISE EXCEPTION '% rows are kept forever: % is not allowed', TG_TABLE_NAME, TG_OP USING ERRCODE = 'restrict_violation';
END $$;
DO $$
DECLARE t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['decision_event','bill','bill_item','bill_payment'] LOOP
    EXECUTE format('CREATE TRIGGER keep_forever BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION keep_forever()', t);
    EXECUTE format('CREATE TRIGGER keep_forever_all BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION keep_forever()', t);
  END LOOP;
END $$;
-- otherwise a real clinic could be called a demo first
CREATE FUNCTION demo_is_for_life() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'a clinic cannot become a demo clinic' USING ERRCODE = 'restrict_violation';
END $$;
CREATE TRIGGER demo_is_for_life BEFORE UPDATE OF is_demo ON clinic FOR EACH ROW
  WHEN (NEW.is_demo AND NOT OLD.is_demo) EXECUTE FUNCTION demo_is_for_life();

-- Payments never exceed the bill. The row lock makes two payments at once wait for each other.
CREATE FUNCTION payment_fits_bill() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE bill_total numeric; closed boolean;
BEGIN
  SELECT total, cancelled_at IS NOT NULL INTO bill_total, closed FROM bill WHERE id = NEW.bill_id FOR UPDATE;
  IF closed OR NEW.amount + (SELECT COALESCE(sum(amount), 0) FROM bill_payment WHERE bill_id = NEW.bill_id) > bill_total THEN
    RAISE EXCEPTION 'the payment is more than what is due' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER payment_fits_bill BEFORE INSERT ON bill_payment FOR EACH ROW EXECUTE FUNCTION payment_fits_bill();
