-- New installations contain only role definitions and the three baseline policies.
BEGIN;
INSERT INTO roles(code,name) VALUES ('ADMIN','Администратор'),('MANAGER','Юрист');
INSERT INTO business_rules(rule_type,name,definition) VALUES
 ('agent_priority_duration_days','Срок приоритета агента','{"days":90}'),
 ('conflict_of_interest','Проверка конфликтов','{"scope":"current_and_archive","archive_years":5}'),
 ('commission_max_percent','Лимит комиссии агента','{"max_percent":30}');
COMMIT;
