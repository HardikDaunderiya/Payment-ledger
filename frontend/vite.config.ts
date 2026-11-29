/// <reference types="vitest/config" />
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// `vite` (live): /api and /actuator are proxied to the Spring Boot app on :8081, so no CORS is needed.
// `vite --mode mock`: the in-browser mock backend (src/api/mock.ts); used for the published prototype.
export default defineConfig(({ mode }) => ({
  plugins: [react()],
  base: './',
  server: {
    // Own ports (5173, Vite's default, is often taken): live console on 5180, prototype on 5199.
    port: mode === 'mock' ? 5199 : 5180,
    proxy:
      mode === 'mock'
        ? undefined
        : {
            '/api': 'http://localhost:8081',
            '/actuator': 'http://localhost:8081',
          },
  },
  test: {
    environment: 'jsdom',
  },
}))
