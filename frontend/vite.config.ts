import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

const backend = { target: 'http://localhost:8080', changeOrigin: false };

// `vite dev` proxies the API to the backend so the browser sees one origin and
// the session cookie behaves exactly as it will in production behind nginx.
//
// The rest is what an outside agent talks to: the MCP endpoint and the OAuth
// endpoints it signs in through. /oauth/authorize is left out on purpose,
// because that one is the app's own consent screen.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': backend,
      '/mcp': backend,
      '/oauth/register': backend,
      '/oauth/token': backend,
      '/oauth/revoke': backend,
      '/.well-known': backend,
    },
  },
  build: { outDir: 'dist', sourcemap: false },
});
