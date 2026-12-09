import { ConfigEnv, loadEnv } from 'vite'
import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import svgr from 'vite-plugin-svgr';

// https://vitejs.dev/config/
export default defineConfig((mode: ConfigEnv) => {
  // eslint-disable-next-line @typescript-eslint/ban-ts-comment
  // @ts-ignore
  const env = loadEnv(mode.mode, process.cwd());
  const baseUrl = env.VITE_BASE_URL
  const proxyPath = env.VITE_PROXY_PATH;
  return {
    base: `/trino-gateway/`,
    plugins: [react(), svgr()],
    build: {
      // The webapp JAR serves this directory from /static on the classpath. Vite empties it on
      // every build, so bundles from earlier builds do not end up in the JAR.
      outDir: 'target/classes/static',
      emptyOutDir: true,
    },
    test: {
      // e2e/ holds Playwright specs, which Vitest cannot run
      include: ['src/**/*.test.{ts,tsx}'],
      environment: 'jsdom',
      globals: true,
      setupFiles: './src/test/setup.ts',
    },
    css: {
      preprocessorOptions: {
        scss: {
          api: 'modern-compiler',
        },
      },
    },
    server: {
      proxy: {
        [proxyPath]: {
          target: baseUrl,
          changeOrigin: true,
          rewrite: (path) => path.replace(/^\/api/, '')
        },
      }
    }
  }
})
