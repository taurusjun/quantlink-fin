import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// The dev server proxies the API to a control plane; the production build is
// static files and nginx does the same job. The target is configurable so a
// developer can point the HMR loop at a deployment (or another port) without
// editing this file:
//   QF_WEB_API_TARGET=https://190:8443 pnpm dev
declare const process: { env: Record<string, string | undefined> }
const apiTarget = process.env.QF_WEB_API_TARGET ?? 'http://127.0.0.1:8080'
const wsTarget = process.env.QF_WEB_WS_TARGET ?? apiTarget.replace(/^http/, 'ws')

const buildVersion = new Date().toISOString()

export default defineConfig({
  define: {
    __APP_VERSION__: JSON.stringify(buildVersion),
  },
  plugins: [
    react(),
    {
      name: 'emit-version-json',
      apply: 'build',
      generateBundle() {
        this.emitFile({
          type: 'asset',
          fileName: 'version.json',
          source: JSON.stringify({ version: buildVersion }),
        })
      },
    },
  ],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: apiTarget,
        changeOrigin: true,
        // a deployment on 190 uses its own certificate
        secure: false,
      },
      '/ws': {
        target: wsTarget,
        ws: true,
        secure: false,
      },
    },
  },
  build: {
    outDir: 'dist',
    sourcemap: true,
  },
})
