CREATE
OR REPLACE FUNCTION fn_protect_closed_case_parties()
RETURNS TRIGGER AS $$
BEGIN
    IF
(OLD.status = 'closed' OR NEW.status = 'closed')
       AND (NEW.client_id IS DISTINCT FROM OLD.client_id
            OR NEW.opponent_id IS DISTINCT FROM OLD.opponent_id) THEN
        RAISE EXCEPTION 'Cannot change parties of a closed case'
            USING ERRCODE = '23514';
END IF;
RETURN NEW;
END;
$$
LANGUAGE plpgsql;

CREATE TRIGGER trg_protect_closed_case_parties
    BEFORE UPDATE
    ON cases
    FOR EACH ROW EXECUTE FUNCTION fn_protect_closed_case_parties();
