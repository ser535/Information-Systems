import { test, expect, type Page } from '@playwright/test';
import { seed } from '../demo/data.ts';
import { workflow } from '../demo/workflow.ts';
import { encode, decode, pack, unpack } from '../src/app/core/bindings.ts';
import { active, evaluate, validate, type Program, type Entry } from '../src/app/core/program.ts';
const b = (p: Page, name: string) => p.getByRole('button', { name, exact: true });
async function rules(p: Page) {
  p.on('pageerror', (err) => {
    throw err;
  });
  await p.goto('/admin');
  await p.getByLabel('Логин').fill('admin');
  await p.getByLabel('Пароль').fill('admin123');
  await b(p, 'Войти').click();
  await b(p, 'Правила').click();
}
test('Сборка, вложение, иначе, проверка, черновик, публикация и отключение', async ({ page: p }) => {
  await rules(p);
  await b(p, 'Создать правило').click();
  await p.getByLabel('Название правила').fill('Лимит на крупные предложения');
  await p.locator('.tile.offers').dragTo(p.locator('.slot').first());
  await expect(p.locator('.piece.offers')).toHaveCount(1);
  await p.locator('.tile.if').click();
  await p.getByLabel('Порог').fill('35000');
  await p.locator('.tile.set').click();
  await p.getByLabel('Значение действия').fill('9');
  await b(p, '+ Иначе').click();
  await p.locator('.tile.set').click();
  await expect(p.getByLabel('Значение действия')).toHaveCount(2);
  await p.getByLabel('Значение действия').nth(1).fill('20');
  await p
    .getByLabel('Дело для проверки')
    .selectOption({ label: '№ 7 · Взыскание задолженности · есть действия' });
  await expect(p.locator('.preview')).toContainText('Лимит комиссии агента — 9%');
  await p.screenshot({ path: 'test-results/rules.png', fullPage: true });
  await b(p, 'Сохранить черновик').click();
  await expect(p.locator('.entry')).toContainText('Черновик');
  await p.reload();
  await b(p, 'Правила').click();
  const entry = p.locator('.entry').filter({ hasText: 'Лимит на крупные' });
  await entry.getByText('Открыть').click();
  await b(p, 'Опубликовать').click();
  await b(p, 'Подтвердить').click();
  await expect(entry).toContainText('Включено');
  const workspace = async () => await (await p.request.get('/api/workspace')).json();
  const item = (await workspace()).cases.find((m: any) => m.id === 7);
  expect(item.offers.map((o: any) => o.limit)).toEqual([20, 9]);
  expect(item.offers[1].eligible).toBe(false);
  await entry.getByText('Отключить').click();
  await b(p, 'Подтвердить').click();
  await expect(entry).toContainText('Выключено');
  expect((await workspace()).cases.find((m: any) => m.id === 7).offers[1].limit).toBe(30);
});
test('Справочники, валидация, сравнение полей и отмена', async ({ page: p }) => {
  await rules(p);
  await b(p, 'Крупные сделки').click();
  await expect(p.getByLabel('Параметр действия').locator('option:checked')).toHaveText([
    'Лимит комиссии агента',
    'Срок приоритета агента',
  ]);
  await p.getByLabel('Поле условия').selectOption('agent');
  await expect(b(p, 'Опубликовать')).toBeDisabled();
  await p.getByLabel('Участник').selectOption({ index: 1 });
  await b(p, '+ Условие').click();
  await p.getByLabel('Логика условий').selectOption('any');
  await p.getByLabel('Поле условия').last().selectOption('percent');
  await b(p, 'Сравнить с полем').last().click();
  await p.getByLabel('Второе поле').selectOption('rate');
  await expect(p.locator('pre')).toContainText('agents.commission_default');
  await p.getByLabel('Значение действия').first().fill('101');
  await expect(b(p, 'Опубликовать')).toBeDisabled();
  await b(p, 'Отменить').click();
  await expect(b(p, 'Опубликовать')).toBeEnabled();
  await p.setViewportSize({ width: 390, height: 844 });
  expect(await p.evaluate(() => document.body.scrollWidth)).toBeLessThanOrEqual(390);
});
const program: Program = {
  id: 1,
  name: 'Архив',
  priority: 10,
  blocks: [
    {
      kind: 'if',
      mode: 'all',
      tests: [{ field: 'opponent', op: 'eq', value: 6 }],
      body: [{ kind: 'set', key: 'years', value: 10 }],
      otherwise: [],
    },
  ],
};
test('JSONB, защита от изменения служебных полей, прав и конфликт версий', () => {
  const db = seed(),
    admin = db.users[0];
  const payload = { operation: 'publish', id: 0, version: 0, rule: encode(program) };
  expect(payload.rule.definition.blocks[0]).toMatchObject({
    tests: [{ field: 'cases.opponent_id', value: 6 }],
  });
  expect(decode(payload.rule, 1)).toEqual(program);
  expect(() => workflow(db, db.users[1], 'admin/programs', payload)).toThrow();
  for (const key of [
    'cases.updated_at',
    'users.password_hash',
    'leads.contract_signed_at',
    'priority.days; DROP',
    '__proto__',
  ]) {
    const data = structuredClone(payload);
    data.rule.definition.blocks = [{ kind: 'set', key, value: 5 }];
    expect(() => workflow(structuredClone(db), admin, 'admin/programs', data)).toThrow();
  }
  workflow(db, admin, 'admin/programs', payload);
  expect(() => workflow(db, admin, 'admin/programs', { ...payload, id: 1 })).toThrow();
  expect(workflow(db, db.users[1], 'workspace', {}).programs).toEqual([]);
});
test('Действия по проверкам и условиям, приоритет правил и сохранность подписанных договоров', () => {
  const db = seed(),
    m = db.cases[3],
    policy = { days: 90, max: 30, years: 5 };
  const p2: Program = {
    ...program,
    id: 2,
    priority: 12,
    blocks: [
      {
        kind: 'checks',
        body: [
          {
            kind: 'if',
            mode: 'any',
            tests: [{ field: 'verdict', op: 'eq', value: 'blocked' }],
            body: [{ kind: 'set', key: 'years', value: 15 }],
            otherwise: [],
          },
        ],
      },
    ],
  };
  const entries = [p2, program].map((p) => ({ id: p.id, enabled: true, published: p }) as Entry);
  expect(evaluate(m, db.people, policy, active(entries)).base.years).toBe(15);
  const signed = db.cases[1].offers[0];
  const before = JSON.stringify(signed);
  const action = { ...program, blocks: [{ kind: 'set' as const, key: 'days', value: 7 }] };
  workflow(db, db.users[0], 'admin/programs', {
    operation: 'publish',
    id: 0,
    version: 0,
    rule: encode(action),
  });
  expect(JSON.stringify(signed)).toBe(before);
  expect(db.cases[2].offers[0].status).toBe('expired');
  expect(db.cases[2].priority).toBe(2);
  expect(
    validate(
      { ...program, blocks: [{ kind: 'offers', body: [{ kind: 'checks', body: [] }] }] },
      db.people,
    ),
  ).toBeTruthy();
});
test('Параметр из поля, сохранение JSONB и запрет подписания', () => {
  const db = seed(),
    admin = db.users[0];
  const p: Program = {
    ...program,
    blocks: [{ kind: 'offers', body: [{ kind: 'set', key: 'max', from: 'rate', value: 2 }] }],
  };
  const w = workflow(db, admin, 'admin/programs', {
    operation: 'publish',
    id: 0,
    version: 0,
    rule: encode(p),
  });
  expect(w.cases[6].offers.map((o) => o.limit)).toEqual([12, 17]);
  const persisted = JSON.parse(JSON.stringify(pack(w.programs)));
  expect(persisted[0].published.definition.blocks[0].body[0].from).toBe('agents.commission_default');
  expect(unpack(persisted)[0].published?.blocks).toEqual(p.blocks);
  const deny: Program = {
    ...program,
    blocks: [{ kind: 'set', key: 'deny', value: 'Уточнить условия' }],
  };
  workflow(db, admin, 'admin/programs', { operation: 'publish', id: 0, version: 0, rule: encode(deny) });
  expect(() => workflow(db, admin, 'cases/sign', { caseId: 7, id: 1 })).toThrow();
  expect(db.cases[6].offers[0].signed).toBeUndefined();
});
test('Произвольные условия, вложенные циклы, лимит 100% и прямой конфликт', () => {
  const db = seed(),
    admin = db.users[0];
  const p: Program = {
    ...program,
    blocks: [
      {
        kind: 'offers',
        body: [
          {
            kind: 'checks',
            body: [
              {
                kind: 'if',
                mode: 'all',
                tests: [
                  { field: 'percent', op: 'gt', value: 150 },
                  { field: 'reason', op: 'has', value: 'история' },
                ],
                body: [{ kind: 'set', key: 'max', value: 80 }],
                otherwise: [{ kind: 'set', key: 'max', from: 'rate', value: 99 }],
              },
            ],
          },
        ],
      },
    ],
  };
  expect(validate(p, db.people)).toBe('');
  const w = workflow(db, admin, 'admin/programs', {
    operation: 'publish',
    id: 0,
    version: 0,
    rule: encode(p),
  });
  expect(w.cases[6].offers[0].limit).toBe(100);
  expect(w.cases[3].checks[0].result).toBe('blocked');
  for (const [key, value] of [
    ['max', 101],
    ['max', -1],
    ['days', 0],
    ['years', -1],
    ['minMargin', 110],
  ] as const) {
    const invalid: Program = { ...p, blocks: [{ kind: 'set', key, value }] };
    expect(() =>
      workflow(structuredClone(db), admin, 'admin/programs', {
        operation: 'publish',
        id: 0,
        version: 0,
        rule: encode(invalid),
      }),
    ).toThrow();
  }
  expect(() => workflow(db, admin, 'admin/rules', { name: 'X', type: 'max', value: 101 })).toThrow();
});
test('Запреты на операции защищают API и не меняют данные подписанного договора', () => {
  const db = seed(),
    admin = db.users[0];
  const blocks: Program['blocks'] = ['lockCancel', 'lockParties', 'lockPrice', 'lockNew'].map((key) => ({
    kind: 'set',
    key,
    value: 'Только по согласованию',
  }));
  workflow(db, admin, 'admin/programs', {
    operation: 'publish',
    id: 0,
    version: 0,
    rule: encode({ ...program, blocks }),
  });
  const m = db.cases[6];
  expect(m.lockNew).toBe('Только по согласованию');
  expect(m.offers[1].lockPrice).toBeTruthy();
  expect(db.cases[1].offers[0].lockPrice).toBeUndefined();
  expect(() => workflow(structuredClone(db), admin, 'cases/cancel', { caseId: 7 })).toThrow();
  expect(() =>
    workflow(structuredClone(db), admin, 'cases', {
      id: 7,
      client: 8,
      opponent: 10,
      description: 'X',
      confirmNew: true,
    }),
  ).toThrow();
  for (const id of [0, 1])
    expect(() =>
      workflow(structuredClone(db), admin, 'cases/offer', {
        caseId: 7,
        id,
        agent: 3,
        amount: 20000,
        commission: 1000,
      }),
    ).toThrow();
});
test('Переход по ссылке, публикация и последствия для менеджера', async ({
  page: p,
  browser,
  baseURL,
}) => {
  await rules(p);
  await p.goto('/admin?tab=rules');
  await b(p, 'Создать правило').click();
  await p.getByLabel('Название правила').fill('Отмена только с разрешения');
  await p.locator('.tile.set').click();
  await p.getByLabel('Параметр действия').selectOption('lockCancel');
  await b(p, 'Опубликовать').click();
  await b(p, 'Подтвердить').click();
  await expect(p.locator('.entry').filter({ hasText: 'Отмена только с разрешения' })).toContainText(
    'Включено',
  );
  const manager = await browser.newPage({ baseURL });
  await manager.goto('/cases/7');
  await manager.getByLabel('Логин').fill('manager1');
  await manager.getByLabel('Пароль').fill('manager123');
  await b(manager, 'Войти').click();
  await expect(manager.getByText(/Отмена недоступна/)).toBeVisible();
  await expect(b(manager, 'Отменить дело')).toHaveCount(0);
  expect((await manager.request.post('/api/cases/cancel', { data: { caseId: 7 } })).status()).toBe(400);
  expect((await manager.request.post('/api/admin/programs', { data: {} })).status()).toBe(403);
  await manager.close();
});

test('Замена в цикле сохраняет соседей, пунктир добавляет, отмена восстанавливает действие', async ({
  page: p,
}) => {
  await rules(p);
  await b(p, 'Создать правило').click();
  await p.locator('.tile.if').click();
  await p.locator('.tile.checks').click();
  await p.locator('.tile.set').click();
  const checks = p.locator('.piece.if > .piece.checks');
  const note = p.getByLabel('Текст действия');
  await note.fill('Согласовать отмену');
  await p.locator('.tile.offers').hover();
  await p.mouse.down();
  await checks.locator('.piece.set').hover();
  await checks.locator('.piece.set').hover();
  await expect(p.locator('[data-drop]')).toHaveAttribute('data-drop', 'Заменить действие');
  await p.mouse.up();
  await expect(checks.locator('> .piece.offers')).toHaveCount(1);
  await expect(p.locator('.piece.set')).toHaveCount(0);
  await expect(p.locator('[data-drop]')).toHaveCount(0);
  await b(p, 'Отменить').click();
  await expect(note).toHaveValue('Согласовать отмену');
  await b(p, 'Повторить').click();
  await expect(checks.locator('> .piece.offers')).toHaveCount(1);
  await p.locator('.tile.set').dragTo(checks.locator('> .slot'));
  await expect(checks.locator('> .piece')).toHaveCount(2);
  await expect(checks.locator('> .piece.set')).toHaveCount(1);
  await checks.locator('.piece.offers strong').dragTo(checks.locator('.piece.set'));
  await expect(checks.locator('> .piece')).toHaveCount(1);
  await expect(checks.locator('> .piece.offers')).toHaveCount(1);
  await b(p, 'Отменить').click();
  await expect(checks.locator('> .piece')).toHaveCount(2);
  await checks.locator('> .bar strong').dragTo(checks.locator('.piece.set'));
  await expect(checks.locator('> .piece')).toHaveCount(2);
  await expect(p.locator('[data-drop]')).toHaveCount(0);
});

test('Shift вкладывает настроенное действие в цикл, у стрелок есть отступ', async ({ page: p }) => {
  await rules(p);
  await b(p, 'Создать правило').click();
  await p.locator('.tile.set').click();
  await p.getByLabel('Значение действия').fill('17');
  await p.keyboard.down('Shift');
  await p.locator('.tile.offers').dragTo(p.locator('.piece.set'));
  await p.keyboard.up('Shift');
  await expect(p.locator('.piece.offers > .piece.set').getByLabel('Значение действия')).toHaveValue(
    '17',
  );
  await p.locator('.tile.if').click();
  const selects = p.locator('.piece select');
  await expect(p.getByLabel('Поле условия')).toBeVisible();
  for (const select of await selects.all()) {
    await expect(select).toHaveCSS('appearance', 'none');
    await expect(select).toHaveCSS('padding-right', '32px');
    await expect(select).toHaveCSS('background-position-x', /11px/);
  }
});

test('Сравнение типов сторон и возврат к значению после загрузки черновика', async ({ page: p }) => {
  await rules(p);
  await b(p, 'Расширенная проверка').click();
  await p.getByLabel('Название правила').fill('Сравнение типов сторон');
  const value = p.getByLabel('Значение условия');
  await expect(value.locator('option')).toHaveText(['Физическое лицо', 'Юридическое лицо']);
  await expect(value).toHaveValue('company');
  await b(p, 'Сравнить с полем').click();
  await expect(p.getByLabel('Второе поле')).toHaveValue('clientKind');
  await expect(p.locator('pre')).toContainText('client.person_kind');
  await b(p, 'Задать значение').click();
  await expect(value).toHaveValue('company');
  await b(p, 'Сравнить с полем').click();
  await b(p, 'Сохранить черновик').click();
  const entry = p.locator('.entry').filter({ hasText: 'Сравнение типов сторон' });
  await expect(entry).toContainText('Черновик');
  await p.reload();
  await b(p, 'Правила').click();
  await entry.getByText('Открыть').click();
  await expect(p.getByLabel('Второе поле')).toHaveValue('clientKind');
  await b(p, 'Задать значение').click();
  await expect(value).toHaveValue('person');
  await expect(b(p, 'Опубликовать')).toBeEnabled();
});

test('Незавершённое правило сохраняется локально и восстанавливается', async ({ page: p }) => {
  await rules(p);
  await b(p, 'Создать правило').click();
  await p.getByLabel('Название правила').fill('Рабочая версия');
  await p.reload();
  await b(p, 'Правила').click();
  await b(p, 'Продолжить').click();
  await expect(p.getByLabel('Название правила')).toHaveValue('Рабочая версия');
  await expect(b(p, 'Опубликовать')).toBeDisabled();
  await b(p, 'Сохранить черновик').click();
  await expect(b(p, 'Продолжить')).toBeVisible();
});
