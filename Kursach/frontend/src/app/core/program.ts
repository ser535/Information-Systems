import type { Matter, Person, Offer, Check } from './model.ts';

export type Scope = 'case' | 'offers' | 'checks' | 'both';
export type Value = number | string;
export interface Condition {
  field: string;
  op: string;
  value: Value;
  rhs?: string;
}
export interface Branch {
  kind: 'if';
  mode: 'all' | 'any';
  tests: Condition[];
  body: Block[];
  otherwise: Block[];
}
export interface Loop {
  kind: 'offers' | 'checks';
  body: Block[];
}
export interface Action {
  kind: 'set';
  key: string;
  value: Value;
  from?: string;
}
export type Block = Branch | Loop | Action;
export interface Program {
  id: number;
  name: string;
  priority: number;
  blocks: Block[];
}
export interface Entry {
  id: number;
  version: number;
  published?: Program;
  draft?: Program;
  enabled: boolean;
  by: string;
  at: number;
}
export interface Policy {
  days: number;
  max: number;
  years: number;
}
export interface Limits extends Policy {
  minAmount: number;
  floor: number;
  minMargin: number;
  lockParties: string;
  lockCancel: string;
  lockNew: string;
  lockPrice: string;
  deny: string;
  note: string;
}
export interface Field {
  label: string;
  scope: Scope;
  unit?: string;
  choices?: Record<string, string>;
  role?: 'client' | 'opponent' | 'agent';
  read: (ctx: Context) => Value;
}
interface Context {
  m: Matter;
  person: (id: number) => Person;
  o?: Offer;
  c?: Check;
}
export const kinds = { person: 'Физическое лицо', company: 'Юридическое лицо' };
const verdicts = {
  ok: 'Конфликта нет',
  warning: 'Ручная проверка',
  blocked: 'Конфликт',
  none: 'Не проверено',
};
const status = {
  new: 'Новое',
  waiting: 'Ожидает договора',
  checking: 'На проверке',
  active: 'В работе',
  closed: 'Закрыто',
  cancelled: 'Отменено',
};
const yesNo = { yes: 'Да', no: 'Нет' };
const ratio = (n: number, d: number) => (d ? Math.round((n * 10000) / d) / 100 : 0);
export const fields: Record<string, Field> = {
  caseAge: {
    label: 'Возраст дела',
    scope: 'case',
    unit: 'дн.',
    read: (x) => Math.floor((Date.now() - x.m.created) / 86400000),
  },
  clientName: {
    label: 'Имя или название клиента',
    scope: 'case',
    read: (x) => x.person(x.m.client).name,
  },
  opponentName: {
    label: 'Имя или название оппонента',
    scope: 'case',
    read: (x) => x.person(x.m.opponent).name,
  },
  clientInn: { label: 'ИНН клиента', scope: 'case', read: (x) => x.person(x.m.client).inn },
  opponentInn: { label: 'ИНН оппонента', scope: 'case', read: (x) => x.person(x.m.opponent).inn },
  client: { label: 'Клиент', role: 'client', scope: 'case', read: (x) => x.m.client },
  opponent: { label: 'Оппонент', role: 'opponent', scope: 'case', read: (x) => x.m.opponent },
  clientKind: {
    label: 'Тип клиента',
    scope: 'case',
    choices: kinds,
    read: (x) => x.person(x.m.client).kind,
  },
  opponentKind: {
    label: 'Тип оппонента',
    scope: 'case',
    choices: kinds,
    read: (x) => x.person(x.m.opponent).kind,
  },
  description: { label: 'Описание дела', scope: 'case', read: (x) => x.m.description },
  status: { label: 'Статус дела', scope: 'case', choices: status, read: (x) => x.m.status },
  result: {
    label: 'Последняя проверка',
    scope: 'case',
    choices: verdicts,
    read: (x) => x.m.checks[0]?.result ?? 'none',
  },
  offerCount: { label: 'Число предложений', scope: 'case', unit: 'шт.', read: (x) => x.m.offers.length },
  checkCount: { label: 'Число проверок', scope: 'case', unit: 'шт.', read: (x) => x.m.checks.length },
  clientContact: {
    label: 'Есть контакт клиента',
    scope: 'case',
    choices: yesNo,
    read: (x) => (x.person(x.m.client).phone || x.person(x.m.client).email ? 'yes' : 'no'),
  },
  opponentContact: {
    label: 'Есть контакт оппонента',
    scope: 'case',
    choices: yesNo,
    read: (x) => (x.person(x.m.opponent).phone || x.person(x.m.opponent).email ? 'yes' : 'no'),
  },
  offerState: {
    label: 'Статус предложения',
    scope: 'offers',
    choices: {
      new: 'Новое',
      checking: 'На проверке',
      waiting: 'В очереди',
      active: 'С приоритетом',
      expired: 'Срок истёк',
      cancelled: 'Отменено',
      closed: 'Закрыто',
    },
    read: (x) => x.o!.status,
  },
  agentName: {
    label: 'Имя или название агента',
    scope: 'offers',
    read: (x) => x.person(x.o!.agent).name,
  },
  agentInn: { label: 'ИНН агента', scope: 'offers', read: (x) => x.person(x.o!.agent).inn },
  agentContact: {
    label: 'Есть контакт агента',
    scope: 'offers',
    choices: yesNo,
    read: (x) => (x.person(x.o!.agent).phone || x.person(x.o!.agent).email ? 'yes' : 'no'),
  },
  agent: { label: 'Агент', scope: 'offers', role: 'agent', read: (x) => x.o!.agent },
  agentKind: {
    label: 'Тип агента',
    scope: 'offers',
    choices: kinds,
    read: (x) => x.person(x.o!.agent).kind,
  },
  rate: {
    label: 'Ставка агента',
    scope: 'offers',
    unit: '%',
    read: (x) => x.person(x.o!.agent).percent ?? 0,
  },
  amount: { label: 'Сумма договора', scope: 'offers', unit: '₽', read: (x) => x.o!.amount },
  commission: { label: 'Комиссия', scope: 'offers', unit: '₽', read: (x) => x.o!.commission },
  percent: {
    label: 'Доля комиссии',
    scope: 'offers',
    unit: '%',
    read: (x) => ratio(x.o!.commission, x.o!.amount),
  },
  profit: {
    label: 'Чистая прибыль',
    scope: 'offers',
    unit: '₽',
    read: (x) => Math.round((x.o!.amount - x.o!.commission) * 100) / 100,
  },
  margin: {
    label: 'Маржа',
    scope: 'offers',
    unit: '%',
    read: (x) => ratio(x.o!.amount - x.o!.commission, x.o!.amount),
  },
  checkAge: {
    label: 'Давность проверки',
    scope: 'checks',
    unit: 'дн.',
    read: (x) => Math.floor((Date.now() - x.c!.at) / 86400000),
  },
  author: { label: 'Проверяющий', scope: 'checks', read: (x) => x.c!.author },
  verdict: {
    label: 'Результат проверки',
    scope: 'checks',
    choices: { ok: verdicts.ok, blocked: verdicts.blocked, warning: verdicts.warning },
    read: (x) => x.c!.result,
  },
  reason: { label: 'Обоснование проверки', scope: 'checks', read: (x) => x.c!.reason },
};
export const comparisons: Record<string, string> = {
  eq: 'равно',
  ne: 'не равно',
  gt: '>',
  ge: '≥',
  lt: '<',
  le: '≤',
  has: 'содержит',
  lacks: 'не содержит',
};
export function operators(f: Field) {
  return f.unit
    ? ['eq', 'ne', 'gt', 'ge', 'lt', 'le']
    : f.choices || f.role
      ? ['eq', 'ne']
      : ['has', 'lacks', 'eq', 'ne'];
}
export interface Spec {
  label: string;
  unit?: string;
  min?: number;
  max?: number;
  initial: Value;
}
export const actions: Record<string, Spec> = {
  max: { min: 0, max: 100, label: 'Лимит комиссии агента', unit: '%', initial: 15 },
  days: { min: 1, max: 3650, label: 'Срок приоритета агента', unit: 'дн.', initial: 60 },
  years: { min: 0, max: 100, label: 'Глубина архива', unit: 'лет', initial: 10 },
  minAmount: { min: 0, max: 999999999999.99, label: 'Минимальная сумма', unit: '₽', initial: 50000 },
  floor: { min: 0, max: 999999999999.99, label: 'Минимальная прибыль', unit: '₽', initial: 10000 },
  minMargin: { min: 0, max: 100, label: 'Минимальная маржа', unit: '%', initial: 80 },
  lockParties: { label: 'Запретить смену сторон', initial: 'Состав участников согласован' },
  lockCancel: { label: 'Запретить отмену дела', initial: 'Для отмены требуется согласование' },
  lockNew: { label: 'Запретить новые предложения', initial: 'Приём предложений завершён' },
  lockPrice: { label: 'Запретить изменение условий', initial: 'Финансовые условия зафиксированы' },
  deny: { label: 'Запретить подписание', initial: 'Требуется согласование руководителя' },
  note: { label: 'Сообщение менеджеру', initial: 'Проверьте условия сделки' },
};
export const nested = (scope: Scope, kind: 'offers' | 'checks'): Scope =>
  scope === 'case' || scope === kind ? kind : 'both';
export const available = (key: string, scope: Scope) =>
  Object.hasOwn(fields, key) &&
  (fields[key].scope === 'case' || fields[key].scope === scope || scope === 'both');
export function compatible(a: Field, b: Field) {
  if (a.unit) return !!b.unit;
  if (a.role) return !!b.role;
  if (a.choices) return !!b.choices && Object.keys(a.choices).some((k) => Object.hasOwn(b.choices!, k));
  return !(b.unit || b.role || b.choices);
}
export function validate(p: Program, people: Person[]): string {
  if (!p || typeof p.name !== 'string' || !p.name.trim() || p.name.length > 120)
    return 'Введите название правила до 120 символов.';
  if (!Number.isSafeInteger(p.priority)) return 'Укажите приоритет целым числом.';
  let budget = 500;
  function visit(blocks: Block[], scope: Scope, level: number): string {
    if (!Array.isArray(blocks) || !blocks.length) return 'Добавьте действие в пустой блок.';
    if (level > 32) return 'Допускается до 32 уровней вложенности.';
    for (const b of blocks) {
      if (--budget < 0) return 'Сократите правило до 500 блоков и условий.';
      if (b.kind === 'if') {
        if (
          !['all', 'any'].includes(b.mode) ||
          !Array.isArray(b.tests) ||
          !b.tests.length ||
          !Array.isArray(b.otherwise)
        )
          return 'Укажите условие.';
        for (const t of b.tests) {
          const f = fields[t.field];
          if (--budget < 0 || !available(t.field, scope) || !operators(f).includes(t.op))
            return 'Проверьте поле, оператор и область условия.';
          if (t.rhs) {
            if (!available(t.rhs, scope) || !compatible(f, fields[t.rhs]))
              return 'Для сравнения нужны поля совместимых типов.';
          } else if (
            f.role
              ? !people.some((x) => x.id === t.value && x.roles.includes(f.role!))
              : f.choices
                ? typeof t.value !== 'string' || !Object.hasOwn(f.choices, t.value)
                : f.unit
                  ? !Number.isFinite(t.value)
                  : typeof t.value !== 'string' || !t.value.trim() || t.value.length > 255
          )
            return 'Укажите значение для поля «' + f.label + '».';
        }
        const issue =
          visit(b.body, scope, level + 1) ||
          (b.otherwise.length ? visit(b.otherwise, scope, level + 1) : '');
        if (issue) return issue;
      } else if (b.kind === 'checks' || b.kind === 'offers') {
        const issue = visit(b.body, nested(scope, b.kind), level + 1);
        if (issue) return issue;
      } else if (b.kind === 'set' && Object.hasOwn(actions, b.key)) {
        const a = actions[b.key],
          v = b.value;
        if (b.from !== undefined) {
          if (
            !available(b.from, scope) ||
            !['₽', '%'].includes(a.unit ?? '') ||
            fields[b.from].unit !== a.unit ||
            typeof v !== 'number' ||
            !Number.isFinite(v) ||
            Math.abs(v) > a.max! ||
            Math.round(v * 100) / 100 !== v
          )
            return 'Выберите совместимое поле и поправку в пределах ±' + a.max + ' ' + a.unit + '.';
          continue;
        }
        if (
          a.unit
            ? typeof v !== 'number' ||
              !Number.isFinite(v) ||
              v < a.min! ||
              v > a.max! ||
              (['days', 'years'].includes(b.key)
                ? !Number.isInteger(v)
                : Math.round(v * 100) / 100 !== v)
            : typeof v !== 'string' || !v.trim() || v.length > 200
        )
          return a.unit
            ? a.label +
                ' — от ' +
                a.min +
                ' до ' +
                a.max +
                ' ' +
                a.unit +
                ' ' +
                (['days', 'years'].includes(b.key)
                  ? 'Только целые значения.'
                  : 'До двух знаков после запятой.')
            : 'Введите текст до 200 символов.';
      } else return 'Действие недоступно в этом блоке.';
    }
    return '';
  }
  return visit(p.blocks, 'case', 1);
}
function test(t: Condition, x: Context) {
  const clean = (v: Value) => (typeof v === 'string' ? v.trim().toLowerCase() : v);
  const a = clean(fields[t.field].read(x)),
    b = clean(t.rhs ? fields[t.rhs].read(x) : t.value);
  switch (t.op) {
    case 'eq':
      return a === b;
    case 'ne':
      return a !== b;
    case 'gt':
      return a > b;
    case 'ge':
      return a >= b;
    case 'lt':
      return a < b;
    case 'le':
      return a <= b;
    case 'has':
      return String(a).includes(String(b));
    case 'lacks':
      return !String(a).includes(String(b));
    default:
      return false;
  }
}
export function active(entries: Entry[], candidate?: Program) {
  const items = entries.flatMap((e) =>
    e.enabled && e.published && e.id !== candidate?.id ? [e.published] : [],
  );
  if (candidate) items.push(candidate);
  return items.sort((a, b) => a.priority - b.priority || (a.id || Infinity) - (b.id || Infinity));
}
export interface Hit {
  program: number;
  name: string;
  key: string;
  value: Value;
  offer?: number;
  check?: number;
}
export function evaluate(m: Matter, people: Person[], policy: Policy, programs: Program[]) {
  const base: Limits = {
    ...policy,
    minAmount: 0,
    floor: 0,
    minMargin: 0,
    lockParties: '',
    lockCancel: '',
    lockNew: '',
    lockPrice: '',
    deny: '',
    note: '',
  };
  const offers = new Map(m.offers.map((o) => [o.id, { ...base }]));
  const hits: Hit[] = [];
  const person = (id: number) => people.find((p) => p.id === id)!;
  const ctx = { m, person };
  let remaining = 50000;
  let overflow = false;
  function run(items: Block[], p: Program, x: Context, index?: number) {
    for (const b of items) {
      if (--remaining < 0) {
        overflow = true;
        return;
      }
      if (b.kind === 'if') {
        const pass =
          b.mode === 'all' ? b.tests.every((t) => test(t, x)) : b.tests.some((t) => test(t, x));
        run(pass ? b.body : b.otherwise, p, x, index);
      } else if (b.kind === 'offers') {
        for (const o of m.offers) {
          if (overflow) return;
          run(b.body, p, { ...x, o }, index);
        }
      } else if (b.kind === 'checks') {
        for (const [i, c] of m.checks.entries()) {
          if (overflow) return;
          run(b.body, p, { ...x, c }, i + 1);
        }
      } else if (b.kind === 'set') {
        const spec = actions[b.key];
        const value = b.from
          ? Math.max(
              spec.min!,
              Math.min(
                spec.max!,
                Math.round((Number(fields[b.from].read(x)) + Number(b.value)) * 100) / 100,
              ),
            )
          : b.value;
        const patch = { [b.key]: value };
        if (x.o && !['years', 'lockParties', 'lockCancel', 'lockNew'].includes(b.key))
          Object.assign(offers.get(x.o.id)!, patch);
        else {
          Object.assign(base, patch);
          for (const l of offers.values()) Object.assign(l, patch);
        }
        hits.push({ program: p.id, name: p.name, key: b.key, value, offer: x.o?.id, check: index });
      }
    }
  }
  for (const p of programs) run(p.blocks, p, ctx);
  if (overflow) {
    const deny = 'Превышен объём вычислений. Обратитесь к администратору.';
    Object.assign(base, policy, { deny, note: deny });
    for (const offer of offers.values()) Object.assign(offer, base);
    hits.length = 0;
  }
  return { base, offers, hits, overflow };
}
export function restriction(l: Limits, o: Offer) {
  if (o.amount < l.minAmount) return 'Минимальная сумма — ' + l.minAmount + ' ₽';
  if (o.commission > Math.round(o.amount * l.max) / 100) return 'Лимит комиссии агента — ' + l.max + '%';
  if (Math.round((o.amount - o.commission) * 100) / 100 < l.floor)
    return 'Минимальная прибыль — ' + l.floor + ' ₽';
  if (ratio(o.amount - o.commission, o.amount) < l.minMargin)
    return 'Минимальная маржа — ' + l.minMargin + '%';
  return l.deny;
}
