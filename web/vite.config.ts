import react from '@vitejs/plugin-react'
import type { Plugin } from 'vite'
import { defineConfig } from 'vitest/config'

const buildId = (process.env.ILGAEMI_BUILD_ID ?? '').replace(/[^\w.-]/g, '')

const buildIdPlugin: Plugin = {
  name: 'ilgaemi-build-id',
  transformIndexHtml: (html) =>
    html.replace('name="ilgaemi-build-id" content=""', `name="ilgaemi-build-id" content="${buildId}"`),
}

export default defineConfig({
  plugins: [react(), buildIdPlugin],
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: {
      '/api': { target: 'http://127.0.0.1:7420', changeOrigin: true },
    },
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./src/test/setup.ts'],
    exclude: ['e2e/**', 'node_modules/**', 'dist/**'],
    css: { modules: { classNameStrategy: 'non-scoped' } },
  },
})
