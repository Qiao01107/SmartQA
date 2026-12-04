import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import { fileURLToPath, URL } from 'node:url';

// https://vitejs.dev/config/
export default defineConfig({
    plugins: [vue()],
    // 静态资源输出目录，与旧 vue.config.js 的 assetsDir: 'static' 保持一致
    build: {
        assetsDir: 'static',
        sourcemap: false,
        // 构建时不清空输出目录（避免在受限环境下批量删除 dist 触发保护机制）。
        // 首次构建或需要干净产物时，可手动删除 dist 目录后再构建。
        emptyOutDir: false,
        // 第三方依赖单独分包：它们很少变化，可长期缓存；业务代码改动不会让其重新下载。
        // 同时把 vis-network 从业务 chunk 里剥离，配合 GraphView 的异步加载实现按需下载。
        //
        // 关于剩余的 chunk 体积告警：分包后业务入口从 1216KB 降到约 10KB，
        // vis-network（约 622KB）已改为按需下载、不再进入首屏。仍然超过 500KB 的两个 chunk
        // 都是第三方库（element-plus 约 787KB、vis-network 约 622KB）：
        // element-plus 的 ESM 入口保留副作用，实测改为逐组件注册后体积几乎不变（787KB → 787KB），
        // 因此没有为了消除告警去做「按需引入 + 全局方法改写」这种高回归风险的改动。
        // 这里把告警阈值设为 800KB，是为了让告警重新对「业务代码膨胀」敏感，
        // 而不是被两个已知的第三方包长期淹没。
        chunkSizeWarningLimit: 800,
        rollupOptions: {
            output: {
                manualChunks: function (id) {
                    if (!id.includes('node_modules')) {
                        return undefined;
                    }
                    if (id.includes('vis-network') || id.includes('vis-data') || id.includes('vis-util')) {
                        return 'vendor-vis';
                    }
                    if (id.includes('element-plus') || id.includes('@element-plus')) {
                        return 'vendor-element';
                    }
                    if (id.includes('vue-router') || id.includes('vuex') || id.includes('vue-i18n')
                        || id.includes('/vue/') || id.includes('@vue/')) {
                        return 'vendor-vue';
                    }
                    return 'vendor';
                }
            }
        }
    },
    // 相对路径，与旧 publicPath: './' 保持一致
    base: './',
    resolve: {
        alias: {
            '@': fileURLToPath(new URL('./src', import.meta.url))
        }
    },
    server: {
        host: '127.0.0.1',
        port: 8080,
        open: false,
        proxy: {
            '/api': {
                target: 'http://127.0.0.1:8081',
                changeOrigin: true,
                ws: true,
                rewrite: path => path.replace(/^\/api/, '')
            }
        }
    }
});
