import { defineConfig } from '@playwright/test'

// Managed tests use a disposable garden, never a service already listening locally.
const managed = process.env.E2E_MANAGED === '1'
const api = 'http://127.0.0.1:18541'
const web = 'http://127.0.0.1:5174'
if (managed) process.env.E2E_API_BASE_URL = api

export default defineConfig({
  testDir: './tests', timeout: 45000, workers: 1,
  forbidOnly: !!process.env.CI,
  webServer: managed ? [
    {
      command: 'java -jar ../zhiyu-server/target/zhiyu-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=memory --server.address=127.0.0.1 --server.port=18541',
      env: { ARK_API_KEY: '', ARK_MODEL: '', AI_DOUBAO_API_KEY: '', AI_DOUBAO_MODEL: '' },
      url: api + '/api/health', reuseExistingServer: false, timeout: 90000,
    },
    {
      command: 'node node_modules/vite/bin/vite.js --host 127.0.0.1 --port 5174 --strictPort',
      env: { VITE_API_BASE_URL: api, VITE_ENABLE_IMAGE_INPUT: 'false' },
      url: web, reuseExistingServer: false,
    },
  ] : undefined,
  use: {
    baseURL: managed ? web : (process.env.E2E_BASE_URL ?? 'http://127.0.0.1:5173'),
    channel: process.platform === 'win32' ? 'msedge' : undefined,
    headless: true, screenshot: 'only-on-failure', trace: 'retain-on-failure',
  },
})
