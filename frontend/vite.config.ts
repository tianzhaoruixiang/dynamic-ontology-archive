import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  base: '/dynamicontologyarchive/',
  plugins: [vue()],
  server: {
    proxy: {
      '/DynamicOntologyArchiveService/rest': 'http://127.0.0.1:8080'
    }
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./src/test-setup.ts']
  }
})
