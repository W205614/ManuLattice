import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    host: '127.0.0.1',
    proxy: { '/api/v1/': process.env.MANULATTICE_DEV_API ?? 'http://127.0.0.1:8085' },
  },
})
