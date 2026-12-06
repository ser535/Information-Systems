CREATE
OR REPLACE FUNCTION fn_set_case_closed_at()
RETURNS TRIGGER AS $$
BEGIN
    IF
NEW.status = 'closed' THEN
        IF TG_OP = 'INSERT' THEN
            NEW.closed_at := COALESCE(NEW.closed_at, now());
        ELSIF
OLD.status <> 'closed' AND (NEW.closed_at IS NULL OR NEW.closed_at IS NOT DISTINCT FROM OLD.closed_at) THEN
            NEW.closed_at := now();
END IF;
END IF;
RETURN NEW;
END;
$$
LANGUAGE plpgsql;

CREATE TRIGGER trg_case_closed_at
    BEFORE INSERT OR
UPDATE ON cases
    FOR EACH ROW EXECUTE FUNCTION fn_set_case_closed_at();

CREATE
OR REPLACE FUNCTION fn_set_lead_activated_at()
RETURNS TRIGGER AS $$
BEGIN
    IF
NEW.status = 'active' THEN
        IF TG_OP = 'INSERT' THEN
            NEW.activated_at := COALESCE(NEW.activated_at, now());
        ELSIF
OLD.status <> 'active' AND (NEW.activated_at IS NULL OR NEW.activated_at IS NOT DISTINCT FROM OLD.activated_at) THEN
            NEW.activated_at := now();
END IF;
END IF;
RETURN NEW;
END;
$$
LANGUAGE plpgsql;

CREATE TRIGGER trg_lead_activated_at
    BEFORE INSERT OR
UPDATE ON leads
    FOR EACH ROW EXECUTE FUNCTION fn_set_lead_activated_at();
