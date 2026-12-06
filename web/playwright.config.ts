import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './tests',
  workers: 1,
  timeout: 90_000,
  expect: { timeout: 30_000 },
  use: {
    baseURL: process.env.MANULATTICE_E2E_URL ?? 'http://127.0.0.1:8085',
    browserName: 'chromium',
  },
})
