import { defineConfig } from '@playwright/test';
export default defineConfig({
  testMatch: /spring.spec.ts/,
  outputDir: 'test-results-spring',
  workers: 1,
  use: { channel: 'chrome', baseURL: process.env.SPRING_URL || 'http://127.0.0.1:4382' },
});
