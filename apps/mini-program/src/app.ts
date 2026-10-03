import { createApp } from 'vue'
import Taro from '@tarojs/taro'
import './app.scss'
import { initFontScale, initTheme } from './v2/shared/theme'
import { recordCrash } from './v2/shared/crash-buffer'
import { apiClient } from './v2/services/api/client'

initTheme()
initFontScale()

// 会话死亡（吊销/刷新裁决）统一送回登录页：不再依赖每个页面各自处理 401 死胡同。
apiClient.onUnauthorized(() => {
  void Taro.reLaunch({ url: '/v2/pages/auth/index' }).catch(() => {
    recordCrash('onUnauthorized.reLaunch', '登录页跳转失败')
  })
})

// 全局兜底：渲染异常与未处理拒绝进错误缓冲（上报等 telemetry 契约）；
// 页面不存在回到首页，不再白屏。
Taro.onError?.((result: string | Error | ErrorEvent) => {
  recordCrash('onError', result)
})
Taro.onUnhandledRejection?.((result: { reason: unknown }) => {
  recordCrash('onUnhandledRejection', result?.reason)
})
Taro.onPageNotFound?.(() => {
  void Taro.reLaunch({ url: '/v2/pages/feed/index' }).catch(() => {
    recordCrash('onPageNotFound.reLaunch', '首页跳转失败')
  })
})

// 根组件必须是「纯 options 对象」：Taro vue3 运行时靠覆盖根组件的 render 来渲染页面列表，
// SFC/script-setup 形态的编译产物会让该覆盖失效 → H5 端所有页面挂载失败（「没有找到页面实例」）。
// 官方模板即此形态（不 import 任何 App SFC）；全局样式经上方 import './app.scss' 全局生效。
const app = createApp({
  onShow() {
    // 官方模板形态要求根组件带 onShow 钩子位；应用级 onShow 逻辑由下方 Taro 全局事件承担。
  },
})

app.config.errorHandler = (error: unknown) => {
  recordCrash('vue.errorHandler', error)
}

// H5 专属页面 chrome：Taro 4 的 H5 端不挂载小程序式导航栏（微信里它是原生壳提供的），
// 而 V2 页面普遍按「原生栏存在」设计 → H5 上非 tab 页既无标题也无返回键（2026-10-02
// 用户实测反馈）。此处注入一条全局返回栏：仅 H5、仅非 tabBar 页；标题取 document.title
// （Taro 路由按页面配置写入）；返回键走 history.back，首屏无历史时隐藏。
// weapp 构建零影响（TARO_ENV 分支裁剪）。
if (process.env.TARO_ENV === 'h5') {
  const TAB_PAGES = ['/v2/pages/feed/index', '/v2/pages/dm-list/index', '/v2/pages/profile/index']
  const bar = document.createElement('div')
  bar.id = 'h5-page-chrome'
  const back = document.createElement('button')
  back.id = 'h5-page-chrome-back'
  back.setAttribute('aria-label', '返回')
  back.textContent = '‹'
  // 站内路由栈：SPA 会话内见过的 hash。有来路时 history.back()（保留原生页栈语义），
  // 直达落地（外链/刷新进入）时回首页——history.length 含浏览器全局历史，不可靠。
  const routeStack: string[] = []
  let lastSeenHash: string | null = null
  back.addEventListener('click', () => {
    if (routeStack.length > 1) history.back()
    else location.hash = '#/home'
  })
  const title = document.createElement('span')
  title.id = 'h5-page-chrome-title'
  bar.append(back, title)
  const syncChrome = () => {
    const path = location.hash.replace(/^#/, '').split('?')[0]
    if (location.hash !== lastSeenHash) {
      if (lastSeenHash !== null) routeStack.push(location.hash)
      lastSeenHash = location.hash
    }
    const isTab = TAB_PAGES.some(p => path.startsWith(p))
    const show = !isTab && path !== '/'
    bar.style.display = show ? 'flex' : 'none'
    document.body.classList.toggle('h5-chrome-on', show)
    if (show) {
      title.textContent = document.title || ''
      // 首屏直达（SPA 会话内无来路）时返回键改为「回首页」语义，仍显示
      back.style.visibility = 'visible'
    }
  }
  const mount = () => {
    document.body.prepend(bar)
    window.addEventListener('hashchange', syncChrome)
    setInterval(syncChrome, 800)
    syncChrome()
  }
  if (document.body) mount()
  else document.addEventListener('DOMContentLoaded', mount)
}

export default app
