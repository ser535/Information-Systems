CREATE
OR REPLACE FUNCTION calculate_net_profit(p_lead_id INTEGER)
RETURNS TABLE (
lead_id INTEGER,
client_name VARCHAR(512),
opponent_name VARCHAR(512),
agent_name VARCHAR(512),
gross_amount NUMERIC,
commission NUMERIC,
net_profit NUMERIC,
profit_margin NUMERIC
) AS $$
BEGIN
RETURN QUERY
SELECT l.id,
       COALESCE(i.full_name, le.name)::VARCHAR(512), COALESCE(io.full_name, leo.name)::VARCHAR(512), COALESCE(ia.full_name, lea.name)::VARCHAR(512), l.amount,
       l.commission,
       l.amount - COALESCE(l.commission, 0),
       CASE
           WHEN l.amount > 0
               THEN ROUND((l.amount - COALESCE(l.commission, 0)) / l.amount * 100, 2)
           ELSE 0
           END
FROM leads l
         JOIN cases cs ON cs.id = l.case_id
         JOIN clients c ON c.person_id = cs.client_id
         LEFT JOIN individuals i ON i.person_id = c.person_id
         LEFT JOIN legal_entities le ON le.person_id = c.person_id
         JOIN opponents o ON o.person_id = cs.opponent_id
         LEFT JOIN individuals io ON io.person_id = o.person_id
         LEFT JOIN legal_entities leo ON leo.person_id = o.person_id
         JOIN agents a ON a.person_id = l.agent_id
         LEFT JOIN individuals ia ON ia.person_id = a.person_id
         LEFT JOIN legal_entities lea ON lea.person_id = a.person_id
WHERE l.id = p_lead_id;
END;
$$
LANGUAGE plpgsql STABLE;
