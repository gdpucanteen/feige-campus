import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'
import { resolve, dirname } from 'path'
import { fileURLToPath } from 'url'

const __dirname = dirname(fileURLToPath(import.meta.url))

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
      // V2 页面族的 baseUrl 是空串（src/v2/api/client.ts:486），请求打到自己身上的 /api/v2：
      // 没有这条代理时 dev 拿到的是 vite 返回的 index.html，页面只会说"加载失败"，
      // 看起来像后端坏了，其实是少这一行。目标端口可用 V2_ADMIN_PROXY_TARGET 覆盖。
      '/api/v2': {
        target: process.env.V2_ADMIN_PROXY_TARGET ?? 'http://localhost:8092',
        changeOrigin: true,
        // staging nginx HTTP→HTTPS 301 + 自签名证书：dev 代理需跳过证书校验
        secure: false,
        followRedirects: true,
      },
      // 低代码编辑器画布/预览宿主页（V3）由小程序 H5 dev server 提供（Taro 默认 10086）：
      // 不代理时 dev 下画布 iframe/预览弹窗拿到的是 vite 的 404；staging 由 nginx 同域路由。
      '/editor-preview-v3': {
        target: process.env.V2_LOWCODE_PREVIEW_TARGET ?? 'http://localhost:10086',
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
      onwarn(warning, defaultHandler) {
        if (warning.code === 'INVALID_ANNOTATION' && warning.id?.includes('@vueuse/core')) {
          return
        }
        defaultHandler(warning)
      },
      output: {
        // A22修复: 使用 function 形式 manualChunks，确保拆包生效
        // 对象形式在某些情况下无法正确匹配模块路径，导致单文件过大
        manualChunks(id) {
          const normalizedId = id.replace(/\\/g, '/')
          if (normalizedId.includes('/zrender/')) {
            return 'zrender'
          }
          if (normalizedId.includes('/echarts/') || normalizedId.includes('/vue-echarts/')) {
            return 'echarts'
          }
          // UI 升级 2026-09: 框架核心独立分包 — 内容稳定 → hash 稳定 →
          // 发版后重复访问直接命中浏览器缓存。
          // 注意: element-plus 不在此列 — 它经 unplugin-vue-components 按
          // 组件引入，Rollup 已按"实际用到的组件"自动分布到路由 chunk，
          // 强制合并会把全量库推入首屏（实测 921KB 单块，负优化）。
          if (
            normalizedId.includes('/node_modules/@vue/')
            || normalizedId.includes('/node_modules/vue/')
            || normalizedId.includes('/node_modules/vue-router/')
            || normalizedId.includes('/node_modules/pinia/')
            || normalizedId.includes('/node_modules/vue-demi/')
            || normalizedId.includes('/node_modules/@vueuse/')
            || normalizedId.includes('/node_modules/dayjs/')
          ) {
            return 'vendor'
          }
        },
      },
    },
  },
})
