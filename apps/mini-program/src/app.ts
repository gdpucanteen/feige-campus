import { createApp } from 'vue'
import { createPinia } from 'pinia'
import i18n from '@feige/i18n'
import App from './app.vue'

const app = createApp(App)
app.use(createPinia())
app.use(i18n)

export default app
