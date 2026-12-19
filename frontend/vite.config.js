import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

const apiTarget = process.env.API_PROXY_TARGET ?? 'http://localhost:8090'

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    port: 5190,
    strictPort: true,
    // Same-origin /api in development, matching the proxy used in production.
    proxy: { '/api': apiTarget },
  },
  // Serves the production build; the browser tests use this.
  preview: { proxy: { '/api': apiTarget } },
  test: {
    environment: 'jsdom',
    setupFiles: './src/test/setup.js',
    include: ['src/**/*.test.{js,jsx}'],
    // Fewer test workers locally: several at once run a 6 GB laptop out of memory.
    maxWorkers: process.env.CI ? undefined : 2,
  },
})
