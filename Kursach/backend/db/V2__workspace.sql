BEGIN;
alter table users add column login varchar(48), add column revision bigint not null default 1, alter column email drop not null;
do $$
declare u record; base text; candidate text;
begin
 for u in select id,email from users order by id loop
   base := left(regexp_replace(lower(split_part(u.email,'@',1)), '[^a-zа-яё0-9._-]', '_','g'),32);
   candidate := coalesce(nullif(base,''),'user');
   while exists(select from users where lower(login)=candidate) loop
     candidate := 'user_'||u.id||'_'||left(md5(random()::text),6);
   end loop;
   update users set login=candidate where id=u.id;
 end loop;
end $$;
alter table users alter column login set not null;
create unique index users_login_ci on users(lower(login));
alter table persons add column version bigint not null default 1;
alter table individuals add column inn varchar(12) unique check (inn ~ '^[0-9]{12}$');
alter table legal_entities add constraint company_inn_format check (inn ~ '^[0-9]{10}$');
alter table cases add column version bigint not null default 1;
alter table business_rules add column version bigint not null default 1, add column draft jsonb, add column has_published boolean not null default true;
alter table leads add column suspended_status varchar(32);
create table case_events(id bigserial primary key,case_id int not null references cases(id),actor int references users(id), action text not null, at timestamptz not null default now(),version bigint not null);
create view directory as
 select p.id,p.version,coalesce(i.full_name,l.name) name,
 case when i.person_id is null then 'company' else 'person' end kind,
 coalesce(p.phone,'') phone,coalesce(p.address,'') address,coalesce(p.email,'') email,
 coalesce(i.inn,l.inn,'') inn,coalesce(i.birth_date::text,'') birth,
 coalesce(l.short_name,'') "shortName",coalesce(l.ogrn,'') ogrn,
 a.commission_default as percent,
 array_remove(array[case when c.person_id is not null then 'client' end,case when o.person_id is not null then 'opponent' end,case when a.person_id is not null then 'agent' end],null) roles
 from persons p left join individuals i on p.id=i.person_id left join legal_entities l on p.id=l.person_id
 left join clients c on c.person_id=p.id left join agents a on a.person_id=p.id left join opponents o on o.person_id=p.id;
create view staff as select u.id,u.login,u.full_name name,u.is_active active,u.revision,
 exists(select from user_roles ur join roles r on ur.role_id=r.id where ur.user_id=u.id and r.code='ADMIN') admin
 from users u where exists(select from user_roles ur join roles r on ur.role_id=r.id where ur.user_id=u.id and r.code in ('ADMIN','MANAGER'));
create view matters as select c.id,c.version,c.client_id client,c.opponent_id opponent,c.description,c.status,
 floor(extract(epoch from c.created_at)*1000)::bigint created,floor(extract(epoch from c.updated_at)*1000)::bigint updated,
 floor(extract(epoch from c.closed_at)*1000)::bigint closed,u.full_name "updatedBy" from cases c left join users u on u.id=c.updated_by;
create view offers as select id,case_id,agent_id agent,amount,commission,status,
 floor(extract(epoch from activated_at)*1000)::bigint activated,floor(extract(epoch from contract_signed_at)*1000)::bigint signed,
 amount-commission profit,coalesce(round((amount-commission)*100/nullif(amount,0),2),0) margin from leads;
create view reviews as select c.id,c.case_id,c.result,coalesce(c.reason,'') reason,coalesce(u.full_name,'—') author,
 floor(extract(epoch from c.checked_at)*1000)::bigint at from conflict_checks c left join users u on u.id=c.checked_by;
-- A restored priority keeps its original deadline, including time spent cancelled.
create or replace function fn_set_lead_activated_at() returns trigger language plpgsql as $$
begin
 if new.status='active' then
   if tg_op='INSERT' then
     new.activated_at=coalesce(new.activated_at,now());
   elsif old.status='cancelled' and old.suspended_status='active' then
     new.activated_at=old.activated_at;
   elsif old.status<>'active' then
     new.activated_at=now();
   end if;
 end if;
 return new;
end $$;
COMMIT;
