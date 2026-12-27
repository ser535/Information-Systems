import { defineConfig } from '@playwright/test';
export default defineConfig({
  workers: 1,
  timeout: 16000,
  expect: { timeout: 4000 },
  use: { channel: 'chrome', baseURL: 'http://127.0.0.1:4337', viewport: { width: 1440, height: 960 } },
  projects: [
    { name: 'workflow', testMatch: /main.spec.ts/ },
    { name: 'rules', testMatch: /rules.spec.ts/, use: { baseURL: 'http://127.0.0.1:4338' } },
  ],
  webServer: [
    { command: 'PORT=4337 EPHEMERAL=1 node demo/server.ts', url: 'http://127.0.0.1:4337' },
    { command: 'PORT=4338 EPHEMERAL=1 node demo/server.ts', url: 'http://127.0.0.1:4338' },
  ],
});
