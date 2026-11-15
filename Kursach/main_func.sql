CREATE OR REPLACE FUNCTION find_client_duplicates(p_person_id INTEGER)
RETURNS TABLE (
    candidate_id INTEGER,
    candidate_name VARCHAR(512),
    similarity_score REAL,
    match_reason VARCHAR(64)
) AS $$
BEGIN
    RETURN QUERY
    WITH target AS (
        SELECT p.phone, i.full_name, le.inn
        FROM persons p
        LEFT JOIN individuals i ON i.person_id = p.id
        LEFT JOIN legal_entities le ON le.person_id = p.id
        WHERE p.id = p_person_id
    )
    SELECT
        c2.id,
        COALESCE(i2.full_name, le2.name)::VARCHAR(512),
        CASE
            WHEN t.phone IS NOT NULL AND p2.phone = t.phone THEN 1.0
            WHEN t.inn IS NOT NULL AND le2.inn = t.inn THEN 1.0
            WHEN t.full_name IS NOT NULL AND i2.full_name IS NOT NULL
                 THEN similarity(t.full_name, i2.full_name)
            ELSE 0.0
        END,
        CASE
            WHEN t.phone IS NOT NULL AND p2.phone = t.phone THEN 'phone'
            WHEN t.inn IS NOT NULL AND le2.inn = t.inn THEN 'inn'
            WHEN t.full_name IS NOT NULL AND i2.full_name IS NOT NULL
                 THEN 'fuzzy_name'
            ELSE 'unknown'
        END
    FROM target t
    JOIN clients c2 ON c2.id <> (SELECT id FROM clients WHERE person_id = p_person_id)
    JOIN persons p2 ON p2.id = c2.person_id
    LEFT JOIN individuals i2 ON i2.person_id = p2.id
    LEFT JOIN legal_entities le2 ON le2.person_id = p2.id
    WHERE (t.phone IS NOT NULL AND p2.phone = t.phone)
       OR (t.inn IS NOT NULL AND le2.inn = t.inn)
       OR (t.full_name IS NOT NULL AND i2.full_name IS NOT NULL
           AND similarity(t.full_name, i2.full_name) > 0.6)
      AND c2.merged_into_id IS NULL
    ORDER BY similarity_score DESC;
END;
$$ LANGUAGE plpgsql STABLE;

CREATE OR REPLACE PROCEDURE merge_clients(p_target_id INTEGER, p_source_id INTEGER)
LANGUAGE plpgsql AS $$
DECLARE
    v_lead_cnt INTEGER;
BEGIN
    IF p_target_id = p_source_id THEN
        RAISE EXCEPTION 'Cannot merge client with itself'
            USING ERRCODE = '23514';
    END IF;

    SELECT COUNT(*) INTO v_lead_cnt
    FROM leads WHERE client_id = p_source_id
      AND status IN ('new', 'checking', 'active');

    IF v_lead_cnt > 0 THEN
        RAISE EXCEPTION 'Source client has % active lead(s), close them first', v_lead_cnt
            USING ERRCODE = '23514';
    END IF;

    UPDATE leads SET client_id = p_target_id WHERE client_id = p_source_id;

    UPDATE clients
    SET merged_into_id = p_target_id,
        updated_at = now()
    WHERE id = p_source_id;

    COMMIT;
END;
$$;

CREATE OR REPLACE FUNCTION calculate_net_profit(p_lead_id INTEGER)
RETURNS TABLE (
    lead_id INTEGER,
    client_name VARCHAR(512),
    opponent_name VARCHAR(512),
    agent_name VARCHAR(255),
    gross_amount NUMERIC,
    commission NUMERIC,
    net_profit NUMERIC,
    profit_margin NUMERIC
) AS $$
BEGIN
    RETURN QUERY
    SELECT
        l.id,
        COALESCE(i.full_name, le.name)::VARCHAR(512),
        COALESCE(io.full_name, leo.name)::VARCHAR(512),
        ia.full_name::VARCHAR(255),
        l.amount,
        l.commission,
        l.amount - COALESCE(l.commission, 0),
        CASE
            WHEN l.amount > 0
            THEN ROUND((l.amount - COALESCE(l.commission, 0)) / l.amount * 100, 2)
            ELSE 0
        END
    FROM leads l
    JOIN clients c ON c.id = l.client_id
    JOIN persons pc ON pc.id = c.person_id
    LEFT JOIN individuals i ON i.person_id = pc.id
    LEFT JOIN legal_entities le ON le.person_id = pc.id
    JOIN opponents o ON o.id = l.opponent_id
    JOIN persons po ON po.id = o.person_id
    LEFT JOIN individuals io ON io.person_id = po.id
    LEFT JOIN legal_entities leo ON leo.person_id = po.id
    JOIN agents a ON a.id = l.agent_id
    JOIN persons pa ON pa.id = a.person_id
    JOIN individuals ia ON ia.person_id = pa.id
    WHERE l.id = p_lead_id;
END;
$$ LANGUAGE plpgsql STABLE;

CREATE OR REPLACE PROCEDURE expire_stale_leads()
LANGUAGE plpgsql AS $$
DECLARE
    v_days INTEGER;
    v_cnt INTEGER := 0;
    v_rec RECORD;
BEGIN
    SELECT (definition->>'days')::INTEGER INTO v_days
    FROM business_rules
    WHERE rule_type = 'agent_priority_duration_days'
      AND is_active = TRUE
    LIMIT 1;

    IF v_days IS NULL THEN
        v_days := 90;
    END IF;

    FOR v_rec IN
        SELECT l.id
        FROM leads l
        WHERE l.status IN ('new', 'checking')
          AND l.created_at < now() - (v_days || ' days')::INTERVAL
          AND l.contract_signed_at IS NULL
    LOOP
        UPDATE leads
        SET agent_id = NULL,
            status = 'new',
            updated_at = now()
        WHERE id = v_rec.id;

        v_cnt := v_cnt + 1;
    END LOOP;

    RAISE NOTICE 'Expired % stale lead(s) older than % days', v_cnt, v_days;
    COMMIT;
END;
$$;