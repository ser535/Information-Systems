import { test, expect, type Page } from '@playwright/test';
const button = (p: Page, name: string) => p.getByRole('button', { name, exact: true });
async function login(p: Page, admin = false) {
  p.on('pageerror', (err) => {
    throw err;
  });
  await p.goto('/');
  await p.getByLabel('Логин').fill(admin ? 'admin' : 'manager1');
  await p.getByLabel('Пароль').fill(admin ? 'admin123' : 'manager123');
  await button(p, 'Войти').click();
  await expect(p.getByText('Обзор практики')).toBeVisible();
}
test('Обзор, приоритет, подписание и архив', async ({ page: p }) => {
  await login(p);
  await p.screenshot({ path: 'test-results/home.png' });
  await expect(p.locator('.kpis a').last()).toContainText('1');
  await p.getByRole('link', { name: 'Взыскание задолженности', exact: true }).click();
  await p.reload();
  await expect(p.getByText('Лучшая прибыль')).toBeVisible();
  await expect(button(p, 'Подписать')).toHaveCount(1);
  await p.screenshot({ path: 'test-results/detail.png' });
  await button(p, 'Подписать').click();
  await button(p, 'Подтвердить').click();
  await expect(p.getByText('Договор подписан', { exact: true }).last()).toBeVisible();
  await expect(button(p, 'Подписать')).toHaveCount(0);
  await button(p, 'Закрыть дело').click();
  await button(p, 'Подтвердить').click();
  await expect(p.getByText('Закрыто', { exact: true })).toBeVisible();
  p.once('dialog', dialog => dialog.accept());
  await button(p, 'Выйти').click();
  await expect(button(p, 'Войти')).toBeVisible();
});
test('Дубли, роли и комиссия', async ({ page: p }) => {
  await login(p);
  await p.getByText('Участники', { exact: true }).first().click();
  await button(p, 'Добавить участника').click();
  const dlg = p.getByRole('dialog');
  await dlg.getByLabel('ФИО').fill('Петров Иван Олегович');
  await dlg.getByLabel('Клиент').check();
  await button(p, 'Сохранить').click();
  await dlg.getByText(/Открыть карточку/).click();
  await expect(dlg.getByLabel('Комиссия')).toHaveValue('10');
  await dlg.getByLabel('Клиент').check();
  await button(p, 'Сохранить').click();
  await expect(dlg).toHaveCount(0);
  await expect(p.getByRole('row').filter({ hasText: 'Петров Иван' })).toContainText('10 %');
  await button(p, 'Добавить участника').click();
  await dlg.getByLabel('Тип').selectOption({ label: 'Юридическое лицо' });
  await dlg.getByLabel('Наименование').fill('ООО «Парус»');
  await dlg.getByLabel('ИНН').fill('1234');
  await dlg.getByLabel('Агент').check();
  await expect(button(p, 'Сохранить')).toBeDisabled();
  await dlg.getByLabel('ИНН').fill('7811111111');
  await dlg.getByLabel('Комиссия').fill('8');
  await button(p, 'Сохранить').click();
  await expect(p.getByText('ООО «Парус»')).toBeVisible();
});
async function pick(p: Page, role: string, text: string) {
  await p.getByRole('dialog').getByRole('searchbox', { name: role }).fill(text);
  await p.locator('.choices button.option').first().click();
}
test('Дело, совпадения, два агента и редактирование', async ({ page: p }) => {
  await login(p);
  await button(p, 'Новое дело').click();
  await pick(p, 'Клиент', 'Смирнов');
  await pick(p, 'Оппонент', 'Волкова');
  await p.getByLabel('Описание дела').fill('Тестовое обращение');
  await expect(button(p, 'Создать дело')).toBeDisabled();
  await p.getByLabel('Это отдельное дело').check();
  await button(p, 'Создать дело').click();
  for (const [name, sum, rate] of [
    ['Петров', '30000', '3000'],
    ['Юрпосредник', '40000', '6000'],
  ]) {
    await button(p, 'Добавить предложение').click();
    await pick(p, 'Агент', name);
    await p.getByLabel('Сумма договора').fill(sum);
    await expect(p.getByLabel('Комиссия, ₽')).toHaveValue(rate);
    await p.getByLabel('Комиссия, ₽').fill('25000');
    await expect(button(p, 'Сохранить')).toBeDisabled();
    await p.getByLabel('Комиссия, ₽').fill(rate);
    await button(p, 'Сохранить').click();
    await expect(p.getByRole('dialog')).toHaveCount(0);
  }
  await button(p, 'Изменить').last().click();
  await p.getByLabel('Комиссия, ₽').fill('5000');
  await button(p, 'Сохранить').click();
  await expect(p.getByRole('row').filter({ hasText: 'Юрпосредник' })).toContainText(/35\s000/);
  await expect(button(p, 'Подписать')).toHaveCount(1);
});
test('Конфликт и ручное обоснование', async ({ page: p }) => {
  await login(p);
  await p.goto('/cases/4');
  await expect(button(p, 'Ручная проверка')).toHaveCount(0);
  await button(p, 'Повторить проверку').click();
  await expect(p.getByText('Конфликт', { exact: true })).toBeVisible();
  await p.goto('/cases/6');
  await button(p, 'Ручная проверка').click();
  await p.getByLabel('Решение').selectOption('ok');
  await expect(button(p, 'Подтвердить')).toBeDisabled();
  await p.getByLabel('Обоснование').fill('Проверено по выписке');
  await button(p, 'Подтвердить').click();
  await expect(p.getByText('Конфликта нет', { exact: true })).toBeVisible();
  await expect(p.getByText(/Предыдущие проверки/)).toBeVisible();
  await button(p, 'Отменить дело').click();
  await button(p, 'Подтвердить').click();
  await expect(p.getByText('Отменено', { exact: true })).toBeVisible();
});
test('Администрирование, срок, настройки и лицензия', async ({ page: p }) => {
  await login(p, true);
  await p.getByText('Администрирование').click();
  await button(p, 'Новый сотрудник').click();
  await p.getByLabel('ФИО').fill('Новый сотрудник Иван');
  await p.getByLabel('Логин').fill('user_test');
  await p.getByLabel(/Пароль/).fill('example1234');
  await button(p, 'Сохранить').click();
  await expect(p.getByText('user_test')).toBeVisible();
  await button(p, 'Изменить доступ').last().click();
  await p.getByLabel('Доступ разрешён').uncheck();
  await button(p, 'Сохранить').click();
  await expect(p.getByText('Отключён')).toBeVisible();
  await button(p, 'Правила').click();
  await button(p, 'Изменить').first().click();
  await p.getByLabel(/Срок в днях/).fill('30');
  await button(p, 'Применить').click();
  await expect(p.getByText(/30 дн/)).toBeVisible();
  await button(p, 'Отключить').first().click();
  await button(p, 'Подтвердить').click();
  await expect(p.locator('strong').filter({ hasText: /90 дн/ })).toBeVisible();
  await button(p, 'Интеграции').click();
  await p.getByLabel('Провайдер').fill('Test');
  await p.getByLabel('Модель').fill('Test');
  await p.getByLabel('Адрес API').fill('https://example.test');
  await p.getByLabel('Ключ авторизации').fill('dummy');
  await button(p, 'Сохранить').click();
  await expect(p.getByLabel('Ключ авторизации')).toHaveValue('');
  await button(p, 'Лицензия').click();
  await p.getByLabel('Ключ лицензии').fill('wrong');
  await button(p, 'Активировать').click();
  await expect(p.getByRole('alert')).toContainText('не распознан');
  await p.getByLabel('Ключ лицензии').fill('LEX-DEMO');
  await button(p, 'Активировать').click();
  await expect(p.getByText(/Лицензия активирована/)).toBeVisible();
  await p.goto('/cases/3');
  await expect(p.getByText('Срок истёк')).toBeVisible();
  await expect(
    p.getByRole('row').filter({ hasText: 'Юрпосредник' }).getByRole('button', { name: 'Подписать' }),
  ).toBeVisible();
});
test('Вход, права и мобильный экран', async ({ page: p }) => {
  await p.setViewportSize({ width: 390, height: 844 });
  await p.goto('/');
  await p.getByLabel('Логин').fill('manager1');
  await p.getByLabel('Пароль').fill('manager123');
  await p.getByLabel('Пароль').fill('invalid');
  await button(p, 'Войти').click();
  await expect(p.getByRole('alert')).toContainText('Неверный');
  await p.getByLabel('Логин').fill('manager1');
  await p.getByLabel('Пароль').fill('manager123');
  await button(p, 'Войти').click();
  await expect(p.getByText('Обзор практики')).toBeVisible();
  for (const path of ['/', '/persons', '/cases', '/cases/3', '/admin']) {
    await p.goto(path);
    await expect(button(p, 'Выйти')).toBeVisible();
    expect(await p.evaluate(() => document.body.scrollWidth)).toBeLessThanOrEqual(390);
  }
  await expect(p.getByText(/Доступ запрещён/)).toBeVisible();
  expect((await p.request.post('/api/admin/expire', { data: {} })).status()).toBe(403);
});
test('Повторная проверка в момент подписания, signed=false', async ({ page: p }) => {
  await login(p);
  const api = p.request;
  const create = async (client: number, opponent: number) => {
    const res = await api.post('/api/cases', {
      data: { client, opponent, description: 'Проверка пересечения сторон', confirmNew: true },
    });
    const caseId = (await res.json()).createdCaseId;
    expect(
      (
        await api.post('/api/cases/offer', { data: { caseId, agent: 3, amount: 4000, commission: 200 } })
      ).ok(),
    ).toBeTruthy();
    return caseId;
  };
  const person = (await (await api.get('/api/workspace')).json()).people.find(
    (x: { id: number }) => x.id === 8,
  );
  person.roles.push('opponent');
  expect((await api.post('/api/persons', { data: { person } })).ok()).toBe(true);
  const a = await create(11, 8),
    b = await create(8, 10);
  await p.goto('/cases/' + a);
  await button(p, 'Подписать').click();
  expect((await (await api.post('/api/cases/sign', { data: { caseId: b, id: 1 } })).json()).signed).toBe(
    true,
  );
  await button(p, 'Подтвердить').click();
  await expect(p.getByRole('alert')).toContainText('Договор не подписан');
  await expect(button(p, 'Подписать')).toHaveCount(0);
});
test('Совпадение дела, редактирование сторон и поиск', async ({ page: p }) => {
  await login(p);
  await button(p, 'Новое дело').click();
  await pick(p, 'Клиент', 'Кузнецов');
  await p.locator('dialog a').filter({ hasText: 'Расторжение договора' }).first().click();
  await button(p, 'Изменить дело').click();
  await pick(p, 'Оппонент', 'Орлов');
  await p.getByLabel('Подтверждаю изменение').check();
  await button(p, 'Сохранить').click();
  await expect(p.getByRole('link', { name: 'Орлов Михаил Денисович', exact: true })).toBeVisible();
  await p.getByRole('link', { name: 'Дела', exact: true }).click();
  await p.getByRole('searchbox').fill('Расторжение договора');
  await expect(p.locator('tbody tr')).toHaveCount(1);
});
test('Запрет обхода уникального ИНН', async ({ page: p }) => {
  await login(p);
  await p.goto('/persons');
  await button(p, 'Добавить участника').click();
  const dlg = p.getByRole('dialog');
  await dlg.getByLabel('Тип').selectOption({ label: 'Юридическое лицо' });
  await dlg.getByLabel('Наименование').fill('Строй');
  await dlg.getByLabel('ИНН').fill('7701234567');
  await dlg.getByLabel('Клиент').check();
  await expect(button(p, 'Сохранить')).toBeDisabled();
  await expect(dlg.getByText(/уже зарегистрирован/)).toBeVisible();
  await expect(dlg.getByLabel(/несмотря/)).toHaveCount(0);
  await dlg.getByLabel('ИНН').fill('7709876543');
  await expect(button(p, 'Сохранить')).toBeEnabled();
});
test('Администратор восстанавливает доступ при блокировке', async ({ page: p }) => {
  await p.route('**/api/auth/login', async (route) => {
    const response = await route.fetch();
    const json = await response.json();
    json.license.valid = false;
    await route.fulfill({ response, json });
  });
  await p.goto('/');
  await p.getByLabel('Логин').fill('admin');
  await p.getByLabel('Пароль').fill('admin123');
  await button(p, 'Войти').click();
  await expect(p.getByText('Активация лицензии')).toBeVisible();
  await p.getByLabel('Ключ лицензии').fill('LEX-DEMO');
  await button(p, 'Активировать').click();
  await expect(p.getByText('Обзор практики')).toBeVisible();
});
test('Вложенное создание клиента, оппонента, агента и возврат к черновику', async ({ page: p }) => {
  await login(p);
  await p.goto('/cases/4');
  await button(p, 'Изменить дело').click();
  const desc = p.getByLabel('Описание дела');
  await desc.fill('Дело со сменой сторон');
  const field = (role: string) => p.getByRole('searchbox', { name: role, exact: true });
  const add = async (role: string, name: string) => {
    await field(role).fill(name);
    const list = p
      .locator('lf-picker')
      .filter({ has: field(role) })
      .locator('.choices button');
    await expect(list.first()).toHaveText('Добавить нового');
    await list.first().click();
    const dlg = p.locator('lf-people dialog[open]');
    await expect(dlg.getByLabel('ФИО')).toHaveValue(name);
    await expect(dlg.getByLabel(role, { exact: true })).toBeChecked();
    if (role === 'Агент') await dlg.getByLabel('Комиссия по умолчанию').fill('12');
    await dlg.getByRole('button', { name: 'Сохранить', exact: true }).click();
    await expect(p.locator('dialog[open]')).toHaveCount(1);
    await expect(field(role)).toHaveValue(name);
  };
  await field('Клиент').click();
  await p.locator('.choices button').first().click();
  await p.locator('lf-people dialog[open]').getByRole('button', { name: 'Отмена' }).click();
  await expect(p.locator('dialog[open]')).toHaveCount(1);
  await expect(field('Клиент')).toHaveValue('Смирнов Алексей Петрович');
  await add('Клиент', 'Виктор Соколов');
  await add('Оппонент', 'Дарья Громова');
  await expect(desc).toHaveValue('Дело со сменой сторон');
  await button(p, 'Сохранить').click();
  await expect(p.getByText('Виктор Соколов', { exact: true })).toBeVisible();
  await button(p, 'Добавить предложение').click();
  await p.getByLabel('Сумма договора').fill('10000');
  await add('Агент', 'Никита Зорин');
  await expect(p.getByLabel('Сумма договора')).toHaveValue('10000');
  await expect(p.getByLabel('Комиссия, ₽')).toHaveValue('1200');
  await button(p, 'Сохранить').click();
  await expect(p.getByRole('row').filter({ hasText: 'Никита Зорин' })).toBeVisible();
});
test('Администратор создаёт пользователя без почты, юрист меняет логин и пароль', async ({
  page: p,
}) => {
  await login(p, true);
  await p.goto('/admin');
  await button(p, 'Новый сотрудник').click();
  await p.getByLabel('ФИО').fill('Василий Тестов');
  await p.getByLabel('Логин').fill('testLawyer');
  await p.getByLabel(/Пароль/).fill('unique-demo-123');
  await button(p, 'Сохранить').click();
  await expect(p.getByText('testlawyer', { exact: true })).toBeVisible();
  p.once('dialog', dialog => dialog.accept());
  await button(p, 'Выйти').click();
  const signIn = async (name: string, pass: string) => {
    await p.getByLabel('Логин').fill(name);
    await p.getByLabel('Пароль', { exact: true }).fill(pass);
    await button(p, 'Войти').click();
  };
  await signIn('TestLawyer', 'unique-demo-123');
  await button(p, 'Профиль').click();
  const dlg = p.getByRole('dialog');
  await dlg.getByLabel('Логин').fill('Admin');
  await dlg.getByLabel('Текущий пароль').fill('wrong');
  await button(p, 'Сохранить').click();
  await expect(dlg.getByRole('alert')).toContainText('текущий пароль');
  await dlg.getByLabel('Текущий пароль').fill('unique-demo-123');
  await button(p, 'Сохранить').click();
  await expect(dlg.getByRole('alert')).toContainText('уже занят');
  await dlg.getByLabel('Имя', { exact: true }).fill('Иван Юрист');
  await dlg.getByLabel('Логин').fill('Юрист.1');
  await dlg.getByLabel('Новый пароль', { exact: true }).fill('updated-demo-1');
  await dlg.getByLabel('Повторите новый пароль').fill('no-match');
  await expect(button(p, 'Сохранить')).toBeDisabled();
  await dlg.getByLabel('Повторите новый пароль').fill('updated-demo-1');
  await button(p, 'Сохранить').click();
  await expect(p.locator('.profile')).toContainText('Логин: юрист.1');
  await expect(p.locator('.profile')).toContainText('Иван Юрист');
  p.once('dialog', dialog => dialog.accept());
  await button(p, 'Выйти').click();
  await signIn('testlawyer', 'unique-demo-123');
  await expect(p.getByRole('alert')).toContainText('Неверный');
  await signIn('юрист.1', 'updated-demo-1');
  await expect(p.getByText('Обзор практики')).toBeVisible();
});
test('Логин и пароль можно менять по отдельности', async ({ request }) => {
  const send = (path: string, data: object) => request.post('/api/' + path, { data });
  expect((await send('auth/login', { login: 'manager2', password: 'manager123' })).ok()).toBe(true);
  expect((await send('auth/profile', { login: 'lawyer2', currentPassword: 'manager123' })).ok()).toBe(
    true,
  );
  expect((await send('auth/login', { login: 'lawyer2', password: 'manager123' })).ok()).toBe(true);
  expect(
    (
      await send('auth/profile', {
        login: 'lawyer2',
        currentPassword: 'manager123',
        newPassword: 'changed-987',
      })
    ).ok(),
  ).toBe(true);
  await send('auth/logout', {});
  expect((await send('auth/login', { login: 'lawyer2', password: 'manager123' })).status()).toBe(401);
  expect((await send('auth/login', { login: 'lawyer2', password: 'changed-987' })).ok()).toBe(true);
});

test('Широкий экран, пароль, сортировка, размер профиля и отмена выхода', async ({ page: p }) => {
  await p.setViewportSize({ width: 2560, height: 1440 });
  await p.goto('/');
  await button(p, 'Показать значение').click();
  await expect(p.getByLabel('Пароль')).toHaveAttribute('type', 'text');
  await button(p, 'Скрыть значение').click();
  await expect(p.getByLabel('Пароль')).toHaveAttribute('type', 'password');
  await login(p);
  expect((await p.locator('main').boundingBox())!.width).toBeGreaterThan(2100);
  await p.locator('nav a[href="/cases"]').click();
  const first = p.locator('th').first();
  await first.getByRole('button').click();
  await expect(first).toHaveAttribute('aria-sort', 'ascending');
  const ids = () => p.locator('td[data-label="№"]').allTextContents();
  const ascending = (await ids()).map(Number);
  expect(ascending.length).toBeGreaterThan(1);
  expect(ascending).toEqual([...ascending].sort((a, b) => a - b));
  await first.getByRole('button').click();
  await expect(first).toHaveAttribute('aria-sort', 'descending');
  expect((await ids()).map(Number)).toEqual(ascending.reverse());
  await button(p, 'Профиль').click();
  const dialog = p.getByRole('dialog');
  await expect(dialog.locator('lf-draft')).toHaveCount(0);
  const name = dialog.getByLabel('Имя', { exact: true });
  const original = await name.inputValue();
  await name.fill('Несохранённое имя');
  await button(p, 'Отмена').click();
  await button(p, 'Профиль').click();
  await expect(name).toHaveValue(original);
  const before = await dialog.boundingBox();
  await dialog.getByLabel('Новый пароль', { exact: true }).fill('123');
  await expect(dialog.getByLabel('Повторите новый пароль')).toBeVisible();
  expect(await dialog.boundingBox()).toEqual(before);
  await button(p, 'Отмена').click();
  p.once('dialog', d => d.dismiss());
  await button(p, 'Выйти').click();
  await expect(button(p, 'Профиль')).toBeVisible();
});

test('Восстановление участника после закрытия вкладки и проверка ОГРН', async ({ page: p, context }) => {
  await login(p);
  await p.goto('/persons');
  await button(p, 'Добавить участника').click();
  await p.getByRole('combobox', { name: 'Тип' }).selectOption('company');
  await p.getByLabel('Наименование').fill('Рассвет 5432');
  await p.getByLabel('ОГРН').fill('1234567890123');
  await p.close();
  const next = await context.newPage();
  await next.goto('/persons');
  await button(next, 'Добавить участника').click();
  await expect(next.getByLabel('Наименование')).toHaveValue('Рассвет 5432');
  await expect(next.getByLabel('ОГРН')).toHaveValue('1234567890123');
  await next.getByLabel('Клиент').check();
  await button(next, 'Сохранить').click();
  await expect(next.getByRole('dialog')).toHaveCount(0);
  await button(next, 'Добавить участника').click();
  await expect(next.getByLabel('ФИО')).toHaveValue('');
  await next.getByRole('combobox', { name: 'Тип' }).selectOption('company');
  await next.getByLabel('ОГРН').fill('1234567890123');
  await expect(next.getByText('ОГРН уже зарегистрирован.', { exact: false })).toBeVisible();
  await next.getByLabel('ОГРН').fill('1234567890124');
  await expect(next.locator('.identifier-warning')).toHaveCount(0);
});

test('Черновик дела восстанавливает выбранного клиента и сбрасывается', async ({ page: p }) => {
  await login(p);
  await p.goto('/cases');
  await button(p, 'Новое дело').click();
  await pick(p, 'Клиент', 'СтройИнвест');
  await p.getByLabel('Описание дела').fill('Незавершённое дело');
  await p.reload();
  await button(p, 'Новое дело').click();
  const client = p.getByRole('searchbox', { name: 'Клиент' });
  await expect(client).toHaveValue(/СтройИнвест/);
  await expect(p.getByLabel('Описание дела')).toHaveValue('Незавершённое дело');
  p.once('dialog', d => d.accept());
  await button(p, 'Сбросить черновик').click();
  await expect(client).toHaveValue('');
  await expect(p.getByLabel('Описание дела')).toHaveValue('');
});

test('Предупреждение, продление и повторный вход после истечения сеанса', async ({ page: p }) => {
  await p.clock.install();
  await p.route('**/api/auth/login', async route => {
    const response = await route.fetch();
    await route.fulfill({ response, json: { ...await response.json(), sessionSeconds: 7200 } });
  });
  await login(p);
  await p.clock.fastForward(114 * 60000);
  await expect(button(p, 'Продлить сеанс')).toHaveCount(0);
  await p.clock.fastForward(60001);
  await button(p, 'Продлить сеанс').click();
  await expect(p.getByRole('dialog')).toHaveCount(0);
  await p.clock.fastForward(6 * 60000);
  await expect(p.getByText('Обзор практики')).toBeVisible();
  await p.route('**/api/workspace', route => route.fulfill({ status: 401, json: { message: 'Войдите в систему' } }));
  await p.clock.fastForward(115 * 60000);
  await expect(p.getByRole('dialog')).toContainText('Сеанс завершён');
  await button(p, 'Войти снова').click();
  await expect(p.getByLabel('Логин')).toBeVisible();
  await expect(p.getByRole('dialog')).toHaveCount(0);
});
