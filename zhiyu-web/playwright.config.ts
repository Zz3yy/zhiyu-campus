import { defineConfig } from '@playwright/test'

// Managed tests use a disposable garden, never a service already listening locally.
const managed = process.env.E2E_MANAGED === '1'
const mockImages = managed && process.env.E2E_MOCK_IMAGES === '1'
const apiPort = 18541
const webPort = 5174
const api = `http://127.0.0.1:${apiPort}`
const web = `http://127.0.0.1:${webPort}`
// Keep both disposable builds out of the normal dist and avoid HMR during trials.
const bundle = 'node_modules/.cache/zhiyu-e2e-' + (mockImages ? 'images' : 'core')
const vite = 'node node_modules/vite/bin/vite.js'
if (managed) process.env.E2E_API_BASE_URL = api

export default defineConfig({
  testDir: './tests', timeout: 45000, workers: 1,
  outputDir: mockImages ? 'test-results/images' : 'test-results',
  forbidOnly: !!process.env.CI,
  webServer: managed ? [
    {
      command: `java -jar ../zhiyu-server/target/zhiyu-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=memory --server.address=127.0.0.1 --server.port=${apiPort} --ai.vision.enabled=false --ai.doubao.base-url=http://127.0.0.1:1 --ai.service-url=http://127.0.0.1:1`,
      env: { ARK_API_KEY: '', ARK_MODEL: '', AI_DOUBAO_API_KEY: '', AI_DOUBAO_MODEL: '' },
      url: api + '/api/health', reuseExistingServer: false, timeout: 90000,
    },
    {
      command: `${vite} build --outDir ${bundle} && ${vite} preview --outDir ${bundle} --host 127.0.0.1 --port ${webPort} --strictPort`,
      env: { VITE_API_BASE_URL: api, VITE_ENABLE_IMAGE_INPUT: String(mockImages) },
      url: web, reuseExistingServer: false, timeout: 90000,
    },
  ] : undefined,
  use: {
    baseURL: managed ? web : (process.env.E2E_BASE_URL ?? 'http://127.0.0.1:5173'),
    channel: process.platform === 'win32' ? 'msedge' : undefined,
    headless: true, screenshot: 'only-on-failure', trace: 'retain-on-failure',
  },
})
