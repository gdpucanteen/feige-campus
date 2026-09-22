import { createApp } from 'vue'
import App from './app.vue'

/**
 * V2-only 应用入口。
 *
 * V1 的 Pinia auth 注入、服务端语言偏好回源（V1 userApi）与敏感词库
 * 初始化均已随 V1 下线删除。V2 页面自带认证（v2/services/api 的
 * token store + auth 页面），应用外壳只需挂载根组件。
 */
const app = createApp(App)

export default app
