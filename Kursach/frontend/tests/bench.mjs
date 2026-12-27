import { chromium } from '@playwright/test';
const app = await chromium.launch({ channel: 'chrome' });
try {
  const page = await app.newPage({ baseURL: process.env.SPRING_URL || 'http://127.0.0.1:4385' });
  let frames = [];
  page.on('websocket', (w) => w.on('framereceived', ({ payload }) => frames.push(payload)));
  await page.goto('/api/auth/csrf');
  const token = (await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN').value;
  const login = await page.request.post('/api/auth/login', {
    headers: { 'X-XSRF-TOKEN': token },
    data: { login: 'manager1', password: 'manager123' },
  });
  const cursor = (await login.json()).cursor || '';
  await page.evaluate(
    (cursor) =>
      new Promise((resolve, reject) => {
        window.ws = new WebSocket('ws://' + location.host + '/api/events?cursor=' + cursor);
        window.ws.onmessage = () => resolve(true);
        window.ws.onerror = () => reject(Error('WebSocket'));
      }),
    cursor,
  );
  const snapshot = await page.request.get('/api/workspace');
  const initial = await snapshot.json();
  let m = initial.cases.find((x) => x.id === 5);
  let timings = [],
    http = [],
    ws = [];
  for (let i = 0; i < 13; i++) {
    frames = [];
    const start = performance.now();
    const r = await page.request.post('/api/cases', {
      headers: { 'X-XSRF-TOKEN': token },
      data: {
        id: m.id,
        client: m.client,
        opponent: m.opponent,
        version: m.version,
        description: 'Замер ' + i,
        confirmNew: true,
      },
    });
    const duration = performance.now() - start;
    if (!r.ok()) throw Error(r.status() + ': ' + (await r.text()).slice(0, 100));
    m = (await r.json()).cases.find((x) => x.id === 5);
    for (let j = 0; j < 300 && !frames.length; j++) await new Promise((r) => setTimeout(r, 10));
    if (!frames.length) throw Error('Missing notification');
    if (i > 2) {
      timings.push(duration);
      http.push((await r.body()).length);
      ws.push(Buffer.byteLength(frames.at(-1)));
    }
  }
  const median = (a) => {
    a.sort((x, y) => x - y);
    return (a[4] + a[5]) / 2;
  };
  console.log(
    JSON.stringify({
      cases: initial.cases.length,
      snapshot: (await snapshot.body()).length,
      http: median(http),
      frame: median(ws),
      ms: median(timings),
      timings,
    }),
  );
} finally {
  await app.close();
}
