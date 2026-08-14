import { createApp } from 'vue'
import { createPinia } from 'pinia'
import i18n, { initLocaleModules, syncLocaleToBackend, getCurrentLocale } from '@feige/i18n'
import App from './app.vue'

const app = createApp(App)
app.use(createPinia())
app.use(i18n)

export default app

// I18N-002: 应用启动后按需加载当前 locale 的全部模块
initLocaleModules().catch((err) => {
  console.warn('[i18n] 初始模块加载失败:', err)
})

// I18N-003: 启动时同步当前语言偏好到后端
syncLocaleToBackend(getCurrentLocale())
