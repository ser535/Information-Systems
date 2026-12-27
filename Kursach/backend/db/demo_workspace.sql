-- Optional local sample. The reserved example.test addresses identify this batch.
BEGIN;
DO $$
DECLARE
  actor int := (select min(id) from staff where admin and active);
  names text[] := array[
    'Северная линия','Невский причал','Маяк Проект','Ладога Сервис','Медный мост',
    'Балтийские системы','Вектор Плюс','Карельский лес','Парус Логистика','Финский берег',
    'Котова Елена Игоревна','Орлов Максим Сергеевич','Сафина Алина Олеговна',
    'Рыбаков Денис Павлович','Зорина Вера Андреевна','Лебедев Глеб Ильич',
    'Соколова Кира Петровна','Васильев Антон Романович','Крылова Дарья Львовна',
    'Белов Артём Игоревич','Лукина Марина Ильинична','Ким Павел Олегович',
    'Громова Ольга Алексеевна','Волков Илья Денисович'];
  ids int[] := '{}';
  pid int;
  cid int;
  agent int;
  fee numeric;
  n int := 0;
  r record;
  started timestamptz;
  touched timestamptz;
BEGIN
  IF actor IS NULL THEN RAISE EXCEPTION 'Нужен активный администратор'; END IF;
  IF EXISTS (select from persons where email like 'lexflow.demo.%@example.test') THEN
    RAISE NOTICE 'Демонстрационные записи уже загружены';
    RETURN;
  END IF;
  FOR i IN 1..24 LOOP
    insert into persons(email,phone,address,created_at)
      values ('lexflow.demo.'||i||'@example.test','+7 (000) 555-00-'||lpad(i::text,2,'0'),
              'Санкт-Петербург, ул. Примерная, д. '||i,now()-interval '150 days')
      returning id into pid;
    ids[i] := pid;
    IF i<=10 THEN
      insert into legal_entities(person_id,name,short_name,inn,ogrn)
        values(pid,'ООО «'||names[i]||'»',names[i],(7800000000+i)::text,(1267800000000+i)::text);
    ELSE
      insert into individuals(person_id,full_name,birth_date,inn)
        values(pid,names[i],date '1970-01-01'+i*433,(780000000000+i)::text);
    END IF;
    IF i<=5 OR i BETWEEN 11 AND 15 THEN
      insert into clients(person_id,created_by) values(pid,actor);
    END IF;
    IF i BETWEEN 6 AND 10 OR i BETWEEN 16 AND 20 OR i=1 THEN
      insert into opponents(person_id,created_by) values(pid,actor);
    END IF;
    IF i>=21 THEN
      insert into agents(person_id,commission_default,created_by) values(pid,5+(i-21)*3,actor);
    END IF;
  END LOOP;
  FOR r IN SELECT * FROM (VALUES
    (1,6,'closed',110,'Взыскание долга за поставку оборудования'),
    (11,16,'closed',95,'Раздел совместно приобретённого имущества'),
    (3,7,'closed',80,'Возврат обеспечительного платежа за офис'),
    (12,8,'cancelled',65,'Расторжение договора ремонта квартиры'),
    (4,10,'cancelled',58,'Возмещение расходов на хранение груза'),
    (2,9,'waiting',88,'Неустойка за просрочку перевозки'),
    (5,6,'waiting',83,'Устранение дефектов проектной документации'),
    (13,17,'active',37,'Взыскание задолженности по расписке'),
    (14,8,'active',28,'Оспаривание увольнения и выплата компенсации'),
    (1,7,'active',24,'Защита товарного знака в интернет-магазине'),
    (15,18,'waiting',18,'Определение порядка пользования квартирой'),
    (3,9,'waiting',12,'Компенсация за повреждение груза в пути'),
    (11,10,'waiting',7,'Возврат аванса по договору бронирования'),
    (4,1,'checking',5,'Спор о стоимости технического обслуживания'),
    (12,19,'checking',4,'Установление границ земельного участка'),
    (13,20,'new',3,'Оспаривание завещания'),
    (2,8,'new',2,'Пересмотр арендной платы за склад'),
    (14,16,'new',1,'Возмещение ущерба после затопления квартиры')
  ) x(c,o,st,days,title) LOOP
    n := n+1;
    started := now()-r.days*interval '1 day';
    touched := started + interval '12 hours';
    insert into cases(client_id,opponent_id,description,status,created_by,updated_by,created_at,updated_at,closed_at)
    values(ids[r.c],ids[r.o],r.title,r.st,actor,actor,started,touched,
           case when r.st='closed' then touched end) returning id into cid;
    IF r.st='new' THEN CONTINUE; END IF;
    insert into conflict_checks(case_id,result,reason,checked_by,checked_at)
    values(cid,case when r.o=1 then 'blocked' when r.st='checking' then 'warning' else 'ok' end,
      case when r.o=1 then 'Оппонент является клиентом по другому действующему делу.'
           when r.st='checking' then 'Требуется уточнить родственные связи сторон.'
           else 'По результатам проверки конфликтов не выявлено.' end,actor,started+interval '1 hour');
    FOR j IN 1..(case when r.st='waiting' then 3 else 1 end) LOOP
      agent := ids[21+(n+j)%4];
      fee := 45000+((n*7+j*3)%31)*12500;
      insert into leads(case_id,agent_id,amount,commission,status,activated_at,contract_signed_at,
                        created_by,updated_by,created_at,updated_at,suspended_status)
      values(cid,agent,fee,fee*(select commission_default from agents where person_id=agent)/100,
        case when r.st='waiting' and j=1 then 'active' else r.st end,
        case when j=1 and r.st in ('waiting','active','closed') then started+interval '3 hours' end,
        case when r.st in ('active','closed') then started+interval '8 hours' end,
        actor,actor,started+interval '2 hours',touched,case when r.st='cancelled' then 'checking' end);
    END LOOP;
  END LOOP;
END $$;
COMMIT;
