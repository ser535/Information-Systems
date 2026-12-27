import { decode } from '../src/app/core/bindings.ts';
import {
  active,
  evaluate,
  restriction,
  validate,
  type Entry,
  type Program,
} from '../src/app/core/program.ts';
import { type Database, day, password } from './data.ts';
import {
  type Person,
  type Matter,
  type User,
  type Workspace,
  type Rule,
  roles,
  types,
  open,
} from '../src/app/core/model.ts';
export function fail(message: string, status = 400, details?: unknown): never {
  throw { status, message, details };
}
function requireValue(ok: unknown, msg: string) {
  if (!ok) fail(msg);
}
function accountLogin(input: string, users: User[], except?: number) {
  const login = input.trim().toLowerCase();
  requireValue(
    /^[а-яёa-z0-9._-]{1,48}$/.test(login),
    'Логин должен содержать от 1 до 48 букв, цифр или знаков . _ -',
  );
  if (users.some((u) => u.id !== except && u.login === login)) fail('Этот логин уже занят', 409);
  return login;
}
function validatePassword(value: string) {
  requireValue(
    typeof value === 'string' && value.length >= 8 && value.trim() && Buffer.byteLength(value) <= 72,
    'Пароль должен содержать от 8 символов и занимать до 72 байт',
  );
}
function find<T extends { id: number }>(arr: T[], id: number) {
  return arr.find((x) => x.id === id) ?? fail('Запись не найдена', 404);
}
const round = (v: number) => Math.round(v * 100) / 100;
const money = (n: number) => Number.isFinite(n) && n >= 0 && n <= 999999999999.99 && round(n) === n;
function similarity(a: string, b: string) {
  const grams = (x: string) => {
    const s = '  ' + x.toLowerCase().trim() + ' ';
    return new Set(Array.from({ length: s.length - 2 }, (_, i) => s.slice(i, i + 3)));
  };
  const x = grams(a),
    y = grams(b);
  return Math.round((200 * [...x].filter((k) => y.has(k)).length) / (x.size + y.size));
}
export function workflow(db: Database, actor: User, path: string, b: Record<string, any>): Workspace {
  const now = Date.now(),
    { people, cases, users, rules } = db;
  const defaults = { days: 90, years: 5, max: 30 };
  function policy() {
    const p = { ...defaults };
    for (const r of rules) if (r.active) p[r.type] = r.value;
    return p;
  }
  const settings = policy();
  const entries = (db.programs ??= []);
  let programs = active(entries);
  let savedProgramId: number | undefined;
  const compute = (m: Matter) => evaluate(m, people, settings, programs);
  function direct(m: Matter) {
    const years = compute(m).base.years;
    const cutoff = new Date(now);
    cutoff.setUTCFullYear(cutoff.getUTCFullYear() - years);
    return cases.find(
      (c) =>
        c.id !== m.id &&
        c.client === m.opponent &&
        (c.status === 'active' || (years > 0 && c.status === 'closed' && c.closed! >= +cutoff)),
    );
  }
  const deadline = (start: number, days: number) =>
    Math.max(-8640000000000000, Math.min(8640000000000000, start + days * day));
  function sync(m: Matter, refresh = true) {
    const calculated = compute(m);
    m.ruleNote = open(m) ? calculated.base.note : undefined;
    for (const k of ['lockParties', 'lockCancel', 'lockNew'] as const)
      m[k] = open(m) ? calculated.base[k] : undefined;
    let transfer = false;
    for (const l of m.offers) {
      const limits = calculated.offers.get(l.id)!;
      const editable = open(m) && !l.signed && ['waiting', 'active', 'checking'].includes(l.status);
      l.restriction = editable ? restriction(limits, l) : undefined;
      l.lockPrice = editable ? limits.lockPrice : undefined;
      l.limit = editable ? limits.max : undefined;
      l.note = editable && limits.note !== m.ruleNote ? limits.note : undefined;
      if (l.activated && l.status === 'active' && !l.signed)
        l.expires = deadline(l.activated, limits.days);
      if (l.status === 'active' && !l.signed && l.expires! <= now) {
        l.status = 'expired';
        transfer = true;
        m.updated = now;
      }
      l.profit = round(l.amount - l.commission);
      l.margin = l.amount ? round((l.profit / l.amount) * 100) : 0;
      l.eligible = !l.signed && ['waiting', 'active'].includes(l.status) && !l.restriction;
    }
    const possible = m.offers.filter((l) => l.eligible);

    let holder = m.offers.find((l) => l.status === 'active' && !l.signed);
    if (!holder && m.status === 'waiting') {
      holder = transfer ? [...possible].sort((a, b) => b.profit - a.profit)[0] : possible[0];
      if (holder) {
        holder.activated = now;
        holder.expires = deadline(now, calculated.offers.get(holder.id)!.days);
        holder.status = 'active';
      }
    }
    // Conditions can reference the lead status. Re-evaluate the final snapshot once.
    if (refresh && programs.length && (transfer || m.priority !== holder?.id)) {
      sync(m, false);
      return;
    }
    m.priority = holder?.id;
    m.best = possible.filter((o) => o.eligible).sort((a, b) => b.profit - a.profit)[0]?.id;
  }
  function check(m: Matter, manual = false) {
    const conflict = direct(m),
      unknown =
        find(people, m.opponent).kind === 'company' &&
        people.some(
          (p) =>
            p.kind === 'company' &&
            (p.id === m.client ||
              cases.some((c) => c.client === p.id && ['active', 'closed'].includes(c.status))),
        );
    if (manual)
      requireValue(
        m.checks[0]?.result === 'warning' && b.reason?.trim() && typeof b.conflict === 'boolean',
        'Требуется обоснование ручной проверки',
      );
    const result = conflict
      ? 'blocked'
      : manual
        ? b.conflict
          ? 'blocked'
          : 'ok'
        : unknown
          ? 'warning'
          : 'ok';
    const reason = conflict
      ? 'Оппонент является клиентом по делу № ' + conflict.id + '.'
      : manual
        ? 'Ручная проверка. ' + b.reason.trim()
        : unknown
          ? 'Реестр аффилированности недоступен. Проверьте связи юридических лиц вручную.'
          : 'В действующих делах и выбранном периоде совпадений нет.';
    m.checks.unshift({ at: now, author: actor.name, result, reason });
    m.status = result === 'ok' ? 'waiting' : 'checking';
    for (const l of m.offers)
      if (!l.signed && ['waiting', 'checking', 'active'].includes(l.status)) {
        if (result !== 'ok') {
          l.status = 'checking';
          delete l.activated;
          delete l.expires;
        } else if (l.status === 'checking') l.status = 'waiting';
      }
  }
  cases.forEach((m) => sync(m));
  let signed: boolean | undefined;
  if (path.startsWith('admin/') && !actor.admin) fail('Недостаточно прав', 403);
  if (db.license.until <= now) db.license.valid = false;
  if (!db.license.valid && !['workspace', 'admin/license', 'admin/sync'].includes(path))
    fail('Требуется лицензия', 423);
  if (path === 'persons') {
    const p = b.person as Person;
    requireValue(
      !p.inn || (p.kind === 'company' ? /^[0-9]{10}$/ : /^[0-9]{12}$/).test(p.inn),
      'Проверьте длину ИНН',
    );
    requireValue(
      p.name.trim() && p.roles.length && p.roles.every((r) => Object.hasOwn(roles, r)),
      'Укажите имя и хотя бы одну роль',
    );
    if (p.roles.includes('agent'))
      requireValue(money(p.percent!) && p.percent! <= 100, 'Проверьте процент комиссии');
    const duplicates = people
      .filter((x) => x.id !== p.id)
      .flatMap((x) => {
        const reason =
          p.inn && p.inn === x.inn
            ? 'ИНН'
            : p.ogrn && p.ogrn === x.ogrn
              ? 'ОГРН'
              : p.email && p.email.toLowerCase() === x.email.toLowerCase()
                ? 'Электронная почта'
                : p.phone && p.phone.replace(/\D/g, '') === x.phone.replace(/\D/g, '')
                  ? 'Телефон'
                  : '';
        const score = reason ? 100 : p.kind === x.kind ? similarity(p.name, x.name) : 0;
        const birthMatch = p.kind === 'person' && p.birth && p.birth === x.birth;
        const hard = !!((p.inn && p.inn === x.inn) || (p.ogrn && p.ogrn === x.ogrn));
        return score > (birthMatch ? 30 : 60)
          ? [
              {
                id: x.id,
                name: x.name,
                reason:
                  reason || (birthMatch ? 'Дата рождения и похожее ФИО' : 'Похожее имя или название'),
                score,
                hard,
              },
            ]
          : [];
      });
    if (duplicates.some((d) => d.hard))
      fail(
        'ИНН или ОГРН уже зарегистрирован. Выберите существующую запись или исправьте номер.',
        409,
        duplicates,
      );
    if (duplicates.length && !b.confirmNew) fail('Найдены похожие записи', 409, duplicates);
    if (p.id) {
      const old = find(people, p.id);
      requireValue(
        old.kind === p.kind && old.roles.every((r) => p.roles.includes(r)),
        'Нельзя изменить тип или снять назначенные роли',
      );
      Object.assign(old, p);
    } else people.push({ ...p, id: people.length + 1 });
  } else if (path === 'cases') {
    const { client, opponent, description } = b;
    requireValue(
      client !== opponent &&
        find(people, client).roles.includes('client') &&
        find(people, opponent).roles.includes('opponent') &&
        description.trim(),
      'Укажите разные стороны и описание',
    );
    const duplicates = cases.filter(
      (x) =>
        x.id !== b.id &&
        (open(x) || x.status === 'active') &&
        (x.client === client || x.opponent === opponent),
    );
    if (
      duplicates.length &&
      !b.confirmNew &&
      !(b.id && client === find(cases, b.id).client && opponent === find(cases, b.id).opponent)
    )
      fail('Есть незавершённые дела с этими сторонами', 409, duplicates);
    const m: Matter = b.id
      ? find(cases, b.id)
      : {
          id: cases.length + 1,
          client,
          opponent,
          description,
          status: 'new',
          created: now,
          updated: now,
          checks: [],
          offers: [],
        };
    requireValue(open(m), 'Изменение сторон недоступно');
    if (!b.id) cases.push(m);
    const changed = !b.id || client !== m.client || opponent !== m.opponent;
    Object.assign(m, { client, opponent, description: description.trim(), updated: now });
    if (changed && b.id && m.lockParties) fail(m.lockParties);
    if (changed) check(m);
  } else if (path.startsWith('cases/')) {
    const m = find(cases, b.caseId);
    if (path === 'cases/restore') {
      requireValue(
        m.status === 'cancelled' && !m.offers.some((o) => o.signed),
        'Восстановление недоступно',
      );
      m.status = 'new';
      for (const o of m.offers) if (o.status === 'cancelled') o.status = 'checking';
      check(m);
    } else if (path === 'cases/close') {
      requireValue(m.status === 'active', 'Закрыть можно только принятое дело');
      m.status = 'closed';
      m.closed = now;
      for (const l of m.offers) if (l.signed) l.status = 'closed';
    } else {
      requireValue(open(m), 'Дело больше не принимает предложения');
      if (path === 'cases/cancel') {
        if (m.lockCancel) fail(m.lockCancel);
        m.status = 'cancelled';
        for (const l of m.offers) if (l.status !== 'expired') l.status = 'cancelled';
      } else if (path === 'cases/check' || path === 'cases/review') check(m, path.endsWith('review'));
      else if (path === 'cases/offer') {
        if (!b.id && m.lockNew) fail(m.lockNew);
        const { agent, amount, commission } = b;
        requireValue(
          find(people, agent).roles.includes('agent') &&
            money(amount) &&
            amount > 0 &&
            money(commission) &&
            commission <= amount,
          'Проверьте сумму и комиссию',
        );
        if (b.id) {
          const l = find(m.offers, b.id);
          requireValue(
            l.agent === agent && ['waiting', 'active', 'checking'].includes(l.status),
            'Редактирование недоступно',
          );
          if (l.lockPrice) fail(l.lockPrice);
          Object.assign(l, { amount, commission });
        } else
          m.offers.push({
            id: m.offers.length + 1,
            agent,
            amount,
            commission,
            status: m.status === 'waiting' ? 'waiting' : 'checking',
            profit: 0,
            margin: 0,
            eligible: false,
          });
        const offer = b.id ? find(m.offers, b.id) : m.offers.at(-1)!;
        const limits = compute(m).offers.get(offer.id)!;
        if (commission > round((amount * limits.max) / 100))
          fail('Для этого предложения лимит комиссии агента — ' + limits.max + '%');
      } else if (path === 'cases/sign' || path === 'cases/select') {
        const l = find(m.offers, b.id);
        if (m.status !== 'waiting' || m.priority !== l.id || !l.eligible)
          fail('Приоритет или условия изменились. Обновите дело.', 409);
        if (path === 'cases/sign') {
          signed = !direct(m);
          if (!signed) check(m);
          else {
            l.signed = now;
            m.status = 'active';
            for (const other of m.offers) if (other.status === 'waiting') other.status = 'cancelled';
          }
        }
      } else fail('Неизвестная операция', 404);
    }
    m.updated = now;
  } else if (path === 'auth/profile') {
    const user = find(users, actor.id);
    requireValue(
      typeof b.currentPassword === 'string' &&
        password(b.currentPassword, user.hash.split(':')[0]) === user.hash,
      'Неверный текущий пароль',
    );
    const login = accountLogin(b.login, users, user.id);
    if (b.newPassword) {
      validatePassword(b.newPassword);
      user.hash = password(b.newPassword);
    }
    if (b.name != null) {
      requireValue(typeof b.name === 'string' && !!b.name.trim() && b.name.trim().length <= 255, 'Проверьте имя');
      user.name = b.name.trim();
    }
    user.login = login;
  } else if (path === 'admin/users') {
    if (b.id) {
      const u = find(users, b.id);
      requireValue(actor.id !== u.id, 'Нельзя изменить свой доступ');
      u.admin = !!b.admin;
      u.active = !!b.active;
    } else {
      requireValue(b.name.trim(), 'Проверьте данные сотрудника');
      validatePassword(b.password);
      users.push({
        id: users.length + 1,
        name: b.name.trim(),
        login: accountLogin(b.login, users),
        hash: password(b.password),
        admin: !!b.admin,
        active: true,
      });
    }
  } else if (path === 'admin/programs') {
    const { operation, id, version } = b;
    let entry: Entry;
    if (id === 0 && ['save', 'publish'].includes(operation)) {
      entry = {
        id: Math.max(0, ...entries.map((e) => e.id), db.nextProgramId ?? 0) + 1,
        version: 0,
        enabled: false,
        at: now,
        by: actor.name,
      };
      db.nextProgramId = entry.id;
      entries.push(entry);
    } else entry = find(entries, id);
    if (entry.version !== version) fail('Правило изменилось. Откройте свежую версию.', 409);
    if (operation === 'save' || operation === 'publish') {
      let program: Program;
      try {
        program = decode(b.rule, entry.id);
      } catch {
        fail('Неверная схема или недоступное поле правила');
      }
      const error = validate(program, people);
      if (error) fail(error);
      if (operation === 'save') entry.draft = program;
      else {
        entry.published = program;
        entry.enabled = true;
        delete entry.draft;
      }
    } else if (operation === 'toggle' && entry.published) entry.enabled = !entry.enabled;
    else if (operation === 'discard' && entry.draft) {
      delete entry.draft;
      if (!entry.published) entries.splice(entries.indexOf(entry), 1);
    } else if (operation === 'delete' && !entry.enabled) entries.splice(entries.indexOf(entry), 1);
    else fail('Операция недоступна');
    entry.at = now;
    entry.by = actor.name;
    entry.version++;
    savedProgramId = entry.id;
    programs = active(entries);
    if (entry.enabled && operation !== 'save' && cases.some((m) => open(m) && compute(m).overflow))
      fail('Слишком много итераций для одного дела.');
  } else if (path === 'admin/rules') {
    if (b.id) find(rules, b.id).active = false;
    else {
      const t = b.type as Rule['type'];
      requireValue(
        Object.hasOwn(types, t) &&
          b.name.trim() &&
          money(b.value) &&
          (t === 'max'
            ? b.value <= 100
            : Number.isInteger(b.value) &&
              b.value >= (t === 'days' ? 1 : 0) &&
              b.value <= (t === 'days' ? 3650 : 100)),
        'Значение вне допустимого диапазона',
      );
      for (const r of rules) if (r.type === t) r.active = false;
      rules.push({ id: rules.length + 1, type: t, value: b.value, name: b.name.trim(), active: true });
    }
    Object.assign(settings, policy());
  } else if (path === 'admin/llm') {
    requireValue(
      b.provider.trim() &&
        b.model.trim() &&
        /^https?:\/\//.test(b.url) &&
        (b.token.trim() || db.llm.configured),
      'Проверьте параметры подключения',
    );
    db.llm = {
      provider: b.provider.trim(),
      model: b.model.trim(),
      url: b.url,
      active: !!b.active,
      configured: true,
    };
  } else if (path === 'admin/license') {
    if (b.key !== 'LEX-DEMO') fail('Демонстрационный ключ не распознан');
    db.license = { valid: true, until: now + day * 365, sync: now, offlineHours: 72 };
  } else if (path === 'admin/sync') {
    db.license.sync = now;
  } else if (path !== 'workspace' && path !== 'admin/expire') fail('Маршрут не найден', 404);
  cases.forEach((m) => sync(m));
  const safe = ({ id, name, login, active, admin }: User) => ({ id, name, login, active, admin });
  return {
    programs: actor.admin ? entries : [],
    custom: !!programs.length,
    savedProgramId,
    savedPersonId: path === 'persons' ? b.person.id || people.at(-1)?.id : undefined,
    createdCaseId: path === 'cases' && !b.id ? cases.at(-1)?.id : undefined,
    me: safe(actor),
    demo: true,
    people: db.license.valid ? people : [],
    cases: db.license.valid ? cases : [],
    users: actor.admin ? users.map(safe) : [],
    rules: actor.admin ? rules : [],
    llm: actor.admin ? db.llm : undefined,
    policy: settings,
    license: db.license,
    signed,
  };
}
