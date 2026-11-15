BEGIN;

CCREATE OR REPLACE FUNCTION fn_set_updated_at()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at := now();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_clients_updated
    BEFORE UPDATE ON clients
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

CREATE TRIGGER trg_leads_updated
    BEFORE UPDATE ON leads
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

CREATE TRIGGER trg_rules_updated
    BEFORE UPDATE ON business_rules
    FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at();

CREATE OR REPLACE FUNCTION fn_check_conflict_on_lead()
RETURNS TRIGGER AS $$
BEGIN
    PERFORM check_conflict_of_interest(NEW.id);
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_lead_conflict_check
    AFTER INSERT OR UPDATE OF opponent_id ON leads
    FOR EACH ROW EXECUTE FUNCTION fn_check_conflict_on_lead();

CREATE OR REPLACE FUNCTION check_conflict_of_interest(p_lead_id INTEGER)
RETURNS VOID AS $$
DECLARE
    v_opponent_person_id INTEGER;
    v_opponent_inn VARCHAR(32);
    v_client_inn VARCHAR(32);
    v_conflict_found BOOLEAN := FALSE;
    v_opponent_id INTEGER;
BEGIN
    SELECT l.opponent_id INTO v_opponent_id
    FROM leads l WHERE l.id = p_lead_id;

    SELECT o.person_id INTO v_opponent_person_id
    FROM opponents o WHERE o.id = v_opponent_id;

    SELECT le.inn INTO v_opponent_inn
    FROM legal_entities le
    WHERE le.person_id = v_opponent_person_id;

    IF v_opponent_inn IS NOT NULL THEN
        SELECT le.inn INTO v_client_inn
        FROM leads l
        JOIN clients c ON c.id = l.client_id
        JOIN legal_entities le ON le.person_id = c.person_id
        WHERE l.id = p_lead_id;

        IF v_client_inn = v_opponent_inn THEN
            v_conflict_found := TRUE;
        END IF;
    END IF;

    INSERT INTO conflict_checks (lead_id, opponent_id, result, reason, checked_by)
    VALUES (
        p_lead_id,
        v_opponent_id,
        CASE WHEN v_conflict_found THEN 'blocked' ELSE 'ok' END,
        CASE WHEN v_conflict_found THEN 'INN match with client' ELSE 'No conflicts found' END,
        NULL
    );
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION fn_prevent_client_delete()
RETURNS TRIGGER AS $$
DECLARE
    v_cnt INTEGER;
BEGIN
    SELECT COUNT(*) INTO v_cnt
    FROM leads
    WHERE client_id = OLD.id
      AND status IN ('new', 'checking', 'active');

    IF v_cnt > 0 THEN
        RAISE EXCEPTION 'Cannot delete client: % active lead(s) exist', v_cnt
            USING ERRCODE = '23503';
    END IF;
    RETURN OLD;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_prevent_client_delete
    BEFORE DELETE ON clients
    FOR EACH ROW EXECUTE FUNCTION fn_prevent_client_delete();

    CREATE OR REPLACE FUNCTION fn_validate_lead()
RETURNS TRIGGER AS $$
DECLARE
    v_agent_active BOOLEAN;
BEGIN
    SELECT a.is_active INTO v_agent_active
    FROM agents a WHERE a.id = NEW.agent_id;

    IF NOT v_agent_active THEN
        RAISE EXCEPTION 'Agent % is not active', NEW.agent_id
            USING ERRCODE = '23503';
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_validate_lead
    BEFORE INSERT ON leads
    FOR EACH ROW EXECUTE FUNCTION fn_validate_lead();


COMMIT;