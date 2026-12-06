CREATE
OR REPLACE FUNCTION check_conflict_of_interest(p_case_id INTEGER)
RETURNS BOOLEAN AS $$
DECLARE
v_opponent_id INTEGER;
    v_client_id
INTEGER;
    v_opponent_inn
VARCHAR(32);
    v_scope
TEXT;
    v_archive_years
INTEGER;
BEGIN
SELECT c.opponent_id, c.client_id, le.inn
INTO STRICT v_opponent_id, v_client_id, v_opponent_inn
FROM cases c
    LEFT JOIN legal_entities le
ON le.person_id = c.opponent_id
WHERE c.id = p_case_id;

SELECT definition ->> 'scope', (definition ->> 'archive_years'):: INTEGER
INTO v_scope, v_archive_years
FROM business_rules
WHERE rule_type = 'conflict_of_interest' AND is_active = TRUE
ORDER BY id DESC
    LIMIT 1;

v_scope
:= COALESCE(v_scope, 'current_and_archive');
    v_archive_years
:= COALESCE(v_archive_years, 5);

RETURN EXISTS (SELECT 1
               FROM clients c
                        LEFT JOIN legal_entities le ON le.person_id = c.person_id
               WHERE (c.person_id = v_opponent_id
                   OR (NULLIF(btrim(v_opponent_inn), '') = NULLIF(btrim(le.inn), '')))
                 AND (c.person_id = v_client_id
                   OR EXISTS (SELECT 1
                              FROM cases cs
                              WHERE cs.client_id = c.person_id
                                AND cs.id <> p_case_id
                                AND (cs.status = 'active'
                                  OR (v_scope = 'current_and_archive'
                                      AND cs.status = 'closed'
                                      AND cs.closed_at >= now() - v_archive_years * INTERVAL '1 year')))));
END;
$$
LANGUAGE plpgsql STABLE;
