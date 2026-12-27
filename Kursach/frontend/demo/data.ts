import {
  emptyPerson,
  type Person,
  type Matter,
  type Rule,
  type User,
  type Settings,
  type License,
  type Role,
} from '../src/app/core/model.ts';
import { scryptSync, randomUUID } from 'node:crypto';
export function password(s: string, salt = randomUUID() as string) {
  return salt + ':' + scryptSync(s, salt, 32).toString('hex');
}
export interface Database {
  nextProgramId?: number;
  programs?: import('../src/app/core/program.ts').Entry[];
  people: Person[];
  cases: Matter[];
  users: (User & { hash: string })[];
  rules: Rule[];
  llm: Settings;
  license: License;
}
export const day = 86400000;
export function seed(): Database {
  const now = Date.now();
  const people: Person[] = [];
  function add(name: string, roles: Role[], inn = '', percent: number | null = null) {
    const id = people.length + 1;
    people.push({
      ...emptyPerson(),
      id,
      name,
      roles,
      inn,
      percent,
      kind: inn ? 'company' : 'person',
      email: 'contact' + id + '@example.org',
      phone: '+7 900 000-00-' + String(id).padStart(2, '0'),
    });
  }
  add('ООО «СтройИнвест»', ['client'], '7701234567');
  add('Смирнов Алексей Петрович', ['client', 'opponent']);
  add('Петров Иван Олегович', ['agent'], '', 10);
  add('ООО «Юрпосредник»', ['agent'], '7802345678', 15);
  add('Волкова Мария Сергеевна', ['opponent']);
  add('АО «Меридиан»', ['client', 'opponent'], '7703456789');
  add('Иванова Анна Викторовна', ['agent'], '', 12);
  add('Кузнецов Андрей Игоревич', ['client']);
  add('ООО «Вектор»', ['opponent'], '7804567890');
  add('Орлов Михаил Денисович', ['opponent']);
  add('Зайцева Елена Павловна', ['client']);
  const cases: Matter[] = [];
  function matter(
    description: string,
    client: number,
    opponent: number,
    status: Matter['status'],
    result: 'ok' | 'warning' | 'blocked',
    age: number,
    amount = 0,
  ) {
    const id = cases.length + 1,
      created = now - age * day,
      updated = now - (9 - id) * 3600000;
    const signed = status === 'active' || status === 'closed';
    cases.push({
      id,
      description,
      client,
      opponent,
      status,
      created,
      updated,
      closed: status === 'closed' ? updated : undefined,
      checks: [
        {
          result,
          at: created + 3600000,
          author: 'Анна Морозова',
          reason:
            result === 'ok'
              ? 'Стороны проверены по базе практики. Совпадений нет.'
              : result === 'warning'
                ? 'Реестр аффилированности недоступен. Проверьте связи юридических лиц вручную.'
                : 'Оппонент является клиентом по делу № 2.',
        },
      ],
      offers: amount
        ? [
            {
              id: 1,
              agent: id % 2 ? 3 : 7,
              amount,
              commission: amount / 10,
              status: status === 'closed' ? 'closed' : 'active',
              activated: created + 7200000,
              signed: signed ? created + day : undefined,
              profit: amount * 0.9,
              margin: 90,
              eligible: !signed,
            },
          ]
        : [],
    });
  }
  matter('Защита товарного знака', 1, 5, 'closed', 'ok', 139, 500000);
  matter('Спор по договору поставки', 6, 10, 'active', 'ok', 38, 420000);
  matter('Расторжение договора аренды', 8, 5, 'waiting', 'ok', 86, 180000);
  cases.at(-1)!.offers.push({
    id: 2,
    agent: 4,
    amount: 210000,
    commission: 25000,
    profit: 185000,
    margin: 88.1,
    status: 'waiting',
    eligible: true,
  });
  matter('Возмещение убытков', 2, 6, 'checking', 'blocked', 11);
  matter('Трудовой спор', 11, 10, 'active', 'ok', 8, 95000);
  matter('Корпоративный спор', 1, 9, 'checking', 'warning', 6);
  matter('Взыскание задолженности', 2, 5, 'waiting', 'ok', 3, 30000);
  cases.at(-1)!.offers.push({
    id: 2,
    agent: 4,
    amount: 40000,
    commission: 5000,
    profit: 35000,
    margin: 87.5,
    status: 'waiting',
    eligible: true,
  });
  return {
    people,
    cases,
    users: [
      {
        id: 1,
        name: 'Александр Белов',
        login: 'admin',
        active: true,
        admin: true,
        hash: password('admin123'),
      },
      {
        id: 2,
        name: 'Анна Морозова',
        login: 'manager1',
        active: true,
        admin: false,
        hash: password('manager123'),
      },
      {
        id: 3,
        name: 'Олег Волков',
        login: 'manager2',
        active: true,
        admin: false,
        hash: password('manager123'),
      },
    ],
    rules: [
      { id: 1, type: 'days', name: 'Приоритет первого агента', value: 90, active: true },
      { id: 2, type: 'years', name: 'Действующие дела и архив', value: 5, active: true },
      { id: 3, type: 'max', name: 'Максимальная комиссия', value: 30, active: true },
    ],
    llm: { provider: '', url: '', model: '', active: false, configured: false },
    license: { valid: true, sync: now, until: now + day * 365, offlineHours: 72 },
  };
}
