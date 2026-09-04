import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import AutoImport from 'unplugin-auto-import/vite';
import Components from 'unplugin-vue-components/vite';
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers';
import { resolve, dirname } from 'path';
import { fileURLToPath } from 'url';

const __dirname = dirname(fileURLToPath(import.meta.url));
export default defineConfig({
    plugins: [
        vue(),
        AutoImport({
            // 修复: 禁用样式自动导入，避免生成错误的 message2/style/css 路径
            resolvers: [ElementPlusResolver({ importStyle: false })],
            imports: ['vue', 'vue-router', 'pinia'],
            dts: false,
        }),
        Components({
            resolvers: [ElementPlusResolver()],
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
        rollupOptions: {
            output: {
                // A22修复: 使用 function 形式 manualChunks，确保拆包生效
                // 对象形式在某些情况下无法正确匹配模块路径，导致单文件过大
                manualChunks: function (id) {
                    if (id.includes('echarts') || id.includes('vue-echarts') || id.includes('zrender')) {
                        return 'echarts';
                    }
                    if (id.includes('element-plus') || id.includes('@element-plus')) {
                        return 'element-plus';
                    }
                    if (id.includes('node_modules')) {
                        return 'vendor';
                    }
                },
            },
        },
    },
});
