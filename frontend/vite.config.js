import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { API_BASE } from './src/api/http.js';

const apiPrefix = API_BASE + '/';

export default defineConfig({
  base: '/__zeta/',
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      [apiPrefix]: {
        target: process.env.ZETA_API_TARGET || 'http://127.0.0.1:18083',
        rewrite: path => '/__admin/zeta/api/' + path.slice(apiPrefix.length),
      },
    },
  },
});
