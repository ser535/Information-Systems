CREATE
OR REPLACE PROCEDURE expire_stale_leads()
LANGUAGE plpgsql AS $$
DECLARE
v_days INTEGER;
    v_cnt
INTEGER;
BEGIN
SELECT (definition ->> 'days') ::INTEGER
INTO v_days
FROM business_rules
WHERE rule_type = 'agent_priority_duration_days'
  AND is_active = TRUE
ORDER BY id DESC LIMIT 1;

IF
v_days IS NULL THEN
        v_days := 90;
END IF;

UPDATE leads
SET status = 'expired'
WHERE status = 'active'
  AND activated_at <= now() - v_days * INTERVAL '1 day'
  AND contract_signed_at IS NULL;

GET DIAGNOSTICS v_cnt = ROW_COUNT;

RAISE
NOTICE
        'Expired % stale lead(s) older than % days',
        v_cnt, v_days;
END;
$$;
