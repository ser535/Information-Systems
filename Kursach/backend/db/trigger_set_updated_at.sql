CREATE
OR REPLACE FUNCTION fn_set_updated_at()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at
:= now();
RETURN NEW;
END;
$$
LANGUAGE plpgsql;

CREATE TRIGGER trg_cases_updated
    BEFORE UPDATE
    ON cases
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

CREATE TRIGGER trg_leads_updated
    BEFORE UPDATE
    ON leads
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

CREATE TRIGGER trg_rules_updated
    BEFORE UPDATE
    ON business_rules
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

CREATE TRIGGER trg_llm_updated
    BEFORE UPDATE
    ON llm_settings
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();
