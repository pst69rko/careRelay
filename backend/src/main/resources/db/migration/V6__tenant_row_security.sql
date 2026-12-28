-- Second lock on every patient record (ADR 0010). Each query already filters by clinic_id; row-level security makes
-- PostgreSQL enforce the same rule, so a forgotten filter returns nothing instead of another clinic's patients.
--
-- The application sets app.clinic_id on the connection of every signed-in clinic user (TenantDataSource). Background
-- workers, sign-in and public search run without it and see all clinics.
CREATE FUNCTION app_clinic_allowed(row_clinic uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
  SELECT CASE WHEN COALESCE(current_setting('app.clinic_id', true), '') = '' THEN true
              ELSE row_clinic = current_setting('app.clinic_id', true)::uuid END
$$;

DO $$
DECLARE t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['patient','appointment','reservation','wait_entry','vacancy','offer','call_task','walk_in',
    'inbox_item','disruption_case','decision_event','whatsapp_message','whatsapp_inbound','bill','bill_item','bill_payment']
  LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);   -- the owner obeys too
    EXECUTE format('CREATE POLICY clinic_isolation ON %I USING (app_clinic_allowed(clinic_id)) '
      || 'WITH CHECK (app_clinic_allowed(clinic_id))', t);
  END LOOP;
END $$;

-- A superuser skips row security (typical on a developer machine and in tests), so requests switch to this plain role.
-- Where the migration user may not create roles, it is no superuser and FORCE above already covers it.
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carerelay_tenant') THEN
    CREATE ROLE carerelay_tenant NOLOGIN;
  END IF;
  EXECUTE format('GRANT carerelay_tenant TO %I', current_user);
  EXECUTE format('GRANT USAGE ON SCHEMA %I TO carerelay_tenant', current_schema());
  EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA %I TO carerelay_tenant', current_schema());
  EXECUTE format('ALTER DEFAULT PRIVILEGES IN SCHEMA %I GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO carerelay_tenant', current_schema());
EXCEPTION WHEN insufficient_privilege THEN
  RAISE NOTICE 'carerelay_tenant role not created; forced row security applies to the table owner instead';
END $$;
