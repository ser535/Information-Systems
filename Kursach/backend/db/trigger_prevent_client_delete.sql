CREATE
OR REPLACE FUNCTION fn_prevent_client_delete()
RETURNS TRIGGER AS $$
DECLARE
v_cnt INTEGER;
BEGIN
SELECT COUNT(*)
INTO v_cnt
FROM cases
WHERE client_id = OLD.person_id
  AND status IN ('new', 'checking', 'waiting', 'active');

IF
v_cnt > 0 THEN
        RAISE EXCEPTION 'Cannot delete client : % open case(s) exist', v_cnt
        USING ERRCODE = '23503';
END IF;
RETURN OLD;
END;
$$
LANGUAGE plpgsql;

CREATE TRIGGER trg_prevent_client_delete
    BEFORE DELETE
    ON clients
    FOR EACH ROW EXECUTE FUNCTION fn_prevent_client_delete();
