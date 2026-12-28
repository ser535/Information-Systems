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
test.beforeAll(async () => {
  cli('init');
  password = cli('admin-password', '--generate');
  cli('issue', '--users', '5');
  cli('issue', '--users', '2');
  cli('revoke', '2');
  child = spawn('java', [...args, 'serve', '--server.port=0'], { stdio: ['ignore', 'pipe', 'inherit'] });
  let output = '';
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
  page.on('pageerror', (e) => errors.push(e.message));
  const get = (name: string) => page.getByRole('button', { name, exact: true });
  const field = (name: string) => page.getByLabel(name, { exact: true });
  const admin = '/api/admin/licenses';
  expect((await request.get(base + admin)).status()).toBe(401);
  expect((await request.post(base + admin, { data: { maxUsers: 4 } })).status()).toBe(403);
  await page.goto(base);
  await field('Логин').fill('admin');
  await page.locator('input[name=password]').fill('invalid');
  await get('Войти').click();
  await expect(page.getByRole('alert')).toContainText('Проверьте');
  await page.locator('input[name=password]').fill(password);
  await get('Войти').click();
  await expect(page.locator('tbody tr')).toHaveCount(2);
  if (process.env.SHOTS) await page.screenshot({ path: join(process.env.SHOTS, 'admin-page.png') });
  await page.reload();
  await field('Статус').selectOption('revoked');
  await expect(page.locator('tbody tr')).toHaveCount(1);
  await field('Статус').selectOption('');
  await get('Выдать лицензию').click();
  const limit = page.locator('input[name=maxUsers]');
  await limit.fill('7');
  await field('Бессрочно').uncheck();
  await page.locator('[name=until]').fill('2037-01-02T15:00');
  await get('Выдать ключ').click();
  const key = await page.locator('.key').innerText({ timeout: 4000 });
  expect(key.startsWith('LF-') && key.length === 31).toBe(true);
  await get('Готово').click();
  expect((await (await page.request.get(base + admin)).text()).includes(key)).toBe(false);
  await field('Поиск').fill('3');
  await expect(page.locator('tbody tr')).toHaveCount(1);
  const open = get('Открыть лицензию № 3');
  await open.click();
  await expect(limit).toHaveValue('7');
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
  cli('limit', '3', '12');
  await limit.fill('14');
  await get('Сохранить').click();
  await expect(page.getByRole('alert')).toContainText('изменилась');
  await expect(page.locator('tbody')).toContainText('12');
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
  await get('Обновить').click();
  await expect(page.locator('tbody')).toContainText('Привязана');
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
  await get('Закрыть').click();
  await get('Выйти').click();
  await expect(get('Войти')).toBeVisible();
  expect((await page.request.get(base + admin)).status()).toBe(401);
  expect(errors).toEqual([]);
});
