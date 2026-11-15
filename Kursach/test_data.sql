INSERT INTO roles (code, name, description) VALUES
    ('ADMIN', 'Organization Administrator', 'Full access, manages settings and license'),
    ('MANAGER', 'Sales Manager / Lawyer', 'Works with leads, clients and agents');

INSERT INTO users (email, password_hash, full_name) VALUES
    ('admin@lawfirm.ru', digest('admin123', 'sha256'), 'Kobik Nikita Alekseevich'),
    ('manager1@lawfirm.ru', digest('manager123', 'sha256'), 'Gladyshev Ivan'),
    ('manager2@lawfirm.ru', digest('manager123', 'sha256'), 'Khloptsov Sergey');

INSERT INTO user_roles (user_id, role_id)
SELECT u.id, r.id FROM users u, roles r
WHERE u.email = 'admin@lawfirm.ru' AND r.code = 'ADMIN';

INSERT INTO user_roles (user_id, role_id)
SELECT u.id, r.id FROM users u, roles r
WHERE u.email IN ('manager1@lawfirm.ru', 'manager2@lawfirm.ru')
  AND r.code = 'MANAGER';

INSERT INTO persons (phone, email, address) VALUES
    ('+79111234567', 'smirnov@mail.ru', 'Saint Petersburg, Nevsky pr. 1'),
    ('+74951234567', 'info@stroyinvest.ru', 'Moscow, Tverskaya 10'),
    ('+79111234567', 'a.smirnov@gmail.com', 'Saint Petersburg, Nevsky pr. 1'),
    ('+74955005555', 'info@sber.ru', 'Moscow, Vavilova 19'),
    ('+74951112233', 'info@ds-sber.ru', 'Moscow, Vavilova 19/2'),
    ('+79001112233', 'petrov@agent.ru', NULL),
    ('+79004445566', 'info@jurposred.ru', NULL),
    ('+79007778899', 'ivanova@agent.ru', NULL);

INSERT INTO individuals (person_id, full_name, birth_date)
SELECT p.id, 'Smirnov Aleksey Petrovich', '1980-05-15'
FROM persons p WHERE p.phone = '+79111234567' AND p.email = 'smirnov@mail.ru';

INSERT INTO individuals (person_id, full_name, birth_date)
SELECT p.id, 'Smirnov A.P.', '1980-05-15'
FROM persons p WHERE p.phone = '+79111234567' AND p.email = 'a.smirnov@gmail.com';

INSERT INTO legal_entities (person_id, name, short_name, inn, ogrn)
SELECT p.id, 'OOO StroyInvest', 'StroyInvest', '7701234567', '1027700123456'
FROM persons p WHERE p.email = 'info@stroyinvest.ru';

INSERT INTO legal_entities (person_id, name, short_name, inn, ogrn)
SELECT p.id, 'PAO Sberbank', 'Sberbank', '7707083893', '1027700132547'
FROM persons p WHERE p.email = 'info@sber.ru';

INSERT INTO legal_entities (person_id, name, short_name, inn, ogrn)
SELECT p.id, 'AO Dochernyaya Struktura Sbera', 'DS Sbera', '7731234567', '1127700111222'
FROM persons p WHERE p.email = 'info@ds-sber.ru';

INSERT INTO clients (person_id, created_by)
SELECT p.id, (SELECT id FROM users WHERE email = 'admin@lawfirm.ru')
FROM persons p WHERE p.email IN ('smirnov@mail.ru', 'info@stroyinvest.ru',
    'a.smirnov@gmail.com', 'info@sber.ru', 'info@ds-sber.ru');

INSERT INTO agents (person_id, commission_default, is_active, created_by)
SELECT p.id, 10.00, TRUE, (SELECT id FROM users WHERE email = 'admin@lawfirm.ru')
FROM persons p WHERE p.email = 'petrov@agent.ru';

INSERT INTO agents (person_id, commission_default, is_active, created_by)
SELECT p.id, 15.00, TRUE, (SELECT id FROM users WHERE email = 'admin@lawfirm.ru')
FROM persons p WHERE p.email = 'info@jurposred.ru';

INSERT INTO agents (person_id, commission_default, is_active, created_by)
SELECT p.id, 12.00, FALSE, (SELECT id FROM users WHERE email = 'admin@lawfirm.ru')
FROM persons p WHERE p.email = 'ivanova@agent.ru';

INSERT INTO opponents (person_id, created_by)
SELECT p.id, (SELECT id FROM users WHERE email = 'admin@lawfirm.ru')
FROM persons p WHERE p.email IN ('info@sber.ru', 'info@ds-sber.ru');

INSERT INTO business_rules (rule_type, name, definition, created_by)
SELECT 'agent_priority_duration_days', 'Agent priority duration (days)',
    '{"days": 90}', (SELECT id FROM users WHERE email = 'admin@lawfirm.ru');

INSERT INTO business_rules (rule_type, name, definition, created_by)
SELECT 'conflict_of_interest', 'Block cases against current clients',
    '{"scope": "current_and_archive", "archive_years": 5}',
    (SELECT id FROM users WHERE email = 'admin@lawfirm.ru');

INSERT INTO business_rules (rule_type, name, definition, created_by)
SELECT 'commission_max_percent', 'Maximum agent commission (%)',
    '{"max_percent": 30}',
    (SELECT id FROM users WHERE email = 'admin@lawfirm.ru');

INSERT INTO leads (client_id, opponent_id, agent_id, description, amount,
    commission, status, created_by)
SELECT
    (SELECT c.id FROM clients c
     JOIN persons p ON p.id = c.person_id
     WHERE p.email = 'smirnov@mail.ru'),
    (SELECT o.id FROM opponents o
     JOIN persons p ON p.id = o.person_id
     WHERE p.email = 'info@sber.ru'),
    (SELECT a.id FROM agents a
     JOIN persons p ON p.id = a.person_id
     WHERE p.email = 'petrov@agent.ru'),
    'Debt collection on credit',
    300000.00, 30000.00, 'new',
    (SELECT id FROM users WHERE email = 'manager1@lawfirm.ru');

INSERT INTO leads (client_id, opponent_id, agent_id, description, amount,
    commission, status, created_by)
SELECT
    (SELECT c.id FROM clients c
     JOIN persons p ON p.id = c.person_id
     WHERE p.email = 'smirnov@mail.ru'),
    (SELECT o.id FROM opponents o
     JOIN persons p ON p.id = o.person_id
     WHERE p.email = 'info@sber.ru'),
    (SELECT a.id FROM agents a
     JOIN persons p ON p.id = a.person_id
     WHERE p.email = 'info@jurposred.ru'),
    'Debt collection on credit (duplicate lead)',
    320000.00, 40000.00, 'new',
    (SELECT id FROM users WHERE email = 'manager2@lawfirm.ru');

INSERT INTO leads (client_id, opponent_id, agent_id, description, amount,
    commission, status, created_by)
SELECT
    (SELECT c.id FROM clients c
     JOIN persons p ON p.id = c.person_id
     WHERE p.email = 'info@stroyinvest.ru'),
    (SELECT o.id FROM opponents o
     JOIN persons p ON p.id = o.person_id
     WHERE p.email = 'info@ds-sber.ru'),
    (SELECT a.id FROM agents a
     JOIN persons p ON p.id = a.person_id
     WHERE p.email = 'petrov@agent.ru'),
    'Corporate dispute',
    1500000.00, 150000.00, 'new',
    (SELECT id FROM users WHERE email = 'manager1@lawfirm.ru');

INSERT INTO leads (client_id, opponent_id, agent_id, description, amount,
    commission, status, contract_signed_at, created_by)
SELECT
    (SELECT c.id FROM clients c
     JOIN persons p ON p.id = c.person_id
     WHERE p.email = 'info@stroyinvest.ru'),
    (SELECT o.id FROM opponents o
     JOIN persons p ON p.id = o.person_id
     WHERE p.email = 'info@sber.ru'),
    (SELECT a.id FROM agents a
     JOIN persons p ON p.id = a.person_id
     WHERE p.email = 'petrov@agent.ru'),
    'Trademark protection',
    500000.00, 50000.00, 'closed',
    now() - INTERVAL '30 days',
    (SELECT id FROM users WHERE email = 'manager1@lawfirm.ru');

INSERT INTO llm_settings (provider, base_url, model, api_token_encrypted,
    is_active, updated_by)
VALUES ('yandexgpt',
    'https://llm.api.cloud.yandex.net/foundationModels/v1',
    'yandexgpt-lite',
    pgp_sym_encrypt('test-token-12345', 'secret-key'),
    TRUE,
    (SELECT id FROM users WHERE email = 'admin@lawfirm.ru'));

INSERT INTO license_activations (activation_key, jwt_token, last_successful_sync)
VALUES ('LAWFIRM-DEMO-2026', 'eyJhbGciOiJIUzI1NiJ9.demo', now());