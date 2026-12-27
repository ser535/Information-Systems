import { pack, unpack } from '../src/app/core/bindings.ts';
import { createServer } from 'node:http';
import { randomUUID } from 'node:crypto';
import { existsSync, readFileSync, writeFileSync, renameSync } from 'node:fs';
import { resolve, extname } from 'node:path';
import { seed, password, type Database } from './data.ts';
import { workflow, fail } from './workflow.ts';
const port = Number(process.env.PORT || 4311);
const root = resolve('dist/lexflow/browser');
const file = '.demo-' + port + '.json';
const ephemeral = process.env.EPHEMERAL === '1';
let data: Database =
  !ephemeral && existsSync(file)
    ? JSON.parse(readFileSync(file, 'utf8'), (key, value) =>
        key === 'programs' ? unpack(value) : value,
      )
    : seed();
// Convert accounts from earlier demo files without changing IDs or password hashes.
const taken = new Set(data.users.map((u) => u.login).filter(Boolean));
for (const u of data.users as (Database['users'][number] & { email?: string })[]) {
  if (u.login) continue;
  const base =
    (u.email?.split('@')[0] || 'user')
      .toLowerCase()
      .replace(/[^a-zа-яё0-9._-]/g, '_')
      .slice(0, 40) || 'user';
  let login = base;
  for (let i = 2; taken.has(login); i++) login = base + '_' + i;
  u.login = login;
  taken.add(login);
  delete u.email;
}
if (process.env.LOCKED === '1') data.license.valid = false;
const sessions = new Map<string, number>();
createServer(async (req, res) => {
  const url = new URL(req.url!, 'http://localhost');
  res.setHeader('Cache-Control', 'no-store');
  if (!url.pathname.startsWith('/api/')) {
    const name = url.pathname.slice(1);
    const ext = extname(name);
    const target = ext ? resolve(root, name) : root + '/index.html';
    if (!target.startsWith(root + '/') || !existsSync(target)) {
      res.writeHead(404).end();
      return;
    }
    res.setHeader(
      'Content-Type',
      ({ '.js': 'text/javascript', '.css': 'text/css', '.ico': 'image/x-icon' } as Record<string, string>)[ext] ||
        'text/html; charset=utf-8',
    );
    res.end(readFileSync(target));
    return;
  }
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  try {
    if (req.headers.origin && new URL(req.headers.origin).host !== req.headers.host)
      fail('Недопустимый источник', 403);
    const path = url.pathname.slice(5);
    if (req.method !== (path === 'workspace' ? 'GET' : 'POST')) fail('Метод недоступен', 405);
    let raw = '';
    req.setEncoding('utf8');
    for await (const chunk of req) {
      raw += chunk;
      if (raw.length > 100000) fail('Слишком большой запрос');
    }
    const body = JSON.parse(raw || '{}');
    const sid = req.headers.cookie?.match(/(?:^|; )lex_session=([^;]+)/)?.[1] || '';
    if (path === 'auth/logout') {
      sessions.delete(sid);
      res.setHeader('Set-Cookie', 'lex_session=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0');
      res.end('{}');
      return;
    }
    const db = structuredClone(data);
    let user = db.users.find((u) => u.id === sessions.get(sid) && u.active);
    if (path === 'auth/login') {
      user = db.users.find((u) => u.login === (body.login || '').trim().toLowerCase() && u.active);
      if (!user || password(body.password, user.hash.split(':')[0]) !== user.hash)
        fail('Неверный логин или пароль либо доступ отключён', 401);
      const key = randomUUID();
      sessions.delete(sid);
      sessions.set(key, user.id);
      res.setHeader('Set-Cookie', 'lex_session=' + key + '; Path=/; HttpOnly; SameSite=Strict');
    }
    if (!user) fail('Войдите в систему', 401);
    const result = workflow(db, user, path === 'auth/login' ? 'workspace' : path, body);
    if (!ephemeral && JSON.stringify(data) !== JSON.stringify(db)) {
      writeFileSync(file + '.tmp', JSON.stringify({ ...db, programs: pack(db.programs ?? []) }), {
        mode: 0o600,
      });
      renameSync(file + '.tmp', file);
    }
    if (path === 'auth/profile') {
      for (const [key, userId] of sessions) if (userId === user.id && key !== sid) sessions.delete(key);
    }
    data = db;
    res.end(JSON.stringify(result));
  } catch (e: any) {
    res.writeHead(e.status || 400);
    res.end(
      JSON.stringify({
        demo: true,
        message: e.status ? e.message : 'Проверьте данные запроса',
        details: e.details,
      }),
    );
  }
}).listen(port, '127.0.0.1', () => console.log('LexFlow demo http://127.0.0.1:' + port));
