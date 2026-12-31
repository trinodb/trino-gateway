import { ConfigEnv, defineConfig, loadEnv } from 'vite'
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
      rollupOptions: {
        output: {
          // Large dependencies go into chunks of their own. They change less often than the
          // application code, so browsers keep them cached across releases. Only modules that
          // are part of the build are assigned, otherwise the chunks also get the styles of
          // every Semi Design component, including the ones the web UI does not use.
          manualChunks(id, { getModuleInfo }) {
            if (!getModuleInfo(id)?.isIncluded) {
              return undefined;
            }
            if (/[\\/]node_modules[\\/](echarts|zrender)[\\/]/.test(id)) {
              return 'echarts';
            }
            if (/[\\/]node_modules[\\/]@douyinfe[\\/]/.test(id)) {
              return 'semi';
            }
            if (/[\\/]node_modules[\\/](react|react-dom|react-is|react-router|react-router-dom|scheduler|use-sync-external-store)[\\/]/.test(id)) {
              return 'react';
            }
            return undefined;
          },
        },
      },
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
