import { test, expect } from '@playwright/test';
import { execFileSync, spawn, type ChildProcess } from 'node:child_process';
import { generateKeyPairSync, randomUUID, sign } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { resolve, join } from 'node:path';
import { once } from 'node:events';

test.use({ channel: 'chrome', viewport: { width: 1366, height: 850 } });
test.setTimeout(50000);
const jar = resolve('../build/libs/lexflow-license-server.jar');
const dir = mkdtempSync(join(tmpdir(), 'lexflow-web-'));
const args = ['-jar', jar, '--data', dir];
const cli = (...command: string[]) =>
  execFileSync('java', [...args, ...command], { encoding: 'utf8' }).trim();
let child: ChildProcess;
let password: string;
let base: string;
let output = '';
test.beforeAll(async () => {
  cli('init');
  password = cli('admin-password', '--generate');
  cli('issue', '--name', 'ООО «Маяк»', '--users', '5');
  cli('issue', '--name', 'АО «Спектр»', '--users', '2');
  cli('revoke', '2');
  child = spawn('java', [...args, 'serve', '--server.port=0'], { stdio: ['ignore', 'pipe', 'inherit'] });
  child.stdout!.on('data', (chunk) => {
    output += chunk;
    const port = output.match(/Tomcat started on port (\d+)/)?.[1];
    if (port) base = 'http://127.0.0.1:' + port;
  });
  await expect.poll(() => base, { timeout: 15000 }).toBeTruthy();
});
test.afterAll(async () => {
  if (child && child.exitCode === null) {
    const exited = once(child, 'exit');
    child.kill();
    await exited;
  }
  rmSync(dir, { recursive: true, force: true });
});

test('Вход, выдача, перенос, история, одновременное изменение и выход', async ({ page, request }) => {
  const errors: string[] = [];
  const frames: string[] = [];
  page.on('websocket', (ws) => ws.on('framereceived', (frame) => frames.push(String(frame.payload))));
  page.on('pageerror', (e) => errors.push(e.message));
  const get = (name: string) => page.getByRole('button', { name, exact: true });
  const field = (name: string) => page.getByLabel(name, { exact: true });
  const admin = '/api/admin/licenses';
  expect((await request.get(base + admin)).status()).toBe(401);
  expect((await request.post(base + admin, { data: { maxUsers: 4 } })).status()).toBe(403);
  await page.goto(base);
  await expect(page.getByRole('button', { name: 'Войти' })).toBeVisible();
  expect(
    await page.evaluate(
      () =>
        new Promise<boolean>((resolve) => {
          const ws = new WebSocket(location.origin.replace('http:', 'ws:') + '/api/admin/requests');
          ws.onmessage = () => resolve(false);
          ws.onclose = () => resolve(true);
          setTimeout(() => {
            ws.close();
            resolve(false);
          }, 2000);
        }),
    ),
  ).toBe(true);
  await field('Логин').fill('admin');
  await page.locator('input[name=password]').fill('invalid');
  await get('Войти').click();
  await expect(page.getByRole('alert')).toContainText('Проверьте');
  await page.locator('input[name=password]').fill(password);
  await get('Войти').click();
  await expect(page.locator('tbody tr')).toHaveCount(2);
  if (process.env.SHOTS) await page.screenshot({ path: join(process.env.SHOTS, 'admin-page.png') });
  await page.reload();
  await expect(page.locator('.journal summary')).toContainText('В эфире');
  const logs = page.getByRole('region', { name: 'Последние запросы' });
  await field('Статус').selectOption('revoked');
  await expect(page.locator('tbody tr')).toHaveCount(1);
  await field('Статус').selectOption('');
  const csrf = (await (await page.request.get(base + '/api/admin/session')).json()).csrf;
  for (const name of [undefined, '   ', 'Я'.repeat(161)]) {
    const invalid = await page.request.post(base + admin, {
      data: { name, maxUsers: 5 },
      headers: { 'X-CSRF-TOKEN': csrf },
    });
    expect(invalid.status()).toBe(400);
  }
  await get('Выдать лицензию').click();
  const recipient = field('Название');
  await recipient.fill('   ');
  await get('Выдать ключ').click();
  await expect(page.getByRole('alert')).toContainText('название');
  await recipient.fill('  ООО «Ромашка»  ');
  const limit = page.locator('input[name=maxUsers]');
  await limit.fill('7');
  await field('Бессрочно').uncheck();
  await page.locator('[name=until]').fill('2037-01-02T15:00');
  await get('Выдать ключ').click();
  const key = await page.locator('.key').innerText({ timeout: 4000 });
  expect(key.startsWith('LF-') && key.length === 31).toBe(true);
  await get('Готово').click();
  expect((await (await page.request.get(base + admin)).text()).includes(key)).toBe(false);
  await field('Поиск').fill('рОмАш');
  await expect(page.locator('tbody')).toContainText('ООО «Ромашка»');
  await expect(page.locator('tbody tr')).toHaveCount(1);
  const open = get('Открыть лицензию № 3');
  await open.click();
  await expect(limit).toHaveValue('7');
  await expect(recipient).toHaveValue('ООО «Ромашка»');
  await recipient.fill('ООО «Ирис»');
  await get('Сохранить').click();
  await expect(page.locator('tbody')).toContainText('Ничего не найдено');
  await field('Поиск').fill('3');
  await expect(page.locator('tbody')).toContainText('ООО «Ирис»');
  expect(cli('list')).toContain('ООО «Ирис»');
  await open.click();
  await expect(recipient).toHaveValue('ООО «Ирис»');
  await field('Бессрочно').check();
  await limit.fill('10');
  await get('Сохранить').click();
  await expect(page.locator('tbody')).toContainText('Бессрочно');
  await open.click();
  await get('Отозвать лицензию').click();
  await get('Отозвать').click();
  await expect(page.locator('tbody')).toContainText('Отозвана');
  await open.click();
  await get('Восстановить лицензию').click();
  await get('Восстановить').click();
  await expect(page.locator('tbody')).toContainText('Свободна');
  await open.click();
  cli('rename', '3', 'АО «Вектор»');
  await limit.fill('14');
  await get('Сохранить').click();
  await expect(page.getByRole('alert')).toContainText('изменилась');
  await expect(page.locator('tbody')).toContainText('АО «Вектор»');
  const pair = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const publicKey = pair.publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
  const payload = JSON.stringify({
    action: 'activate',
    activationKey: key,
    installationId: randomUUID(),
    publicKey,
    nonce: randomUUID(),
    timestamp: Math.floor(Date.now() / 1000),
  });
  const signature = sign('RSA-SHA256', Buffer.from(payload), pair.privateKey).toString('base64');
  const activation = await request.post(base + '/api/v1/licenses/activate', {
    data: payload,
    headers: { 'Content-Type': 'application/json', 'X-Installation-Signature': signature },
  });
  expect(activation.status()).toBe(200);
  await expect(logs).toContainText('Первая активация');
  await expect(logs).toContainText('АО «Вектор»');
  await expect(logs).toContainText('200');
  expect(frames.some((f) => f.includes('pending'))).toBe(true);
  await request.post(base + '/api/v1/licenses/activate', {
    data: payload,
    headers: { 'Content-Type': 'application/json', 'X-Installation-Signature': signature },
  });
  await expect(logs).toContainText('Повтор запроса');
  await expect(logs).toContainText('409');
  const repeat = JSON.stringify({ ...JSON.parse(payload), nonce: randomUUID() });
  const repeatSig = sign('RSA-SHA256', Buffer.from(repeat), pair.privateKey).toString('base64');
  await request.post(base + '/api/v1/licenses/activate', {
    data: repeat,
    headers: { 'Content-Type': 'application/json', 'X-Installation-Signature': repeatSig },
  });
  await expect(logs.locator('.request').first()).toContainText('Активна');
  await expect(logs.locator('.request')).toHaveCount(3);
  await expect(logs.getByText('Первая активация')).toHaveCount(1);
  await request.post(base + '/api/v1/licenses/sync', { data: {} });
  await expect(logs).toContainText('Некорректный запрос');
  await expect(logs).toContainText('Синхронизация');
  const jwt = (await activation.json()).jwtToken;
  expect(
    [key, signature, publicKey, jwt].some((secret) => (frames.join('') + output).includes(secret)),
  ).toBe(false);
  expect(output.includes('Первая активация')).toBe(true);
  await expect(page.locator('tbody')).toContainText('Привязана');
  if (process.env.SHOTS) await page.screenshot({ path: join(process.env.SHOTS, 'named-log.png') });
  await page.reload();
  await expect(logs.locator('.request')).toHaveCount(4);
  await field('Поиск').fill('3');
  await page.setViewportSize({ width: 375, height: 720 });
  expect(await page.evaluate(() => document.body.scrollWidth <= innerWidth)).toBe(true);
  await open.click();
  if (process.env.SHOTS) await page.screenshot({ path: join(process.env.SHOTS, 'admin-mobile.png') });
  await get('Освободить привязку').click();
  await get('Освободить привязку').click();
  await expect(page.locator('tbody')).toContainText('Свободна');
  await open.click();
  await get('История').click();
  await expect(page.locator('article').first()).toContainText('Сброс привязки');
  await expect(page.locator('article').last()).toContainText('Выдача ключа');
  await expect(page.locator('article').last()).toContainText('ООО «Ромашка»');
  await expect(page.locator('article').filter({ hasText: 'Изменение названия' })).toHaveCount(2);
  await get('Закрыть').click();
  const other = await page.context().newPage();
  await other.goto(base);
  await expect(other.locator('.journal summary')).toContainText('В эфире');
  await get('Выйти').click();
  await expect(other.getByRole('button', { name: 'Войти' })).toBeVisible();
  await other.close();
  await expect(get('Войти')).toBeVisible();
  expect((await page.request.get(base + admin)).status()).toBe(401);
  expect(errors).toEqual([]);
});
