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

  // ── Threads 式全局导航（H5 常驻，所有页面）：≥900px 左侧图标栏；<900px 底部导航条 ──
  // 底部条在非 tab 页也常驻（用户要求），中间是"发布"入口；Taro 自带 tabBar 全局隐藏。
  const NAV = [
    // Threads mobile 底栏实测五槽：首页/搜索/笔形发布(居中纯图标)/私信/我的（无通知槽）。
    { key: 'home', path: '/v2/pages/feed/index', label: '首页', icon: 'M4 10.5 12 4l8 6.5V19a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 19zM9.5 20.5v-6h5v6' },
    { key: 'search', path: '/v2/pages/search/index', label: '搜索', icon: 'M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM20.5 20.5l-4-4' },
    { key: 'create', path: '/v2/pages/publish/index', label: '', icon: 'M16.4 1.5c-1.6 0-3.2.6-4.4 1.8L3 12.3v4.2h4.2l9-9c1.2-1.2 1.8-2.8 1.8-4.4zM6 15.5H4.5v-2L13 5l2 2z' },
    { key: 'dm', path: '/v2/pages/dm-list/index', label: '私信', icon: 'M21 11.5a8.5 8.5 0 0 1-8.5 8.5H4.6a.4.4 0 0 1-.3-.7l1.6-1.9A8.5 8.5 0 1 1 21 11.5z' },
    { key: 'profile', path: '/v2/pages/profile/index', label: '我的', icon: 'M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4.5 20.5a7.5 7.5 0 0 1 15 0' },
  ] as const
  const iconSvg = (d: string, color: string) =>
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="${color}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="${d}"/></svg>`
  const toDataUri = (svg: string) => `url("data:image/svg+xml;base64,${btoa(unescape(encodeURIComponent(svg)))}`.replace(/`$/, '') + ')'

  const rail = document.createElement('nav')
  rail.id = 'h5-rail'
  const railLogo = document.createElement('div')
  railLogo.id = 'h5-rail-logo'
  railLogo.textContent = '飞鸽'
  railLogo.addEventListener('click', () => { void Taro.switchTab({ url: '/v2/pages/feed/index' }) })
  rail.append(railLogo)
  const railIcons = document.createElement('div')
  railIcons.id = 'h5-rail-icons'
  rail.append(railIcons)
  const railAvatar = document.createElement('div')
  railAvatar.id = 'h5-rail-avatar'
  railAvatar.textContent = '我'
  railAvatar.addEventListener('click', () => { void Taro.switchTab({ url: '/v2/pages/profile/index' }) })
  const railFoot = document.createElement('div')
  railFoot.id = 'h5-rail-foot'
  railFoot.append(railAvatar)
  rail.append(railFoot)

  const bottom = document.createElement('nav')
  bottom.id = 'h5-bottomnav'
  const bottomItems: HTMLDivElement[] = []

  const navTo = (path: string, isTab: boolean) => {
    if (isTab) void Taro.switchTab({ url: path })
    else void Taro.navigateTo({ url: path })
  }

  for (const item of NAV) {
    const isTab = TAB_PAGES.some(p => item.path.startsWith(p))
    // 左栏图标（搜索/发布为非 tab，navigateTo）
    const rIcon = document.createElement('div')
    rIcon.className = 'h5-rail-icon'
    rIcon.dataset.nav = item.key
    rIcon.title = item.label || '发布'
    rIcon.addEventListener('click', () => navTo(item.path, isTab))
    railIcons.append(rIcon)
    // 底部条目
    const bItem = document.createElement('div')
    bItem.className = 'h5-bottomnav-item'
    bItem.dataset.nav = item.key
    if (item.key === 'create') bItem.classList.add('h5-bottomnav-item--create')
    const bIcon = document.createElement('div')
    bIcon.className = 'h5-bottomnav-icon'
    const bLabel = document.createElement('div')
    bLabel.className = 'h5-bottomnav-label'
    bLabel.textContent = item.label
    bItem.append(bIcon, bLabel)
    bItem.addEventListener('click', () => navTo(item.path, isTab))
    bottom.append(bItem)
    bottomItems.push(bItem)
  }

  // 主题感知：跟随令牌同样的双通道（显式 data-theme 优先，否则系统）
  const applyNavTheme = () => {
    const explicit = document.documentElement.dataset.theme
    const dark = explicit ? explicit === 'dark'
      : window.matchMedia('(prefers-color-scheme: dark)').matches
    const fg = dark ? '#f5f5f7' : '#101010'
    const mut = dark ? '#777777' : '#999999'
    document.querySelectorAll<HTMLElement>('.h5-rail-icon').forEach((el) => {
      const on = el.classList.contains('h5-rail-icon--on')
      const d = NAV.find(n => n.key === el.dataset.nav)?.icon ?? ''
      el.style.backgroundImage = toDataUri(iconSvg(d, on ? fg : mut))
    })
    document.querySelectorAll<HTMLElement>('.h5-bottomnav-item').forEach((el) => {
      const on = el.classList.contains('is-active')
      const d = NAV.find(n => n.key === el.dataset.nav)?.icon ?? ''
      const icon = el.querySelector<HTMLElement>('.h5-bottomnav-icon')
      if (icon) icon.style.backgroundImage = toDataUri(iconSvg(d, on ? fg : mut))
    })
  }

  const syncNav = () => {
    const path = location.hash.replace(/^#/, '').split('?')[0]
    const current = NAV.find(n => path.startsWith(n.path))?.key ?? ''
    document.querySelectorAll<HTMLElement>('.h5-rail-icon').forEach((el) => {
      el.classList.toggle('h5-rail-icon--on', el.dataset.nav === current)
    })
    bottomItems.forEach((el) => el.classList.toggle('is-active', el.dataset.nav === current))
    applyNavTheme()
  }

  const mountNav = () => {
    document.body.append(rail, bottom)
    window.addEventListener('hashchange', syncNav)
    setInterval(syncNav, 1200)
    syncNav()
    void (async () => {
      try {
        const { me } = await import('./v2/services/api/identity')
        const user = await me()
        if (user?.nickname) railAvatar.textContent = user.nickname.slice(0, 1)
      } catch {
        // 未登录：占位字保持
      }
    })()
  }
  if (document.body) mountNav()
  else document.addEventListener('DOMContentLoaded', mountNav)
}

export default app
