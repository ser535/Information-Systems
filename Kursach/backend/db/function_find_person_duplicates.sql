CREATE
OR REPLACE FUNCTION find_person_duplicates(
    p_phone VARCHAR,
    p_email VARCHAR,
    p_full_name VARCHAR,
    p_birth_date DATE,
    p_inn VARCHAR,
    p_ogrn VARCHAR,
    p_name VARCHAR
)
RETURNS TABLE (
    candidate_id INTEGER,
    candidate_name VARCHAR(512),
    similarity_score REAL,
    match_reason VARCHAR(64)
) AS $$
BEGIN
RETURN QUERY WITH target AS (
        SELECT p_phone AS phone, p_email AS email,
               p_full_name AS full_name, p_birth_date AS birth_date,
               p_inn AS inn, p_ogrn AS ogrn, p_name AS name
    ), candidates AS (
        SELECT p2.id,
            COALESCE(i2.full_name, le2.name)::VARCHAR(512) AS name,
            CASE
                WHEN NULLIF(regexp_replace(t.phone, '[^0-9]', '', 'g'), '') =
                     NULLIF(regexp_replace(p2.phone, '[^0-9]', '', 'g'), '')
                    THEN 'phone'
                WHEN NULLIF(lower(btrim(t.email)), '') =
                     NULLIF(lower(btrim(p2.email)), '')
                    THEN 'email'
                WHEN NULLIF(btrim(t.inn), '') = NULLIF(btrim(le2.inn), '')
                    THEN 'inn'
                WHEN NULLIF(btrim(t.ogrn), '') = NULLIF(btrim(le2.ogrn), '')
                    THEN 'ogrn'
                WHEN t.full_name IS NOT NULL AND i2.full_name IS NOT NULL
                    AND similarity(t.full_name, i2.full_name) > 0.6
                    THEN 'fuzzy_name'
                WHEN t.birth_date = i2.birth_date
                    AND similarity(t.full_name, i2.full_name) > 0.3
                    THEN 'name_birth_date'
                WHEN t.name IS NOT NULL AND le2.name IS NOT NULL
                    AND similarity(t.name, le2.name) > 0.6
                    THEN 'fuzzy_company_name'
            END AS reason,
            similarity(t.full_name, i2.full_name) AS name_score,
            similarity(t.name, le2.name) AS company_score
        FROM target t
        CROSS JOIN persons p2
        LEFT JOIN individuals i2 ON i2.person_id = p2.id
        LEFT JOIN legal_entities le2 ON le2.person_id = p2.id
    )
SELECT c.id,
       c.name,
       (CASE
            WHEN c.reason IN ('fuzzy_name', 'name_birth_date')
                THEN c.name_score
            WHEN c.reason = 'fuzzy_company_name'
                THEN c.company_score
            ELSE 1.0
           END)::REAL, c.reason::VARCHAR(64)
FROM candidates c
WHERE c.reason IS NOT NULL
ORDER BY 3 DESC;
END;
$$
LANGUAGE plpgsql STABLE;
