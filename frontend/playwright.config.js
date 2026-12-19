import { existsSync, readFileSync } from 'node:fs'
import path from 'node:path'

import { defineConfig, devices } from '@playwright/test'

/**
 * End-to-end tests start their own back end (port 8091) and web app (port 5191) against the
 * TEST database, so they never touch development data. Build the back end first:
 *   cd ../backend && .\mvnw.cmd package -DskipTests
 */
const backendDir = path.resolve(import.meta.dirname, '../backend')
const localEnv = readEnvFile(path.join(backendDir, '.env'))
const setting = (name) => process.env[name] ?? localEnv[name]
const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', 'java') : 'java'

export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  retries: process.env.CI ? 1 : 0,
  // Several browsers at once starve the API on a small laptop and cause false time-outs.
  workers: process.env.CI ? undefined : 1,
  reporter: process.env.CI ? 'github' : 'list',
  use: {
    baseURL: 'http://localhost:5191',
    trace: 'retain-on-failure',
  },
  projects: [
    {
      name: 'browser',
      // Locally, use the Edge that comes with Windows instead of downloading a browser.
      use: { ...devices['Desktop Chrome'], channel: process.env.CI ? undefined : 'msedge' },
    },
  ],
  webServer: [
    {
      command: `"${java}" -Xmx256m -jar target/stockpilot-api.jar`,
      cwd: backendDir,
      url: 'http://localhost:8091/health',
      timeout: 120_000,
      reuseExistingServer: false,
      env: {
        PORT: '8091',
        DB_URL: setting('TEST_DB_URL'),
        DB_USERNAME: setting('DB_USERNAME'),
        DB_PASSWORD: setting('DB_PASSWORD'),
        APP_WEB_ORIGIN: 'http://localhost:5191',
        APP_DEV_MAILBOX: 'true',
        APP_JOBS_SECRET: 'e2e-job-secret',
        APP_DEMO_PER_ADDRESS_PER_HOUR: '1000',
      },
    },
    {
      // The production build, as users get it. This also avoids clashing with a running dev server.
      command: 'npx vite build --outDir dist-e2e && npx vite preview --outDir dist-e2e --port 5191 --strictPort',
      url: 'http://localhost:5191',
      timeout: 120_000,
      reuseExistingServer: false,
      env: { API_PROXY_TARGET: 'http://localhost:8091' },
    },
  ],
})

function readEnvFile(file) {
  if (!existsSync(file)) return {}
  return Object.fromEntries(
    readFileSync(file, 'utf8')
      .split(/\r?\n/)
      .filter((line) => line.includes('=') && !line.startsWith('#'))
      .map((line) => [line.slice(0, line.indexOf('=')), line.slice(line.indexOf('=') + 1)]),
  )
}
