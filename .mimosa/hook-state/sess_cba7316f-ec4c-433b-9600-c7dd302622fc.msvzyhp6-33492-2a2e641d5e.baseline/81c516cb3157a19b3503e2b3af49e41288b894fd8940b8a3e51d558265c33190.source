import { createApp } from 'vue'
import { createPinia } from 'pinia'
import i18n, { initLocaleModules, syncLocaleToBackend, getCurrentLocale } from '@feige/i18n'
import App from './app.vue'
import { useAuthStoreInjected } from './stores/auth'

const app = createApp(App)
const pinia = createPinia()
app.use(pinia)
app.use(i18n)

// P3-12修复: 在 Pinia 安装后立即注入认证状态到 core.ts 依赖注入容器
// 这样 core.ts 的请求拦截器可以通过 getAuthProvider() 直接读取 token
useAuthStoreInjected()

export default app

// I18N-002: 应用启动后按需加载当前 locale 的全部模块
initLocaleModules().catch((err) => {
  console.warn('[i18n] 初始模块加载失败:', err)
})

// I18N-003: 启动时同步当前语言偏好到后端
syncLocaleToBackend(getCurrentLocale())
