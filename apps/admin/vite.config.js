import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import AutoImport from 'unplugin-auto-import/vite';
import Components from 'unplugin-vue-components/vite';
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers';
import { resolve, dirname } from 'path';
import { fileURLToPath } from 'url';
var __dirname = dirname(fileURLToPath(import.meta.url));
export default defineConfig({
    envDir: resolve(__dirname, '../..'),
    plugins: [
        vue(),
        AutoImport({
            // 修复: 禁用样式自动导入，避免生成错误的 message2/style/css 路径
            resolvers: [ElementPlusResolver({ importStyle: false })],
            imports: ['vue', 'vue-router', 'pinia'],
            dts: false,
        }),
        Components({
            // 样式由 main.ts 的全量 element-plus/dist/index.css 统一提供，
            // 关闭按组件样式引入，避免 dist 中出现与全量 CSS 重复的分组件样式 chunk
            resolvers: [ElementPlusResolver({ importStyle: false })],
            dts: false,
        }),
    ],
    resolve: {
        alias: {
            '@': resolve(__dirname, 'src'),
        },
    },
    server: {
        port: 3100,
        proxy: {
            '/v1': {
                target: 'http://localhost:8082',
                changeOrigin: true,
            },
        },
    },
    build: {
        // ECharts is loaded only by the dashboard/analysis routes. Its split
        // async chunk is intentionally larger than ordinary page chunks, while
        // the remaining bundles keep Vite's default performance signal.
        chunkSizeWarningLimit: 550,
        rollupOptions: {
            onwarn: function (warning, defaultHandler) {
                var _a;
                if (warning.code === 'INVALID_ANNOTATION' && ((_a = warning.id) === null || _a === void 0 ? void 0 : _a.includes('@vueuse/core'))) {
                    return;
                }
                defaultHandler(warning);
            },
            output: {
                // A22修复: 使用 function 形式 manualChunks，确保拆包生效
                // 对象形式在某些情况下无法正确匹配模块路径，导致单文件过大
                manualChunks: function (id) {
                    var normalizedId = id.replace(/\\/g, '/');
                    if (normalizedId.includes('/zrender/')) {
                        return 'zrender';
                    }
                    if (normalizedId.includes('/echarts/') || normalizedId.includes('/vue-echarts/')) {
                        return 'echarts';
                    }
                    // UI 升级 2026-09: 框架核心独立分包 — 内容稳定 → hash 稳定 →
                    // 发版后重复访问直接命中浏览器缓存。
                    // 注意: element-plus 不在此列 — 它经 unplugin-vue-components 按
                    // 组件引入，Rollup 已按"实际用到的组件"自动分布到路由 chunk，
                    // 强制合并会把全量库推入首屏（实测 921KB 单块，负优化）。
                    if (normalizedId.includes('/node_modules/@vue/')
                        || normalizedId.includes('/node_modules/vue/')
                        || normalizedId.includes('/node_modules/vue-router/')
                        || normalizedId.includes('/node_modules/pinia/')
                        || normalizedId.includes('/node_modules/vue-demi/')
                        || normalizedId.includes('/node_modules/@vueuse/')
                        || normalizedId.includes('/node_modules/dayjs/')) {
                        return 'vendor';
                    }
                },
            },
        },
    },
});
