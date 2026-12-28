import { test, expect, type Page } from '@playwright/test';
const btn = (p: Page, name: string) => p.getByRole('button', { name, exact: true });
async function login(p: Page, user: string) {
  p.on('pageerror', (e) => {
    throw e;
  });
  p.on('response', (r) => {
    if (r.status() >= 400) console.log(r.status(), r.url());
  });
  await p.goto('/');
  await p.getByLabel('Логин').fill(user);
  await p.getByLabel('Пароль').fill(user === 'admin' ? 'admin123' : 'manager123');
  await btn(p, 'Войти').click();
  await expect(p.getByTitle('Подключено')).toBeVisible();
}
async function post(p: Page, path: string, data: any, status = 200) {
  const token = (await p.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')!.value;
  const r = await p.request.post('/api/' + path, { data, headers: { 'X-XSRF-TOKEN': token } });
  expect(r.status(), path + ': ' + (r.status() === status ? '' : (await r.text()).slice(0, 200))).toBe(
    status,
  );
  return r.status() === 403 ? {} : r.json();
}
test('Два юриста, WebSocket, сохранение черновика и возврат дела', async ({
  page: a,
  browser,
  baseURL,
}) => {
  const b = await browser.newPage({ baseURL });
  await login(a, 'manager1');
  await login(b, 'manager2');
  const name = 'Правка ' + Date.now();
  const w = await post(a, 'cases', { client: 2, opponent: 1, description: name, confirmNew: true });
  const key = w.createdCaseId,
    m = w.cases.find((x: any) => x.id === key);
  for (const p of [a, b]) {
    await p.goto('/cases/' + key);
    await expect(p.getByTitle('Подключено')).toBeVisible();
    await btn(p, 'Изменить дело').click();
    await expect(p.getByLabel('Описание дела')).toBeVisible();
    if (await p.getByLabel('Подтверждаю изменение').count())
      await p.getByLabel('Подтверждаю изменение').check();
  }
  let loads = 0;
  a.on('request', (req) => {
    if (req.url().endsWith('/api/workspace')) loads++;
  });
  await a.getByLabel('Описание дела').fill('Мой черновик');
  await b.getByLabel('Описание дела').fill('Правка коллеги');
  await btn(b, 'Сохранить').click();
  await expect(a.getByText('Описание — Правка коллеги')).toBeVisible();
  expect(loads).toBe(0);
  await expect(btn(a, 'Сохранить')).toBeDisabled();
  await expect(a.getByLabel('Описание дела')).toHaveValue('Мой черновик');
  await post(a, 'cases', { ...m, description: 'Старая версия', confirmNew: true }, 409);
  await btn(a, 'Оставить мои правки').click();
  if (await a.getByLabel('Подтверждаю изменение').count())
    await a.getByLabel('Подтверждаю изменение').check();
  await btn(a, 'Сохранить').click();
  await expect(b.locator('h2').filter({ hasText: 'Мой черновик' })).toBeVisible();
  await btn(a, 'Отменить дело').click();
  await btn(a, 'Подтвердить').click();
  await btn(b, 'Вернуть в работу').click();
  await btn(b, 'Подтвердить').click();
  await expect(btn(a, 'Изменить дело')).toBeVisible();
  await post(b, 'admin/expire', {}, 403);
  await b.close();
});
test('ИНН, предпросмотр, JSONB, неподписанные предложения и защита версий', async ({ page: p }) => {
  await login(p, 'admin');
  const inn = String(Date.now()).slice(-12);
  const person = { name: 'Физлицо ' + inn, kind: 'person', inn, roles: ['opponent'] };
  await post(p, 'persons', { person: { ...person, inn: inn.slice(2) }, confirmNew: true }, 400);
  await post(p, 'persons', { person: { ...person, kind: 'company' }, confirmNew: true }, 400);
  const saved = await post(p, 'persons', { person, confirmNew: true });
  await post(p, 'persons', { person, confirmNew: true }, 409);
  const w = await post(p, 'cases', {
    client: 2,
    opponent: saved.savedPersonId,
    description: inn,
    confirmNew: true,
  });
  const key = w.createdCaseId;
  const matter = (w: any) => w.cases.find((m: any) => m.id === key);
  let m = matter(w);
  for (const amount of [20000, 40000])
    m = matter(
      await post(p, 'cases/offer', {
        caseId: key,
        version: m.version,
        agent: 5,
        amount,
        commission: 1000,
      }),
    );
  const set = (value: number) => ({ kind: 'set', key: 'commission.max_percent', value });
  const rule = {
    name: 'Лимит ' + inn,
    ruleType: 'case_policy',
    definition: {
      schema: 1,
      root: 'cases',
      priority: 10,
      blocks: [
        {
          kind: 'if',
          mode: 'all',
          tests: [{ field: 'opponent.inn', op: 'eq', value: inn }],
          otherwise: [],
          body: [
            {
              kind: 'leads.case_id',
              body: [
                {
                  kind: 'if',
                  mode: 'all',
                  tests: [{ field: 'leads.amount', op: 'ge', value: 30000 }],
                  body: [set(9)],
                  otherwise: [set(20)],
                },
              ],
            },
          ],
        },
      ],
    },
  };
  const data = { id: 0, version: 0, rule, operation: 'save' };
  const draft = await post(p, 'admin/programs', data);
  const id = draft.savedProgramId;
  expect(draft.cases).toBeUndefined();
  expect(
    matter(await (await p.request.get('/api/workspace')).json()).offers.map((o: any) => o.limit),
  ).toEqual([30, 30]);
  const preview = await post(p, 'admin/preview', { rule, caseId: key });
  expect(preview.matches).toBe(1);
  const publish = { ...data, id, version: 1, operation: 'publish' };
  const live = await post(p, 'admin/programs', publish);
  expect(matter(live).offers.map((o: any) => o.limit)).toEqual([20, 9]);
  await post(p, 'admin/programs', publish, 409);
  await post(
    p,
    'admin/programs',
    { ...data, rule: { ...rule, definition: { ...rule.definition, blocks: [set(101)] } } },
    400,
  );
  await post(
    p,
    'admin/programs',
    {
      ...data,
      rule: {
        ...rule,
        definition: { ...rule.definition, blocks: [{ ...set(10), key: 'cases.updated_at' }] },
      },
    },
    400,
  );
  await p.goto('/admin?tab=rules');
  await expect(p.getByText('Лимит ' + inn, { exact: true })).toBeVisible();
  await post(p, 'admin/programs', { operation: 'toggle', id, version: 2 });
  await post(p, 'admin/programs', { operation: 'delete', id, version: 3 });
});
test('Ввод ИНН физлица, повторное подключение и сохранение в БД', async ({ page: p }) => {
  await login(p, 'manager1');
  await p.getByRole('navigation').getByRole('link', { name: 'Участники' }).click();
  const inn = String(Date.now()).slice(-12);
  await btn(p, 'Добавить участника').click();
  const dlg = p.getByRole('dialog');
  await dlg.getByLabel('ФИО').fill('Участник ' + crypto.randomUUID());
  await dlg.getByLabel('Клиент').check();
  await dlg.getByLabel('ИНН').fill(inn.slice(2));
  await expect(btn(p, 'Сохранить')).toBeDisabled();
  await dlg.getByLabel('ИНН').fill(inn);
  await btn(p, 'Сохранить').click();
  if (await dlg.getByText('Возможные совпадения').isVisible()) {
    await dlg.getByLabel(/несмотря/).check();
    await btn(p, 'Сохранить').click();
  }
  await expect(dlg).toHaveCount(0);
  await p.reload();
  await expect(p.getByTitle('Подключено')).toBeVisible();
  await p.getByRole('searchbox').fill(inn);
  await expect(p.locator('tbody')).toContainText('ИНН ' + inn);
});

test('Поток изменений, пропуск события и повторное подключение', async ({
  page: p,
  browser,
  baseURL,
}) => {
  const admin = await browser.newPage({ baseURL });
  await login(admin, 'admin');
  const frames: any[] = [];
  p.on('websocket', (s) =>
    s.on('framereceived', ({ payload }) => frames.push(JSON.parse(payload.toString()))),
  );
  await login(p, 'manager1');
  expect(frames[0].ready).toBe(true);
  const cursor = frames[0].cursor;
  const username = 'user' + Date.now();
  await post(admin, 'admin/users', {
    name: 'Сотрудник',
    login: username,
    password: crypto.randomUUID(),
  });
  const result = await post(admin, 'cases', {
    client: 2,
    opponent: 1,
    description: username,
    confirmNew: true,
  });
  expect(result.people).toBeUndefined();
  const item = result.cases[0];
  await post(admin, 'cases', { ...item, description: 'Правка ' + username, confirmNew: true });
  await expect.poll(() => frames.at(-1)?.casePatch?.description).toBe('Правка ' + username);
  expect(frames.length).toBe(3);
  expect(frames[2].casePatch.base).toBe(item.version);
  expect(frames[2].casePatch.offers).toBeUndefined();
  expect(frames[2].cases).toBeUndefined();
  for (const f of frames)
    for (const key of ['users', 'programs', 'me', 'llm', 'people']) expect(f[key]).toBeUndefined();
  const updated = { caseId: item.id, version: frames[2].casePatch.version };
  const first = await post(admin, 'cases/offer', {
    ...updated,
    agent: 5,
    amount: 1500,
    commission: 150,
  });
  await post(admin, 'cases/offer', {
    ...updated,
    version: first.cases[0].version,
    agent: 6,
    amount: 2500,
    commission: 150,
  });
  await expect.poll(() => frames.length).toBe(5);
  expect(frames[4].casePatch.offers.length).toBe(1);
  expect(frames[4].casePatch.offers[0].agent).toBe(6);
  await post(admin, 'cases/check', { ...updated, version: frames[4].casePatch.version });
  await expect.poll(() => frames.length).toBe(6);
  expect(frames[5].casePatch.checks.length).toBe(1);
  const resume = (key: string) =>
    p.evaluate(
      (key) =>
        new Promise<any>((resolve, reject) => {
          const s = new WebSocket('/api/events?cursor=' + encodeURIComponent(key));
          s.onmessage = (e) => {
            s.close();
            resolve(JSON.parse(e.data));
          };
          s.onerror = () => reject(Error('WebSocket'));
        }),
      key,
    );
  const restored = await resume(cursor);
  expect(restored.cases.find((m: any) => m.id === item.id).description).toBe('Правка ' + username);
  expect(restored.users).toEqual([]);
  expect(await resume(restored.cursor)).toEqual({ ready: true, cursor: restored.cursor });
  await admin.close();
});

test('Публикация из конструктора без выбранного дела и отключение', async ({ page: p }) => {
  await login(p, 'admin');
  await p.goto('/admin?tab=rules');
  const name = 'Проверка редактора ' + Date.now();
  await btn(p, 'Создать правило').click();
  await p.getByLabel('Название правила').fill(name);
  await p.locator('.tile.set').click();
  await p.getByLabel('Значение действия').fill('30');
  await btn(p, 'Сохранить черновик').click();
  const entry = p.locator('.entry').filter({ hasText: name });
  await entry.getByText('Открыть').click();
  await btn(p, 'Опубликовать').click();
  await btn(p, 'Подтвердить').click();
  await expect(entry).toContainText('Включено');
  await entry.getByText('Отключить').click();
  await btn(p, 'Подтвердить').click();
  await expect(entry).toContainText('Выключено');
  const item = (await (await p.request.get('/api/workspace')).json()).programs.find(
    (x: any) => x.published?.name === name,
  );
  await post(p, 'admin/programs', { operation: 'delete', id: item.id, version: item.version });
  await expect(entry).toHaveCount(0);
});

test('Исходные проверки сохраняются, в карточке виден только результат', async ({ page: p }) => {
  await login(p, 'manager1');
  const w = await (await p.request.get('/api/workspace')).json();
  const original = 'No conflicts found at the time of check (test data)';
  const rows = w.cases.filter((m: any) => m.checks.some((c: any) => c.reason === original));
  expect(rows.length).toBeGreaterThan(0);
  for (const row of rows) {
    await p.goto('/cases/' + row.id);
    await expect(p.getByText('На момент проверки конфликтов не обнаружено.').first()).toBeAttached();
    await expect(p.locator('body')).not.toContainText(
      /деморежим|демонстрационные аккаунты|заглушка|test data|тестовый ключ/i,
    );
  }
  const fresh = await (await p.request.get('/api/workspace')).json();
  expect(fresh.cases.filter((m: any) => m.checks.some((c: any) => c.reason === original)).length).toBe(
    rows.length,
  );
});
