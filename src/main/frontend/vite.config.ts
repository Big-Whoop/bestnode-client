/// <reference types="vitest/config" />
import { fileURLToPath, URL } from 'node:url';
import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// Built by Gradle into the client's static resources. `npm run dev` proxies the API to a running client; open the
// client's logged address once so that the browser holds its cookie for localhost.
export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: {
      '@i18n': fileURLToPath(new URL('../resources/i18n', import.meta.url)),
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  build: { outDir: process.env.BESTNODE_UI_OUT ?? 'dist', emptyOutDir: true },
  server: { proxy: { '/api': 'http://localhost:8357' } },
  test: { include: ['src/**/*.test.ts'], css: { include: [/index\.css/] } },
});
