import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { ElMessage } from 'element-plus'
import * as Sentry from '@sentry/vue'
import 'element-plus/dist/index.css'
import 'element-plus/theme-chalk/dark/css-vars.css'
import i18n, { initLocaleModules, syncLocaleToBackend } from '@feige/i18n'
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

/**
 * P3-29: 全局异常兜底。原先没有任何 errorHandler，组件渲染/生命周期抛错只落浏览器控制台，
 * 用户侧表现为"点了没反应/白屏"且无任何提示。这里做三件事：留日志、已配置时上报 Sentry、
 * 对同一处错误只弹一次 toast（错误循环时不刷屏）。真正的页面级兜底仍由 ErrorBoundary 负责。
 */
let lastErrorSignature = ''
app.config.errorHandler = (err, _instance, info) => {
  const message = err instanceof Error ? err.message : String(err)
  const signature = `${String(info)}:${message}`
  console.error('[v2-admin] 未捕获异常:', info, err)
  if (SENTRY_DSN) Sentry.captureException(err, { extra: { info: String(info) } })
  if (signature === lastErrorSignature) return
  lastErrorSignature = signature
  // i18n.global 在 @feige/i18n 里导出的是 Composer 与 GlobalProperties 的联合，直接取 .t 会被
  // 收窄成不可调用；这里按"键 ⇒ 文案"的签名取一次，运行时仍是原来那枚 t。
  const translate = i18n.global.t as unknown as (key: string) => string
  ElMessage.error(translate('admin.v2.errorBoundary.title'))
}

app.mount('#app')

// I18N-002: 应用启动后按需加载当前 locale 的全部模块
initLocaleModules().catch((err) => {
  console.warn('[i18n] 初始模块加载失败:', err)
})

// I18N-003: 启动时同步当前语言偏好到后端
// vue-i18n 9.x Composer API (legacy:false) 下 locale 是 WritableComputedRef<string>
// 但 I18n 基础类型将其标为联合类型，需安全收窄后取 .value
syncLocaleToBackend((i18n.global.locale as unknown as { value: string }).value)
