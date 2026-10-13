/**
 * 测试用的真实 i18n 插件。
 *
 * 为什么不能用 `@feige/i18n` 那个单例：pnpm 按 peer（typescript 5.8.2 / 5.9.3）装出了
 * 两份 vue-i18n，单例由 packages/i18n 那一份创建，而组件 `useI18n()` 取的是
 * apps/admin 这一份——两者 `__VUE_I18N_SYMBOL__` 不同，装上去组件仍报
 * "Need to install with `app.use` function"。所以这里用**组件同一份** createI18n 建实例。
 *
 * 为什么不用恒等假件 `t: (s) => s`：键路径语义下断言只能钉在键名上，
 * "把枚举映射指错到另一条已存在的键"这类缺陷键名照样绿，界面却在显示错文案；
 * 且'必填'、'UUIDv7'这类**子串**断言直接失效。装真实例后，断言钉在最终文本上。
 */
import { createI18n } from 'vue-i18n'
import zhCNAdmin from '../../../../packages/i18n/src/locales/zh-CN/admin.json'
import enUSAdmin from '../../../../packages/i18n/src/locales/en-US/admin.json'
import jaJPAdmin from '../../../../packages/i18n/src/locales/ja-JP/admin.json'
import zhTWAdmin from '../../../../packages/i18n/src/locales/zh-TW/admin.json'
import type { App } from 'vue'

function createI18nInstance() {
  return createI18n({
    legacy: false,
    locale: 'zh-CN',
    fallbackLocale: 'zh-CN',
    messages: {
      'zh-CN': zhCNAdmin,
      'en-US': enUSAdmin,
      'ja-JP': jaJPAdmin,
      'zh-TW': zhTWAdmin,
    },
  })
}

/**
 * 装真 i18n；同时补 `$t` 兼容仍在用 Options API 的老组件。
 *
 * 两个必须绕开的坑（都是实测出来的）：
 * ① **每个 app 各建一个实例**，不能共用单例——vue-i18n 的 install 改写
 *    `app.unmount` 为 `() => { i18n.dispose(); unmountApp() }`，共用单例时第一个
 *    wrapper 的 `unmount()` 就把全局 reactive scope 停了，后续全废。
 * ② 即便每 app 一个实例，那个 `dispose()` 仍会在**本 app 自己的** unmount 里先跑一遍：
 *    实测 `wrapper.unmount()` 抛 `Cannot destructure property 'type' of 'vnode'
 *    as it is null`（卸载到一半实例已被释放）。所以装完立刻把 `app.unmount` 还原成
 *    原生实现——`__VUE_I18N_SYMBOL__` 与 provide 是同步装好的，还原不影响取用，
 *    代价只是这个测试 app 的 effect scope 不显式释放（进程结束即回收）。
 */
export const testI18nPlugin = {
  install(app: App) {
    const i18n = createI18nInstance()
    const nativeUnmount = app.unmount.bind(app)
    app.use(i18n)
    app.unmount = nativeUnmount
    app.config.globalProperties.$t = (s: string, p?: Record<string, unknown>) => (
      p ? i18n.global.t(s, p) : i18n.global.t(s)
    )
  },
}
