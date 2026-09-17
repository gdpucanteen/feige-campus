import { createApp } from 'vue'
import { createPinia } from 'pinia'
import * as Sentry from '@sentry/vue'
import 'element-plus/dist/index.css'
import 'element-plus/theme-chalk/dark/css-vars.css'
import i18n, { initLocaleModules, syncLocaleToBackend } from '@feige/i18n'
import App from './App.vue'
import router from './router'
import { setSchoolIdProvider } from '@/api'
import { useAuthStore } from './stores'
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

// #209修复: 注册 schoolIdProvider，使 API 请求层从 authStore 获取 schoolId，避免直接读 localStorage
setSchoolIdProvider(() => {
  try {
    const authStore = useAuthStore()
    return authStore.schoolId
  } catch {
    return 0
  }
})

app.mount('#app')

// I18N-002: 应用启动后按需加载当前 locale 的全部模块
initLocaleModules().catch((err) => {
  console.warn('[i18n] 初始模块加载失败:', err)
})

// I18N-003: 启动时同步当前语言偏好到后端
// vue-i18n 9.x Composer API (legacy:false) 下 locale 是 WritableComputedRef<string>
// 但 I18n 基础类型将其标为联合类型，需安全收窄后取 .value
syncLocaleToBackend((i18n.global.locale as unknown as { value: string }).value)
