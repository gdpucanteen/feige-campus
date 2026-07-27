import { createApp } from 'vue'
import { createPinia } from 'pinia'
import * as Sentry from '@sentry/vue'
import 'element-plus/dist/index.css'
import 'element-plus/theme-chalk/dark/css-vars.css'
import i18n from '@feige/i18n'
import App from './App.vue'
import router from './router'
import './styles/index.css'

/**
 * 性能优化: 移除全量 import ElementPlus + 全量图标注册
 * vite.config.ts 已配置 unplugin-vue-components 按需自动引入
 * 图标改为按需 import 方式使用
 */

const app = createApp(App)

// Day11: Sentry 错误监控初始化（DSN 未配置时跳过，开发环境不上报）
const SENTRY_DSN = import.meta.env.VITE_SENTRY_DSN || ''
if (SENTRY_DSN) {
  Sentry.init({
    app,
    dsn: SENTRY_DSN,
    integrations: [Sentry.browserTracingIntegration({ router })],
    tracesSampleRate: 0.1, // 生产环境 10% 采样
    environment: import.meta.env.MODE,
  })
}

app.use(createPinia())
app.use(router)
app.use(i18n)

app.mount('#app')
