import { createPinia, setActivePinia, type Pinia } from 'pinia'

/**
 * 应用级 Pinia 实例（R-15 第一刀，2026-10-22）。
 *
 * 之所以在模块加载时就 `setActivePinia`：
 * - Taro 入口在 `createApp()` 之前就会初始化服务（i18n/主题/离线提示等），
 *   这些模块可能先于 app.use(pinia) 取 store；模块级 active pinia 保证任何
 *   `useXxxStore()` 在 app 挂载前也可用。
 * - 页面单测通常直接 mount 组件、不经过 app 入口；模块级 active pinia 让页面
 *   不必为每个用例手工 `app.use(createPinia())`。
 * 每个 spec 文件模块图独立，测试内仍可用 `setActivePinia(createPinia())` 隔离状态。
 */
export const appPinia: Pinia = createPinia()
setActivePinia(appPinia)
