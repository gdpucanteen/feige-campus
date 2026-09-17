import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'
import { resolve, dirname } from 'path'
import { fileURLToPath } from 'url'

const __dirname = dirname(fileURLToPath(import.meta.url))
export default defineConfig({
    plugins: [
        vue(),
        AutoImport({
            // 修复: 禁用样式自动导入，避免生成错误的 message2/style/css 路径
            resolvers: [ElementPlusResolver({ importStyle: false })],
            imports: ['vue', 'vue-router', 'pinia'],
            dts: 'src/auto-imports.d.ts',
        }),
        Components({
            resolvers: [ElementPlusResolver()],
            dts: 'src/components.d.ts',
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
        // 第三方整包（element-plus/echarts）按需导入后仍超 500KB，调高阈值消除噪音
        chunkSizeWarningLimit: 1000,
        rollupOptions: {
            output: {
                manualChunks: function (id) {
                    // echarts 整体拆分（避免细分导致循环依赖）
                    if (id.includes('echarts') || id.includes('vue-echarts') || id.includes('zrender')) {
                        return 'echarts'
                    }
                    // element-plus 图标包单独拆分（体积大且与主体无强依赖）
                    if (id.includes('@element-plus/icons-vue')) {
                        return 'element-icons'
                    }
                    // element-plus 主体
                    if (id.includes('element-plus') || id.includes('@element-plus')) {
                        return 'element-plus'
                    }
                    // 其他第三方依赖统一归入 vendor
                    if (id.includes('node_modules')) {
                        return 'vendor'
                    }
                },
            },
        },
    },
})
