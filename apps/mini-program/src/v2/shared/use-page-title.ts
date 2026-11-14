/**
 * 运行时页面标题（55 页统一入口）。
 *
 * 为什么需要它：`index.config.ts` 的 navigationBarTitleText 是编译期产物——
 * weapp 端在构建期把标题写死进页面 JSON，切语言后导航栏不跟随。
 * 这里在页面挂载时与语言切换时用语言包覆盖导航栏标题；config.ts 标题保留作
 * 首屏兜底（无 JS / 首帧渲染仍有一条可读标题），运行期成功后即被本钩子接管。
 *
 * 为什么不静态 import `@tarojs/taro`：本模块被全部页面引用，纯组件单测（如
 * editor-preview-v3 的用例不 mock Taro）会在导入期触发 Taro 编译期全局而失败
 * ——与 i18n/index.ts 同一口径，运行时经全局宿主访问：
 *  - weapp：全局 `wx.setNavigationBarTitle`（Taro 在 weapp 上直通微信 API）；
 *  - H5：Taro 的 setNavigationBarTitle 是空实现（见 agreement 页同款注释），
 *    全局返回栏与浏览器标题都取 `document.title`（shared/shell-events 监听
 *    title 变化刷新返回栏文案），因此 H5 的生效面就是写 document.title；
 *  - 单测桩/其它宿主拿不到 API：静默跳过，标题兜底交给 config.ts。
 *
 * 多页并存时的写入次序：各页 watcher 按创建序执行（后挂载的栈顶页最后写），
 * 最终生效的是当前可见页面的标题；后台页各自重写自己的 key，互不串值。
 */
import { onMounted, onScopeDispose, watch } from 'vue'
import { useMiniI18n } from '../i18n'

type NavTitleSetter = (options: { title: string }) => unknown

/** 运行时全局取导航栏标题 API；拿不到返回 null（单测桩不完整/宿主不支持）。 */
function navTitleSetter(): NavTitleSetter | null {
  const host = globalThis as {
    Taro?: { setNavigationBarTitle?: NavTitleSetter }
    wx?: { setNavigationBarTitle?: NavTitleSetter }
  }
  const setter = host.Taro?.setNavigationBarTitle ?? host.wx?.setNavigationBarTitle
  return typeof setter === 'function' ? setter : null
}

/**
 * 运行时页面标题：config.ts 静态标题是编译期产物，切语言后导航栏不跟随。
 * 在挂载时与语言切换时用语言包覆盖导航栏标题；config.ts 标题保留作首屏兜底。
 * unmounted 时自动停 watch，无需页面手动清理；平台 API 失败静默（标题兜底交给 config.ts）。
 */
export function usePageTitle(key: string): void {
  // locale 从 useMiniI18n() 取而不是具名 import：页面单测对 '../../i18n' 的桩
  // 只保证 useMiniI18n（页面自己要用 t），具名 locale 不在桩面上，直接 import 会在
  // 桩环境下炸出 "No 'locale' export"（admin-listings 实测）。
  const { t, locale } = useMiniI18n()

  // 存活守卫：兜底写只在页面仍挂载时执行，防止快速进出后后台页把标题串写当前页。
  let alive = true
  onScopeDispose(() => { alive = false })

  const apply = (): void => {
    const title = t(key)
    // weapp：全局 wx/Taro 的 setNavigationBarTitle；API 缺席或同步抛错都静默，
    // promise 结果统一交给 Promise.resolve 兜住 reject。
    try {
      void Promise.resolve(navTitleSetter()?.({ title })).catch(() => undefined)
    } catch {
      // 宿主不支持：静默，config.ts 标题兜底
    }
    // H5：setNavigationBarTitle 空实现，document.title 才是生效面（weapp 无 document，跳过）
    if (typeof document !== 'undefined') document.title = title
  }

  onMounted(() => {
    apply()
    // H5 对抗 Taro 路由器的晚写覆盖（2026-11-15 真实浏览器冒烟抓到的 bug）：路由器
    // 渲染完成后会用 config 静态标题重写 document.title，晚于本钩子的 onMounted 写入
    // ——英文下 reload 后标题被顶回中文 config 值。宏任务兜底再写一次；
    // 页面已卸载（快速进出）则放弃，防后台页标题串写当前页。
    setTimeout(() => { if (alive) apply() }, 0)
  })
  // 语言切换重设标题：晚创建的 watcher 后执行，栈顶（当前可见）页面的写入最终生效。
  // locale 缺席（极端单测桩只给了 t）时跳过 watch，不让标题跟随能力拖垮页面挂载。
  if (locale) {
    const stop = watch(locale, apply)
    onScopeDispose(stop)
  }
}
