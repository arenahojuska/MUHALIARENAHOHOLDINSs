import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Dev: `npm run dev` on http://localhost:5173, API calls to /api go to Spring Boot on :8080.
// Build: output goes to dist/ – the Maven build copies it into the jar, where Spring Boot serves it at /.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/api': 'http://localhost:8080', '/vendor': 'http://localhost:8080', '/practice': 'http://localhost:8080' },
  },
  build: { outDir: 'dist', emptyOutDir: true },
});
