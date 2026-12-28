BEGIN;
DO $$
BEGIN
  EXECUTE format('CREATE ROLE lexflow LOGIN PASSWORD %L',
    trim(trailing E'\n' from pg_read_file('/run/lexflow/db-password')));
END $$;
GRANT CONNECT ON DATABASE lexflow TO lexflow;
GRANT USAGE ON SCHEMA public TO lexflow;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO lexflow;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO lexflow;
COMMIT;
