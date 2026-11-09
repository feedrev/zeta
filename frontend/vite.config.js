import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { ZETA_PUBLIC_BASE, ZETA_API_BASE } from './src/zetaPaths.js';

const apiProxyPath = `${ZETA_API_BASE}/`;
const backendTarget = process.env.ZETA_API_TARGET || 'http://127.0.0.1:18081';

export default defineConfig({
  base: ZETA_PUBLIC_BASE,
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      [apiProxyPath]: {
        target: backendTarget,
        changeOrigin: true,
        rewrite: path => '/__admin/zeta/api/' + path.slice(apiProxyPath.length),
      },
    },
  },
});
