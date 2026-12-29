import { defineConfig, type Connect } from 'vite'
import vue from '@vitejs/plugin-vue'
import { embedPath, isPage } from './src/routes'

const proxy = {
  '^/api/support(?:/|$)': { target: 'http://127.0.0.1:8081', changeOrigin: false },
}

const framePolicy: Connect.NextHandleFunction = (request, response, next) => {
  const pathname = request.url?.split('?')[0] ?? ''
  const embedded = isPage(pathname, embedPath)
  response.setHeader('Content-Security-Policy', embedded ? "frame-ancestors 'self'" : "frame-ancestors 'none'")
  response.setHeader('X-Frame-Options', embedded ? 'SAMEORIGIN' : 'DENY')
  next()
}

export default defineConfig({
  plugins: [
    vue(),
    {
      name: 'support-frame-policy',
      configureServer(server) {
        server.middlewares.use(framePolicy)
      },
      configurePreviewServer(server) {
        server.middlewares.use(framePolicy)
      },
    },
  ],
  server: { host: '127.0.0.1', port: 5174, strictPort: true, proxy },
  preview: { host: '127.0.0.1', port: 5174, strictPort: true, proxy },
})
