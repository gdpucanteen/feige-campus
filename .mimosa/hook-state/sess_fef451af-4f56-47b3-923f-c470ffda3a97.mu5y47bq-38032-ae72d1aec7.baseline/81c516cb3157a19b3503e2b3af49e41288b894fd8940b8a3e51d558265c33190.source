import { createApp } from 'vue'
import { createPinia } from 'pinia'
import i18n, { initLocaleModules, syncLocaleToBackend, getCurrentLocale, changeLocale, setStoredLocale } from '@feige/i18n'
import App from './app.vue'
import { useAuthStoreInjected } from './stores/auth'
import { initSensitiveWords } from '@/composables/useContentModeration'

const app = createApp(App)
const pinia = createPinia()
app.use(pinia)
app.use(i18n)

// P3-12修复: 在 Pinia 安装后立即注入认证状态到 core.ts 依赖注入容器
// 这样 core.ts 的请求拦截器可以通过 getAuthProvider() 直接读取 token
const authStore = useAuthStoreInjected()

export default app

// I18N-002: 应用启动后按需加载当前 locale 的全部模块
const restoreServerLocale = async () => {
  // A local choice is authoritative. Only a fresh install/new device asks the
  // account profile for its persisted preference.
  let hasLocalLocale = false
  try {
    hasLocalLocale = typeof localStorage !== 'undefined'
      ? Boolean(localStorage.getItem('lang'))
      : Boolean((await import('@tarojs/taro')).default.getStorageSync('lang'))
  } catch {
    // Storage can be unavailable in restricted webviews; use server/default locale.
  }
  if (!hasLocalLocale && authStore?.isAuthenticated) {
    try {
      const { userApi } = await import('./services/api')
      const profile = await userApi.getMyProfile()
      const serverLocale = profile.locale
      if (serverLocale) {
        setStoredLocale(serverLocale)
        await changeLocale(serverLocale)
      }
    } catch {
      // Profile loading must not block application startup.
    }
  }
  await initLocaleModules()
}
restoreServerLocale()
  .catch((err) => {
    console.warn('[i18n] 初始模块加载失败:', err)
  })
  .finally(() => {
    // Wait until a persisted server preference has been restored so a fresh
    // device cannot overwrite it with the default locale.
    void syncLocaleToBackend(getCurrentLocale())
  })

// I18N-003: 启动时同步当前语言偏好到后端

// P1-9: 应用启动时异步初始化敏感词库（失败自动回退到内置词库）
initSensitiveWords().catch((err) => {
  console.warn('[moderation] 敏感词库初始化失败，使用内置词库:', err)
})
